package bl.module.player;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import bl.Bl;
import bl.event.events.FrameEvent;
import bl.mc.Interactions;
import bl.mc.Reflect;
import bl.mc.Worlds;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;
import bl.rotation.SmoothAim;

/**
 * Breaks cobwebs around the player, one at a time, as if the attack key were
 * held on each one. Silent mode leaves the camera alone; the server only checks
 * distance for block breaking, so the block can be cleared without looking at
 * it. Smooth mode turns onto the web through {@link SmoothAim} first.
 */
public final class AutoDrainWeb extends Module {

    public static AutoDrainWeb INSTANCE;

    private static final String SILENT = "Silent";
    private static final String SMOOTH = "Smooth";
    private static final long SCAN_INTERVAL_MS = 200L;
    private static final long FAILED_MEMORY_MS = 1_500L;
    private static final long BREAK_TIMEOUT_MS = 15_000L;
    private static final float AIM_TOLERANCE = 2.0f;
    private static final float AIM_RESPONSE = 0.35f;

    private record Pos(int x, int y, int z) {
    }

    private final Setting range = setting(Setting.decimal("Range", 4.0, 1.5, 4.5));
    private final Setting delay = setting(Setting.integer("Break delay", 100, 0, 2000));
    private final Setting rotation = setting(Setting.enumeration("Rotation", SILENT,
            List.of(SILENT, SMOOTH)));
    private final Setting aimSpeed = setting(Setting.integer("Aim speed", 600, 60, 7200,
            () -> SMOOTH.equals(rotation.getEnum())));

    private final SmoothAim aim = new SmoothAim();
    private final Map<Pos, Long> failed = new HashMap<>();

    private int targetX;
    private int targetY;
    private int targetZ;
    private boolean hasTarget;
    private float targetYaw;
    private float targetPitch;
    private String face = "UP";
    private boolean breaking;
    private long breakStartedAt;
    private long nextActionAt;
    private long nextScanAt;

    public AutoDrainWeb() {
        super("AutoDrainWeb", Category.PLAYER);
        INSTANCE = this;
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
        breaking = false;
        failed.clear();
        nextActionAt = 0L;
        nextScanAt = 0L;
    }

    @Override
    protected void onDisable() {
        cancelBreak(Interactions.gameMode());
        aim.reset();
        clearTarget();
    }

    @Override
    protected void onTick() {
        Object player = Reflect.player();
        Object world = Reflect.world();
        Object gameMode = Interactions.gameMode();
        if (player == null || world == null || gameMode == null) {
            cancelBreak(gameMode);
            return;
        }
        if (Interactions.screenOpen()) {
            cancelBreak(gameMode);
            return;
        }
        long now = System.currentTimeMillis();
        prune(failed, now);
        if (hasTarget && (!Interactions.isCobweb(world, targetX, targetY, targetZ)
                || Interactions.eyeDistanceToBlock(player, targetX, targetY, targetZ)
                        > range.getDouble() + 0.5)) {
            finish(gameMode, true, now);
            return;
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
        if (!breaking) {
            if (!Interactions.startBreak(gameMode, targetX, targetY, targetZ, face)) {
                failed.put(new Pos(targetX, targetY, targetZ), now + FAILED_MEMORY_MS);
                clearTarget();
                nextActionAt = now + Math.max(0, delay.getInt());
                nextScanAt = Math.max(nextScanAt, nextActionAt);
                return;
            }
            breaking = true;
            breakStartedAt = now;
        }
        boolean progressed = Interactions.continueBreak(gameMode, targetX, targetY, targetZ, face);
        if (!progressed && Interactions.isCobweb(world, targetX, targetY, targetZ)) {
            // Something else cleared the client break state; let the next tick
            // start the break again instead of stalling until the timeout.
            breaking = false;
        }
        if (!Interactions.isCobweb(world, targetX, targetY, targetZ)) {
            finish(gameMode, true, now);
        } else if (now - breakStartedAt > BREAK_TIMEOUT_MS) {
            finish(gameMode, false, now);
        }
    }

    private void findTarget(Object player, Object world, long now) {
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
                    if (failed.containsKey(pos) || !Interactions.isCobweb(world, x, y, z)) {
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
        targetX = bestX;
        targetY = bestY;
        targetZ = bestZ;
        face = Interactions.faceToward(player, targetX, targetY, targetZ);
        float[] angles = Interactions.anglesTo(player,
                targetX + 0.5, targetY + 0.5, targetZ + 0.5);
        targetYaw = angles[0];
        targetPitch = angles[1];
        hasTarget = true;
        breaking = false;
        aim.reset();
        nextActionAt = now;
    }

    private void finish(Object gameMode, boolean success, long now) {
        cancelBreak(gameMode);
        if (!success) {
            failed.put(new Pos(targetX, targetY, targetZ), now + FAILED_MEMORY_MS);
        }
        clearTarget();
        nextActionAt = now + Math.max(0, delay.getInt());
        nextScanAt = Math.max(nextScanAt, nextActionAt);
    }

    private void cancelBreak(Object gameMode) {
        if (breaking) {
            Interactions.cancelBreak(gameMode);
            breaking = false;
        }
    }

    /** True while the module is driving a vanilla break the client must not cancel. */
    public boolean holdsBreak() {
        return enabled && breaking;
    }

    private boolean aimedAt() {
        return Math.abs(SmoothAim.wrap(targetYaw - Reflect.yaw())) <= AIM_TOLERANCE
                && Math.abs(targetPitch - Reflect.pitch()) <= AIM_TOLERANCE;
    }

    private void clearTarget() {
        hasTarget = false;
    }

    private static void prune(Map<Pos, Long> map, long now) {
        map.entrySet().removeIf(entry -> entry.getValue() <= now);
    }
}
