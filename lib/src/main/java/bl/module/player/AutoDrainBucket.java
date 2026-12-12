package bl.module.player;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import bl.Bl;
import bl.event.events.FrameEvent;
import bl.mc.Interactions;
import bl.mc.Packets;
import bl.mc.Reflect;
import bl.mc.Worlds;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;
import bl.rotation.SmoothAim;

/**
 * Fills an empty bucket from nearby still water sources.
 *
 * <p>Silent mode puts the source angle in the use packet for one tick and then
 * restores the camera, so nothing visibly turns. Smooth mode slides the camera
 * onto the source through {@link SmoothAim} and only clicks once the crosshair
 * is there.</p>
 *
 * <p>Water the player places themselves is remembered for a short while and
 * skipped, so an MLG water or a clutch does not get picked straight back up.
 * A water bucket leaving the hand is matched against new nearby source blocks,
 * which needs no server information and works for either hand.</p>
 */
public final class AutoDrainBucket extends Module {

    private static final String SILENT = "Silent";
    private static final String SMOOTH = "Smooth";
    private static final String EMPTY_BUCKET = "minecraft:bucket";
    private static final String WATER_BUCKET = "minecraft:water_bucket";

    private static final long FAILED_MEMORY_MS = 1_500L;
    private static final long SCAN_INTERVAL_MS = 200L;
    private static final long SNAPSHOT_INTERVAL_MS = 250L;
    private static final double SNAPSHOT_RADIUS = 5.0;
    private static final int SNAPSHOT_DOWN = 4;
    private static final int SNAPSHOT_UP = 2;
    private static final float AIM_TOLERANCE = 2.0f;
    private static final float AIM_RESPONSE = 0.35f;

    private record Pos(int x, int y, int z) {
    }

    private final Setting range = setting(Setting.decimal("Range", 4.5, 1.5, 4.5));
    private final Setting delay = setting(Setting.integer("Drain delay", 150, 0, 2000));
    private final Setting rotation = setting(Setting.enumeration("Rotation", SILENT,
            List.of(SILENT, SMOOTH)));
    private final Setting aimSpeed = setting(Setting.integer("Aim speed", 600, 60, 7200,
            () -> SMOOTH.equals(rotation.getEnum())));
    private final Setting switchBack = setting(Setting.bool("Switch back", true));
    private final Setting ignoreSelfPlaced = setting(Setting.bool("Ignore self placed", true));

    private final SmoothAim aim = new SmoothAim();
    private final Set<Pos> seenWater = new HashSet<>();
    private final Map<Pos, Long> selfPlaced = new HashMap<>();
    private final Map<Pos, Long> failed = new HashMap<>();

    private int targetX;
    private int targetY;
    private int targetZ;
    private boolean hasTarget;
    private float targetYaw;
    private float targetPitch;
    private int bucketSlot = -1;
    private int previousSlot = -1;
    private long nextActionAt;
    private long nextScanAt;
    private long lastSnapshotAt;
    private boolean lastMainWater;
    private boolean lastOffWater;
    private int lastMainCount;
    private int lastOffCount;

    public AutoDrainBucket() {
        super("AutoDrainBucket", Category.PLAYER);
        Bl.bus().subscribe(this, FrameEvent.class, event -> {
            if (enabled && hasTarget && SMOOTH.equals(rotation.getEnum())) {
                aim.toward(targetYaw, targetPitch, aimSpeed.getInt(), AIM_RESPONSE, event.nanos);
            }
        });
    }

    @Override
    protected void onEnable() {
        aim.reset();
        hasTarget = false;
        bucketSlot = -1;
        previousSlot = -1;
        nextActionAt = 0L;
        nextScanAt = 0L;
        lastSnapshotAt = 0L;
        selfPlaced.clear();
        failed.clear();
        seenWater.clear();
        Object player = Reflect.player();
        Object world = Reflect.world();
        if (player != null) {
            Object main = Reflect.call(player, "getMainHandStack");
            Object off = Reflect.call(player, "getOffHandStack");
            lastMainWater = isWaterBucket(main);
            lastOffWater = isWaterBucket(off);
            lastMainCount = stackCount(main);
            lastOffCount = stackCount(off);
        }
        if (player != null && world != null) {
            seenWater.addAll(nearbyWater(world, player));
            lastSnapshotAt = System.currentTimeMillis();
        }
    }

    @Override
    protected void onDisable() {
        Object player = Reflect.player();
        if (player != null && switchBack.getBool()
                && previousSlot >= 0 && previousSlot != bucketSlot) {
            Interactions.selectSlot(player, previousSlot);
        }
        previousSlot = -1;
        aim.reset();
        clearTarget();
    }

    @Override
    protected void onTick() {
        Object player = Reflect.player();
        Object world = Reflect.world();
        if (player == null || world == null) {
            return;
        }
        long now = System.currentTimeMillis();
        trackSelfPlaced(player, world, now);
        Object gameMode = Interactions.gameMode();
        if (gameMode == null || Interactions.screenOpen()) {
            return;
        }
        prune(selfPlaced, now);
        prune(failed, now);
        if (hasTarget && !isWater(world, targetX, targetY, targetZ)) {
            abandonTarget(player, now);
        }
        if (hasTarget) {
            float[] angles = Interactions.anglesTo(player,
                    targetX + 0.5, targetY + 0.5, targetZ + 0.5);
            targetYaw = angles[0];
            targetPitch = angles[1];
        }
        if (now < nextActionAt) {
            return;
        }
        if (!hasTarget) {
            if (now < nextScanAt) {
                return;
            }
            findTarget(player, world, now);
            nextScanAt = now + SCAN_INTERVAL_MS;
            if (!hasTarget) {
                return;
            }
        }
        if (SMOOTH.equals(rotation.getEnum()) && !aimedAt()) {
            return;
        }
        drain(player, world, gameMode, now);
    }

    /** Finds the closest source, then swaps to the first empty bucket. */
    private void findTarget(Object player, Object world, long now) {
        int slot = Interactions.findHotbar(player, EMPTY_BUCKET);
        if (slot < 0) {
            return;
        }
        double eyeX = Worlds.coordinate(player, "getX", "x");
        double eyeY = Interactions.eyeY(player);
        double eyeZ = Worlds.coordinate(player, "getZ", "z");
        double max = range.getDouble();
        double maxSq = max * max;
        int minX = (int) Math.floor(eyeX - max);
        int maxX = (int) Math.floor(eyeX + max);
        int minY = (int) Math.floor(eyeY - max);
        int maxY = (int) Math.floor(eyeY + max);
        int minZ = (int) Math.floor(eyeZ - max);
        int maxZ = (int) Math.floor(eyeZ + max);
        double bestSq = Double.MAX_VALUE;
        int bestX = 0;
        int bestY = 0;
        int bestZ = 0;
        for (int y = minY; y <= maxY; y++) {
            double dy = y + 0.5 - eyeY;
            for (int x = minX; x <= maxX; x++) {
                double dx = x + 0.5 - eyeX;
                for (int z = minZ; z <= maxZ; z++) {
                    double dz = z + 0.5 - eyeZ;
                    double sq = dx * dx + dy * dy + dz * dz;
                    if (sq > maxSq || sq >= bestSq) {
                        continue;
                    }
                    Pos pos = new Pos(x, y, z);
                    if (selfPlaced.containsKey(pos) || failed.containsKey(pos)) {
                        continue;
                    }
                    if (!isWater(world, x, y, z)) {
                        continue;
                    }
                    bestSq = sq;
                    bestX = x;
                    bestY = y;
                    bestZ = z;
                }
            }
        }
        if (bestSq == Double.MAX_VALUE) {
            return;
        }
        int selected = Interactions.selectedSlot(player);
        if (selected != slot) {
            previousSlot = selected;
            if (!Interactions.selectSlot(player, slot)) {
                previousSlot = -1;
                return;
            }
        } else {
            previousSlot = -1;
        }
        bucketSlot = slot;
        targetX = bestX;
        targetY = bestY;
        targetZ = bestZ;
        float[] angles = Interactions.anglesTo(player,
                targetX + 0.5, targetY + 0.5, targetZ + 0.5);
        targetYaw = angles[0];
        targetPitch = angles[1];
        hasTarget = true;
        aim.reset();
        nextActionAt = now;
    }

    /**
     * Uses the bucket with the source angle in the use packet. In silent mode
     * the camera is restored and the server gets a look back immediately; in
     * smooth mode the camera is already on the source.
     */
    private void drain(Object player, Object world, Object gameMode, long now) {
        int slot = bucketSlot;
        if (slot < 0 || Interactions.selectedSlot(player) != slot) {
            abandonTarget(player, now);
            return;
        }
        boolean silent = SILENT.equals(rotation.getEnum());
        float cameraYaw = Reflect.yaw();
        float cameraPitch = Reflect.pitch();
        boolean onGround = Worlds.onGround(player);
        Object collision = Reflect.getField(player, "horizontalCollision");
        boolean horizontal = collision instanceof Boolean value && value;

        Reflect.applyRotation(targetYaw, targetPitch);
        if (silent) {
            Packets.send(Packets.look(SmoothAim.wrap(targetYaw), targetPitch, onGround, horizontal));
        }
        Interactions.useItem(player, gameMode);
        if (silent) {
            Reflect.applyRotation(cameraYaw, cameraPitch);
            // The look at the source went out before the use, so restore the
            // server-side rotation even when the click itself did nothing.
            Packets.send(Packets.look(SmoothAim.wrap(cameraYaw), cameraPitch,
                    onGround, horizontal));
        }
        boolean filled = WATER_BUCKET.equals(Interactions.itemId(Interactions.hotbarStack(player, slot)));
        Pos pos = new Pos(targetX, targetY, targetZ);
        if (filled || !isWater(world, targetX, targetY, targetZ)) {
            seenWater.remove(pos);
            failed.remove(pos);
        } else {
            failed.put(pos, now + FAILED_MEMORY_MS);
        }
        if (switchBack.getBool() && previousSlot >= 0 && previousSlot != slot) {
            Interactions.selectSlot(player, previousSlot);
        }
        previousSlot = -1;
        clearTarget();
        nextActionAt = now + Math.max(0, delay.getInt());
        nextScanAt = Math.max(nextScanAt, nextActionAt);
    }

    /**
     * Detects a water bucket leaving the hand and remembers the new source it
     * left behind. The nearby-water snapshot makes the check independent of
     * which hand held the bucket and of the player switching slots afterwards.
     */
    private void trackSelfPlaced(Object player, Object world, long now) {
        Object main = Reflect.call(player, "getMainHandStack");
        Object off = Reflect.call(player, "getOffHandStack");
        boolean mainWater = isWaterBucket(main);
        boolean offWater = isWaterBucket(off);
        int mainCount = stackCount(main);
        int offCount = stackCount(off);
        boolean used = (lastMainWater && (!mainWater || mainCount < lastMainCount))
                || (lastOffWater && (!offWater || offCount < lastOffCount));
        lastMainWater = mainWater;
        lastOffWater = offWater;
        lastMainCount = mainCount;
        lastOffCount = offCount;
        if (!ignoreSelfPlaced.getBool()) {
            return;
        }
        if (!used && now - lastSnapshotAt < SNAPSHOT_INTERVAL_MS) {
            return;
        }
        Set<Pos> current = nearbyWater(world, player);
        if (used) {
            Pos placed = closestToLook(player, current, now);
            if (placed == null) {
                placed = closestToPlayer(player, current, now);
            }
            if (placed != null) {
                // Keep the player's own water ignored for the rest of the session.
                selfPlaced.put(placed, Long.MAX_VALUE);
            }
        }
        seenWater.clear();
        seenWater.addAll(current);
        lastSnapshotAt = now;
    }

    private Pos closestToLook(Object player, Set<Pos> current, long now) {
        double eyeX = Worlds.coordinate(player, "getX", "x");
        double eyeY = Interactions.eyeY(player);
        double eyeZ = Worlds.coordinate(player, "getZ", "z");
        double yaw = Math.toRadians(Reflect.yaw());
        double pitch = Math.toRadians(Reflect.pitch());
        double forwardX = -Math.sin(yaw) * Math.cos(pitch);
        double forwardY = -Math.sin(pitch);
        double forwardZ = Math.cos(yaw) * Math.cos(pitch);
        Pos best = null;
        double bestScore = Double.MAX_VALUE;
        for (Pos pos : current) {
            if (seenWater.contains(pos) || selfPlaced.getOrDefault(pos, 0L) > now) {
                continue;
            }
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

    private Pos closestToPlayer(Object player, Set<Pos> current, long now) {
        double eyeX = Worlds.coordinate(player, "getX", "x");
        double eyeY = Interactions.eyeY(player);
        double eyeZ = Worlds.coordinate(player, "getZ", "z");
        Pos best = null;
        double bestSq = Double.MAX_VALUE;
        for (Pos pos : current) {
            if (seenWater.contains(pos) || selfPlaced.getOrDefault(pos, 0L) > now) {
                continue;
            }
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

    private Set<Pos> nearbyWater(Object world, Object player) {
        Set<Pos> out = new HashSet<>();
        double eyeX = Worlds.coordinate(player, "getX", "x");
        double eyeY = Interactions.eyeY(player);
        double eyeZ = Worlds.coordinate(player, "getZ", "z");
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
                    if (isWater(world, x, y, z)) {
                        out.add(new Pos(x, y, z));
                    }
                }
            }
        }
        return out;
    }

    private void abandonTarget(Object player, long now) {
        if (switchBack.getBool() && previousSlot >= 0 && previousSlot != bucketSlot) {
            Interactions.selectSlot(player, previousSlot);
        }
        previousSlot = -1;
        clearTarget();
        nextActionAt = now + Math.min(delay.getInt(), 250);
        nextScanAt = Math.max(nextScanAt, nextActionAt);
    }

    private boolean aimedAt() {
        return Math.abs(SmoothAim.wrap(targetYaw - Reflect.yaw())) <= AIM_TOLERANCE
                && Math.abs(targetPitch - Reflect.pitch()) <= AIM_TOLERANCE;
    }

    private void clearTarget() {
        hasTarget = false;
        bucketSlot = -1;
    }

    private boolean isWater(Object world, int x, int y, int z) {
        return Worlds.waterSource(world, x + 0.5, y + 0.5, z + 0.5);
    }

    private static boolean isWaterBucket(Object stack) {
        return WATER_BUCKET.equals(Interactions.itemId(stack));
    }

    private static int stackCount(Object stack) {
        Object count = Reflect.call(stack, "getCount");
        return count instanceof Number number ? number.intValue() : 0;
    }

    private static void prune(Map<Pos, Long> map, long now) {
        map.entrySet().removeIf(entry -> entry.getValue() <= now);
    }
}
