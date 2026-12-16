package bl.module.player;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

import bl.Bl;
import bl.event.events.UseItemEvent;
import bl.mc.Interactions;
import bl.mc.Reflect;
import bl.mc.Worlds;

/**
 * Remembers water source blocks that players place near the local player.
 *
 * <p>While at least one drain module is active, the tracker compares nearby
 * water source snapshots. A new source that appears inside the drain range (or
 * anywhere nearby while the player stands still) is a player placement; water
 * first seen at the outer edge while moving, ice melt and waterlogged blocks
 * that turn into water stay part of the natural baseline. Water bucket use is
 * also reported by {@link UseItemEvent}, so own placements in creative mode and
 * the "Ignore self placed" setting work without guessing from hotbar switches.</p>
 */
final class PlayerWaterTracker {

    static final PlayerWaterTracker SHARED = new PlayerWaterTracker();

    private static final String EMPTY_BUCKET = "minecraft:bucket";
    private static final String WATER_BUCKET = "minecraft:water_bucket";
    private static final long SCAN_INTERVAL_MS = 100L;
    private static final long PLACED_TTL_MS = 120_000L;
    private static final long SELF_USE_WINDOW_MS = 500L;
    private static final double TELEPORT_RESET_DISTANCE = 3.0;
    private static final double SNAPSHOT_RADIUS = WaterDrainRules.TRACK_RADIUS;
    private static final int SNAPSHOT_DOWN = 4;
    private static final int SNAPSHOT_UP = 3;

    record Pos(int x, int y, int z) {
    }

    private record Snapshot(Set<Pos> water, Set<Pos> natural) {
    }

    private final Set<Object> users = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<Pos> knownWater = new HashSet<>();
    private final Set<Pos> knownNatural = new HashSet<>();
    private final Map<Pos, Long> placedAt = new HashMap<>();
    private final Set<Pos> selfPlaced = new HashSet<>();

    private Object world;
    private boolean baselined;
    private boolean handsInitialized;
    private boolean lastMainWater;
    private boolean lastOffWater;
    private int lastMainCount;
    private int lastOffCount;
    private int lastSelectedSlot;
    private long pendingSelfUseAt;
    private Pos pendingSelfTarget;
    private long lastScanAt;
    private double lastEyeX;
    private double lastEyeY;
    private double lastEyeZ;
    private boolean hasLastEye;

    private PlayerWaterTracker() {
        try {
            Bl.bus().subscribe(UseItemEvent.class, this::onUseItem);
        } catch (Throwable ignored) {
            // The event bus exists once the agent has initialized the client.
        }
    }

    void activate(Object user) {
        if (user == null) {
            return;
        }
        boolean wasEmpty = users.isEmpty();
        users.add(user);
        if (wasEmpty) {
            resetState();
            world = null;
        }
    }

    void deactivate(Object user) {
        if (user == null) {
            return;
        }
        users.remove(user);
        if (users.isEmpty()) {
            resetState();
            world = null;
        }
    }

    void update(Object player, Object world, long now) {
        if (player == null || world == null) {
            return;
        }
        if (this.world != world) {
            resetState();
            this.world = world;
        }
        detectSelfUse(player, now);
        boolean force = pendingSelfUseAt != 0L;
        if (baselined && !force && now - lastScanAt < SCAN_INTERVAL_MS) {
            return;
        }

        double eyeX = Worlds.coordinate(player, "getX", "x");
        double eyeY = Interactions.eyeY(player);
        double eyeZ = Worlds.coordinate(player, "getZ", "z");
        if (!Double.isFinite(eyeX) || !Double.isFinite(eyeY) || !Double.isFinite(eyeZ)) {
            return;
        }

        boolean stationary = true;
        if (baselined && hasLastEye) {
            double dx = eyeX - lastEyeX;
            double dy = eyeY - lastEyeY;
            double dz = eyeZ - lastEyeZ;
            double movedSq = dx * dx + dy * dy + dz * dz;
            stationary = movedSq <= WaterDrainRules.STATIONARY_MOVE * WaterDrainRules.STATIONARY_MOVE;
            if (movedSq > TELEPORT_RESET_DISTANCE * TELEPORT_RESET_DISTANCE) {
                knownWater.clear();
                knownNatural.clear();
                placedAt.clear();
                selfPlaced.clear();
                pendingSelfUseAt = 0L;
                pendingSelfTarget = null;
                baselined = false;
            }
        }

        Snapshot snapshot = scanNearby(world, eyeX, eyeY, eyeZ);
        Set<Pos> current = snapshot.water();
        if (!baselined) {
            knownWater.clear();
            knownWater.addAll(current);
            knownNatural.clear();
            knownNatural.addAll(snapshot.natural());
            placedAt.clear();
            selfPlaced.clear();
            pendingSelfUseAt = 0L;
            pendingSelfTarget = null;
            baselined = true;
            lastScanAt = now;
            lastEyeX = eyeX;
            lastEyeY = eyeY;
            lastEyeZ = eyeZ;
            hasLastEye = true;
            return;
        }

        Set<Pos> fresh = new HashSet<>();
        for (Pos pos : current) {
            if (!knownWater.contains(pos)) {
                fresh.add(pos);
            }
        }
        Pos selfPos = null;
        if (pendingSelfUseAt != 0L) {
            if (pendingSelfTarget != null) {
                if (fresh.contains(pendingSelfTarget)) {
                    selfPos = pendingSelfTarget;
                } else {
                    selfPos = closestNear(fresh, pendingSelfTarget, 2.0);
                }
            }
            if (selfPos == null && pendingSelfTarget == null) {
                selfPos = closestToLook(player, fresh, eyeX, eyeY, eyeZ);
                if (selfPos == null) {
                    selfPos = closestToPlayer(fresh, eyeX, eyeY, eyeZ);
                }
            }
            if (selfPos != null || now - pendingSelfUseAt > SELF_USE_WINDOW_MS) {
                pendingSelfUseAt = 0L;
                pendingSelfTarget = null;
            }
        }
        for (Pos pos : fresh) {
            boolean self = pos.equals(selfPos);
            if (!self && knownNatural.contains(pos)) {
                continue;
            }
            double distance = Math.sqrt(
                    sq(pos.x + 0.5 - eyeX) + sq(pos.y + 0.5 - eyeY) + sq(pos.z + 0.5 - eyeZ));
            if (WaterDrainRules.trackAsPlaced(distance, self, stationary)) {
                placedAt.put(pos, now + PLACED_TTL_MS);
                if (self) {
                    selfPlaced.add(pos);
                }
            }
        }
        placedAt.entrySet().removeIf(entry -> {
            Pos pos = entry.getKey();
            if (entry.getValue() <= now) {
                selfPlaced.remove(pos);
                return true;
            }
            if (inSnapshot(pos, eyeX, eyeY, eyeZ) && !current.contains(pos)) {
                selfPlaced.remove(pos);
                return true;
            }
            return false;
        });
        selfPlaced.retainAll(placedAt.keySet());
        knownWater.clear();
        knownWater.addAll(current);
        knownNatural.clear();
        knownNatural.addAll(snapshot.natural());
        lastScanAt = now;
        lastEyeX = eyeX;
        lastEyeY = eyeY;
        lastEyeZ = eyeZ;
        hasLastEye = true;
    }

    /** True when the source is player placed, not ignored as own water, and not infinite. */
    boolean eligible(Object world, Pos pos, boolean ignoreSelfPlaced, long now) {
        if (world == null || pos == null || world != this.world) {
            return false;
        }
        Long expiry = placedAt.get(pos);
        if (expiry == null || expiry <= now) {
            return false;
        }
        int neighbors = 0;
        if (Worlds.waterSource(world, pos.x + 1.5, pos.y + 0.5, pos.z + 0.5)) {
            neighbors++;
        }
        if (Worlds.waterSource(world, pos.x - 0.5, pos.y + 0.5, pos.z + 0.5)) {
            neighbors++;
        }
        if (Worlds.waterSource(world, pos.x + 0.5, pos.y + 0.5, pos.z + 1.5)) {
            neighbors++;
        }
        if (Worlds.waterSource(world, pos.x + 0.5, pos.y + 0.5, pos.z - 0.5)) {
            neighbors++;
        }
        double belowX = pos.x + 0.5;
        double belowY = pos.y - 0.5;
        double belowZ = pos.z + 0.5;
        Worlds.WaterCell below = Worlds.waterCell(world, belowX, belowY, belowZ);
        boolean supported = Worlds.solid(world, belowX, belowY, belowZ)
                || below == Worlds.WaterCell.WATER
                || below == Worlds.WaterCell.WATERLOGGED;
        return WaterDrainRules.eligible(true, selfPlaced.contains(pos), ignoreSelfPlaced,
                neighbors, supported);
    }

    private void onUseItem(UseItemEvent event) {
        if (event == null || users.isEmpty()) {
            return;
        }
        Object player = Reflect.player();
        if (player == null) {
            return;
        }
        boolean mainHand = String.valueOf(event.hand).endsWith("MAIN_HAND");
        Object stack = Reflect.call(player, mainHand ? "getMainHandStack" : "getOffHandStack");
        if (!isWaterBucket(stack)) {
            stack = Reflect.call(player, "getMainHandStack");
            if (!isWaterBucket(stack)) {
                stack = Reflect.call(player, "getOffHandStack");
            }
        }
        if (!isWaterBucket(stack)) {
            return;
        }
        pendingSelfUseAt = System.currentTimeMillis();
        pendingSelfTarget = targetOf(event.hitResult);
    }

    private static Pos targetOf(Object hit) {
        Object pos = hit == null ? null : Reflect.call(hit, "getBlockPos");
        Object side = hit == null ? null : Reflect.call(hit, "getSide");
        if (pos == null || !(side instanceof Enum<?> direction)) {
            return null;
        }
        int x = intOf(Reflect.call(pos, "getX"));
        int y = intOf(Reflect.call(pos, "getY"));
        int z = intOf(Reflect.call(pos, "getZ"));
        int[] offset = switch (direction.name()) {
            case "DOWN" -> new int[] { 0, -1, 0 };
            case "UP" -> new int[] { 0, 1, 0 };
            case "NORTH" -> new int[] { 0, 0, -1 };
            case "SOUTH" -> new int[] { 0, 0, 1 };
            case "WEST" -> new int[] { -1, 0, 0 };
            case "EAST" -> new int[] { 1, 0, 0 };
            default -> new int[] { 0, 0, 0 };
        };
        return new Pos(x + offset[0], y + offset[1], z + offset[2]);
    }

    private void detectSelfUse(Object player, long now) {
        Object main = Reflect.call(player, "getMainHandStack");
        Object off = Reflect.call(player, "getOffHandStack");
        boolean mainWater = isWaterBucket(main);
        boolean offWater = isWaterBucket(off);
        int mainCount = stackCount(main);
        int offCount = stackCount(off);
        int selected = Interactions.selectedSlot(player);
        if (!handsInitialized) {
            handsInitialized = true;
            lastMainWater = mainWater;
            lastOffWater = offWater;
            lastMainCount = mainCount;
            lastOffCount = offCount;
            lastSelectedSlot = selected;
            return;
        }
        boolean slotChanged = selected != lastSelectedSlot;
        boolean mainUsed = lastMainWater && (!mainWater
                ? EMPTY_BUCKET.equals(Interactions.itemId(main))
                : mainCount < lastMainCount);
        boolean offUsed = lastOffWater && (!offWater
                ? EMPTY_BUCKET.equals(Interactions.itemId(off))
                : offCount < lastOffCount);
        lastMainWater = mainWater;
        lastOffWater = offWater;
        lastMainCount = mainCount;
        lastOffCount = offCount;
        lastSelectedSlot = selected;
        if (!slotChanged && (mainUsed || offUsed)) {
            if (pendingSelfUseAt == 0L || now - pendingSelfUseAt > SELF_USE_WINDOW_MS) {
                pendingSelfTarget = null;
            }
            pendingSelfUseAt = now;
        }
    }

    private Pos closestNear(Set<Pos> fresh, Pos target, double maxDistance) {
        Pos best = null;
        double bestSq = maxDistance * maxDistance;
        for (Pos pos : fresh) {
            double dx = pos.x - target.x;
            double dy = pos.y - target.y;
            double dz = pos.z - target.z;
            double sq = dx * dx + dy * dy + dz * dz;
            if (sq < bestSq) {
                bestSq = sq;
                best = pos;
            }
        }
        return best;
    }

    private Pos closestToLook(Object player, Set<Pos> fresh, double eyeX, double eyeY, double eyeZ) {
        if (fresh.isEmpty()) {
            return null;
        }
        double yaw = Math.toRadians(Reflect.yaw());
        double pitch = Math.toRadians(Reflect.pitch());
        double forwardX = -Math.sin(yaw) * Math.cos(pitch);
        double forwardY = -Math.sin(pitch);
        double forwardZ = Math.cos(yaw) * Math.cos(pitch);
        Pos best = null;
        double bestScore = Double.MAX_VALUE;
        for (Pos pos : fresh) {
            double dx = pos.x + 0.5 - eyeX;
            double dy = pos.y + 0.5 - eyeY;
            double dz = pos.z + 0.5 - eyeZ;
            double along = dx * forwardX + dy * forwardY + dz * forwardZ;
            if (along <= 0.0) {
                continue;
            }
            double score = dx * dx + dy * dy + dz * dz - along * along;
            if (score < bestScore) {
                bestScore = score;
                best = pos;
            }
        }
        return best;
    }

    private Pos closestToPlayer(Set<Pos> fresh, double eyeX, double eyeY, double eyeZ) {
        Pos best = null;
        double bestSq = Double.MAX_VALUE;
        for (Pos pos : fresh) {
            double dx = pos.x + 0.5 - eyeX;
            double dy = pos.y + 0.5 - eyeY;
            double dz = pos.z + 0.5 - eyeZ;
            double sq = dx * dx + dy * dy + dz * dz;
            if (sq < bestSq) {
                bestSq = sq;
                best = pos;
            }
        }
        return best;
    }

    private Snapshot scanNearby(Object world, double eyeX, double eyeY, double eyeZ) {
        Set<Pos> water = new HashSet<>();
        Set<Pos> natural = new HashSet<>();
        int minX = (int) Math.floor(eyeX - SNAPSHOT_RADIUS);
        int maxX = (int) Math.floor(eyeX + SNAPSHOT_RADIUS);
        int minY = (int) Math.floor(eyeY) - SNAPSHOT_DOWN;
        int maxY = (int) Math.floor(eyeY) + SNAPSHOT_UP;
        int minZ = (int) Math.floor(eyeZ - SNAPSHOT_RADIUS);
        int maxZ = (int) Math.floor(eyeZ + SNAPSHOT_RADIUS);
        double maxSq = SNAPSHOT_RADIUS * SNAPSHOT_RADIUS;
        for (int y = minY; y <= maxY; y++) {
            double dy = y + 0.5 - eyeY;
            for (int x = minX; x <= maxX; x++) {
                double dx = x + 0.5 - eyeX;
                for (int z = minZ; z <= maxZ; z++) {
                    double dz = z + 0.5 - eyeZ;
                    if (dx * dx + dy * dy + dz * dz > maxSq) {
                        continue;
                    }
                    Worlds.WaterCell cell = Worlds.waterCell(world, x + 0.5, y + 0.5, z + 0.5);
                    if (cell == Worlds.WaterCell.NONE) {
                        continue;
                    }
                    Pos pos = new Pos(x, y, z);
                    if (cell == Worlds.WaterCell.WATER) {
                        water.add(pos);
                    } else {
                        natural.add(pos);
                    }
                }
            }
        }
        return new Snapshot(water, natural);
    }

    private static boolean inSnapshot(Pos pos, double eyeX, double eyeY, double eyeZ) {
        double dx = pos.x + 0.5 - eyeX;
        double dy = pos.y + 0.5 - eyeY;
        double dz = pos.z + 0.5 - eyeZ;
        if (dx * dx + dy * dy + dz * dz > SNAPSHOT_RADIUS * SNAPSHOT_RADIUS) {
            return false;
        }
        int eyeBlockY = (int) Math.floor(eyeY);
        return pos.y >= eyeBlockY - SNAPSHOT_DOWN && pos.y <= eyeBlockY + SNAPSHOT_UP;
    }

    private void resetState() {
        knownWater.clear();
        knownNatural.clear();
        placedAt.clear();
        selfPlaced.clear();
        baselined = false;
        handsInitialized = false;
        lastMainWater = false;
        lastOffWater = false;
        lastMainCount = 0;
        lastOffCount = 0;
        lastSelectedSlot = 0;
        pendingSelfUseAt = 0L;
        pendingSelfTarget = null;
        lastScanAt = 0L;
        hasLastEye = false;
    }

    private static boolean isWaterBucket(Object stack) {
        return WATER_BUCKET.equals(Interactions.itemId(stack));
    }

    private static int stackCount(Object stack) {
        Object count = Reflect.call(stack, "getCount");
        return count instanceof Number number ? number.intValue() : 0;
    }

    private static int intOf(Object value) {
        return value instanceof Number number ? number.intValue() : 0;
    }

    private static double sq(double value) {
        return value * value;
    }
}
