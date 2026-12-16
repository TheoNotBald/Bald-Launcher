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
 * Drains water that players place near the player by filling an empty bucket
 * from the source block.
 *
 * <p>Only finite player-placed water sources are drained. Natural water and
 * infinite sources are skipped. Silent mode puts the source angle in the use
 * packet for one tick and then restores the camera, so nothing visibly turns.
 * Smooth mode slides the camera onto the source through {@link SmoothAim} and
 * only clicks once the crosshair is there.</p>
 */
public final class AutoDrainBucket extends Module {

    private static final String SILENT = "Silent";
    private static final String SMOOTH = "Smooth";
    private static final String EMPTY_BUCKET = "minecraft:bucket";
    private static final String WATER_BUCKET = "minecraft:water_bucket";

    private static final long FAILED_MEMORY_MS = 1_500L;
    private static final long SCAN_INTERVAL_MS = 200L;
    private static final float AIM_TOLERANCE = 2.0f;
    private static final float AIM_RESPONSE = 0.35f;

    private final Setting range = setting(Setting.decimal("Range", 4.5, 1.5, 4.5));
    private final Setting delay = setting(Setting.integer("Drain delay", 150, 0, 2000));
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
    private boolean hasTarget;
    private float targetYaw;
    private float targetPitch;
    private int bucketSlot = -1;
    private int previousSlot = -1;
    private long nextActionAt;
    private long nextScanAt;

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
        PlayerWaterTracker.SHARED.activate(this);
        aim.reset();
        hasTarget = false;
        bucketSlot = -1;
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
        if (hasTarget && !stillTarget(world, now)) {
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

    /** Finds the closest eligible source, then swaps to the first empty bucket. */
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
        PlayerWaterTracker.Pos pos = new PlayerWaterTracker.Pos(targetX, targetY, targetZ);
        if (!filled && isWater(world, targetX, targetY, targetZ)) {
            failed.put(pos, now + FAILED_MEMORY_MS);
        } else {
            failed.remove(pos);
        }
        restoreSlot(player);
        clearTarget();
        nextActionAt = now + Math.max(0, delay.getInt());
        nextScanAt = Math.max(nextScanAt, nextActionAt);
    }

    private boolean stillTarget(Object world, long now) {
        if (!isWater(world, targetX, targetY, targetZ)) {
            return false;
        }
        PlayerWaterTracker.Pos pos = new PlayerWaterTracker.Pos(targetX, targetY, targetZ);
        return PlayerWaterTracker.SHARED.eligible(world, pos, ignoreSelfPlaced.getBool(), now);
    }

    private void restoreSlot(Object player) {
        if (player != null && switchBack.getBool()
                && previousSlot >= 0 && previousSlot != bucketSlot) {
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
        bucketSlot = -1;
    }

    private boolean isWater(Object world, int x, int y, int z) {
        return Worlds.waterSource(world, x + 0.5, y + 0.5, z + 0.5);
    }

    private static void prune(Map<PlayerWaterTracker.Pos, Long> map, long now) {
        map.entrySet().removeIf(entry -> entry.getValue() <= now);
    }
}
