package bl.module.player;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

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
 * Drains water that players place by replacing the source block with a cobweb.
 *
 * <p>The cobweb is placed through the face of a solid block next to the source,
 * which is the same vanilla placement a player makes when clicking the block
 * under water. Silent mode puts the click angle in the use packets for one tick
 * and restores the camera; smooth mode turns onto the click point through
 * {@link SmoothAim}. The placed cobweb stays in the source block, so water does
 * not flow back into the drained spot.</p>
 *
 * <p>Only finite water sources placed by players are targeted. Natural terrain
 * water and infinite sources are skipped.</p>
 */
public final class AutoDrainWeb extends Module {

    private static final String SILENT = "Silent";
    private static final String SMOOTH = "Smooth";
    private static final String COBWEB = "minecraft:cobweb";
    private static final long SCAN_INTERVAL_MS = 200L;
    private static final long FAILED_MEMORY_MS = 1_500L;
    private static final float AIM_TOLERANCE = 2.0f;
    private static final float AIM_RESPONSE = 0.35f;

    private record Support(int x, int y, int z, String face,
            double hitX, double hitY, double hitZ) {
    }

    private final Setting range = setting(Setting.decimal("Range", 4.0, 1.5, 4.5));
    private final Setting delay = setting(Setting.integer("Drain delay", 100, 0, 2000));
    private final Setting rotation = setting(Setting.enumeration("Rotation", SILENT,
            List.of(SILENT, SMOOTH)));
    private final Setting aimSpeed = setting(Setting.integer("Aim speed", 600, 60, 7200,
            () -> SMOOTH.equals(rotation.getEnum())));
    private final Setting switchBack = setting(Setting.bool("Switch back", true));
    private final Setting ignoreSelfPlaced = setting(Setting.bool("Ignore self placed", true));

    private final SmoothAim aim = new SmoothAim();
    private final Map<PlayerWaterTracker.Pos, Long> failed = new HashMap<>();

    private int targetX;
    private int targetY;
    private int targetZ;
    private Support support;
    private boolean hasTarget;
    private float targetYaw;
    private float targetPitch;
    private int cobwebSlot = -1;
    private int previousSlot = -1;
    private long nextActionAt;
    private long nextScanAt;

    public AutoDrainWeb() {
        super("AutoDrainWeb", Category.PLAYER);
        Bl.bus().subscribe(this, FrameEvent.class, event -> {
            if (enabled && hasTarget && SMOOTH.equals(rotation.getEnum())) {
                aim.toward(targetYaw, targetPitch, aimSpeed.getInt(), AIM_RESPONSE, event.nanos);
            }
        });
    }

    @Override
    protected void onEnable() {
        PlayerWaterTracker.SHARED.activate(this);
        aim.reset();
        hasTarget = false;
        cobwebSlot = -1;
        previousSlot = -1;
        nextActionAt = 0L;
        nextScanAt = 0L;
        failed.clear();
    }

    @Override
    protected void onDisable() {
        Object player = Reflect.player();
        restoreSlot(player);
        PlayerWaterTracker.SHARED.deactivate(this);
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
        PlayerWaterTracker.SHARED.update(player, world, now);
        Object gameMode = Interactions.gameMode();
        if (gameMode == null || Interactions.screenOpen()) {
            return;
        }
        prune(failed, now);
        if (hasTarget && !stillTarget(player, world, now)) {
            abandonTarget(player, now);
        }
        if (hasTarget) {
            float[] angles = Interactions.anglesTo(player,
                    support.hitX, support.hitY, support.hitZ);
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
        place(player, world, gameMode, now);
    }

    /** Finds the closest eligible source with a clickable solid neighbour. */
    private void findTarget(Object player, Object world, long now) {
        int slot = Interactions.findHotbar(player, COBWEB);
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
        Support bestSupport = null;
        for (int y = minY; y <= maxY; y++) {
            double dy = y + 0.5 - eyeY;
            for (int x = minX; x <= maxX; x++) {
                double dx = x + 0.5 - eyeX;
                for (int z = minZ; z <= maxZ; z++) {
                    double dz = z + 0.5 - eyeZ;
                    double sq = dx * dx + dy * dy + dz * dz;
                    if (sq > maxSq) {
                        continue;
                    }
                    PlayerWaterTracker.Pos pos = new PlayerWaterTracker.Pos(x, y, z);
                    if (failed.containsKey(pos)) {
                        continue;
                    }
                    if (!isWater(world, x, y, z)) {
                        continue;
                    }
                    if (!PlayerWaterTracker.SHARED.eligible(world, pos,
                            ignoreSelfPlaced.getBool(), now)) {
                        continue;
                    }
                    Support candidate = supportFor(world, player, x, y, z);
                    if (candidate == null) {
                        continue;
                    }
                    double hx = candidate.hitX - eyeX;
                    double hy = candidate.hitY - eyeY;
                    double hz = candidate.hitZ - eyeZ;
                    double hitSq = hx * hx + hy * hy + hz * hz;
                    if (hitSq > maxSq || hitSq >= bestSq) {
                        continue;
                    }
                    bestSq = hitSq;
                    bestX = x;
                    bestY = y;
                    bestZ = z;
                    bestSupport = candidate;
                }
            }
        }
        if (bestSupport == null) {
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
        cobwebSlot = slot;
        targetX = bestX;
        targetY = bestY;
        targetZ = bestZ;
        support = bestSupport;
        float[] angles = Interactions.anglesTo(player,
                support.hitX, support.hitY, support.hitZ);
        targetYaw = angles[0];
        targetPitch = angles[1];
        hasTarget = true;
        aim.reset();
        nextActionAt = now;
    }

    /**
     * Picks a solid, non-interactive block touching the source with a clear
     * line of sight and the face that places a block back into the source
     * position. The face of the block below is preferred.
     */
    private Support supportFor(Object world, Object player, int x, int y, int z) {
        Support option = supportOption(world, player, x, y - 1, z, "UP", x, y, z);
        if (option != null) {
            return option;
        }
        option = supportOption(world, player, x, y, z - 1, "SOUTH", x, y, z);
        if (option != null) {
            return option;
        }
        option = supportOption(world, player, x, y, z + 1, "NORTH", x, y, z);
        if (option != null) {
            return option;
        }
        option = supportOption(world, player, x - 1, y, z, "EAST", x, y, z);
        if (option != null) {
            return option;
        }
        option = supportOption(world, player, x + 1, y, z, "WEST", x, y, z);
        if (option != null) {
            return option;
        }
        return supportOption(world, player, x, y + 1, z, "DOWN", x, y, z);
    }

    private Support supportOption(Object world, Object player, int sx, int sy, int sz,
            String face, int targetX, int targetY, int targetZ) {
        if (!Worlds.solid(world, sx + 0.5, sy + 0.5, sz + 0.5)) {
            return null;
        }
        if (interactiveBlock(Interactions.blockId(world, sx, sy, sz))) {
            return null;
        }
        Support option = support(sx, sy, sz, face);
        if (!hasLineOfSight(world, player, option, targetX, targetY, targetZ)) {
            return null;
        }
        return option;
    }

    /** Solid blocks that open a screen or react to a right click. */
    private static boolean interactiveBlock(String id) {
        if (id == null) {
            return false;
        }
        String path = id.contains(":") ? id.substring(id.indexOf(':') + 1) : id;
        if (path.contains("shulker_box") || path.endsWith("_door")
                || path.endsWith("_trapdoor") || path.endsWith("_fence_gate")
                || path.endsWith("_button") || path.endsWith("_bed")
                || path.endsWith("_candle")) {
            return true;
        }
        return switch (path) {
            case "chest", "trapped_chest", "ender_chest", "barrel", "crafting_table",
                    "stonecutter", "cartography_table", "fletching_table",
                    "smithing_table", "loom", "grindstone", "enchanting_table",
                    "brewing_stand", "beacon", "jukebox", "note_block", "repeater",
                    "comparator", "daylight_detector", "lever", "lectern", "composter",
                    "respawn_anchor", "bell", "flower_pot", "cauldron", "cake", "crafter",
                    "anvil", "chipped_anvil", "damaged_anvil" -> true;
            default -> false;
        };
    }

    /** Samples the ray from the eyes to the click point for solid blocks. */
    private static boolean hasLineOfSight(Object world, Object player, Support support,
            int targetX, int targetY, int targetZ) {
        double eyeX = Worlds.coordinate(player, "getX", "x");
        double eyeY = Interactions.eyeY(player);
        double eyeZ = Worlds.coordinate(player, "getZ", "z");
        double dx = support.hitX - eyeX;
        double dy = support.hitY - eyeY;
        double dz = support.hitZ - eyeZ;
        double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (!(distance > 0.0) || !Double.isFinite(distance)) {
            return true;
        }
        int steps = Math.max(2, (int) Math.ceil(distance / 0.2));
        for (int i = 1; i < steps; i++) {
            double t = (double) i / steps;
            double px = eyeX + dx * t;
            double py = eyeY + dy * t;
            double pz = eyeZ + dz * t;
            int bx = (int) Math.floor(px);
            int by = (int) Math.floor(py);
            int bz = (int) Math.floor(pz);
            if ((bx == support.x && by == support.y && bz == support.z)
                    || (bx == targetX && by == targetY && bz == targetZ)) {
                continue;
            }
            if (Worlds.solid(world, px, py, pz)) {
                return false;
            }
        }
        return true;
    }

    private static Support support(int x, int y, int z, String face) {
        double hitX = x + 0.5;
        double hitY = y + 0.5;
        double hitZ = z + 0.5;
        switch (face) {
            case "UP" -> hitY = y + 1.0;
            case "DOWN" -> hitY = y;
            case "NORTH" -> hitZ = z;
            case "SOUTH" -> hitZ = z + 1.0;
            case "WEST" -> hitX = x;
            case "EAST" -> hitX = x + 1.0;
            default -> {
            }
        }
        return new Support(x, y, z, face, hitX, hitY, hitZ);
    }

    /**
     * Places the cobweb with the click angle in the use packets. In silent mode
     * the camera is restored and the server gets a look back immediately; in
     * smooth mode the camera is already on the click point.
     */
    private void place(Object player, Object world, Object gameMode, long now) {
        int slot = cobwebSlot;
        if (slot < 0 || Interactions.selectedSlot(player) != slot
                || !COBWEB.equals(Interactions.itemId(Interactions.hotbarStack(player, slot)))) {
            abandonTarget(player, now);
            return;
        }
        if (support == null) {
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
        Interactions.useOnBlock(player, gameMode, support.x, support.y, support.z, support.face);
        if (silent) {
            Reflect.applyRotation(cameraYaw, cameraPitch);
            // The look at the source went out before the use, so restore the
            // server-side rotation even when the click itself did nothing.
            Packets.send(Packets.look(SmoothAim.wrap(cameraYaw), cameraPitch,
                    onGround, horizontal));
        }
        PlayerWaterTracker.Pos pos = new PlayerWaterTracker.Pos(targetX, targetY, targetZ);
        if (isWater(world, targetX, targetY, targetZ)) {
            failed.put(pos, now + FAILED_MEMORY_MS);
        } else {
            failed.remove(pos);
        }
        restoreSlot(player);
        clearTarget();
        nextActionAt = now + Math.max(0, delay.getInt());
        nextScanAt = Math.max(nextScanAt, nextActionAt);
    }

    private boolean stillTarget(Object player, Object world, long now) {
        if (!isWater(world, targetX, targetY, targetZ) || support == null) {
            return false;
        }
        if (Interactions.eyeDistanceToPoint(player, support.hitX, support.hitY, support.hitZ)
                > range.getDouble() + 0.5) {
            return false;
        }
        if (!Worlds.solid(world, support.x + 0.5, support.y + 0.5, support.z + 0.5)
                || interactiveBlock(Interactions.blockId(world, support.x, support.y, support.z))
                || !hasLineOfSight(world, player, support, targetX, targetY, targetZ)) {
            return false;
        }
        PlayerWaterTracker.Pos pos = new PlayerWaterTracker.Pos(targetX, targetY, targetZ);
        return PlayerWaterTracker.SHARED.eligible(world, pos, ignoreSelfPlaced.getBool(), now);
    }

    private void restoreSlot(Object player) {
        if (player != null && switchBack.getBool()
                && previousSlot >= 0 && previousSlot != cobwebSlot) {
            Interactions.selectSlot(player, previousSlot);
        }
        previousSlot = -1;
    }

    private void abandonTarget(Object player, long now) {
        restoreSlot(player);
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
        support = null;
        cobwebSlot = -1;
    }

    private boolean isWater(Object world, int x, int y, int z) {
        return Worlds.waterSource(world, x + 0.5, y + 0.5, z + 0.5);
    }

    private static void prune(Map<PlayerWaterTracker.Pos, Long> map, long now) {
        map.entrySet().removeIf(entry -> entry.getValue() <= now);
    }
}
