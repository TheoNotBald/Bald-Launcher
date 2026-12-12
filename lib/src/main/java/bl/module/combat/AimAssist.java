package bl.module.combat;

import bl.Bl;
import bl.event.events.FrameEvent;
import bl.mc.Reflect;
import bl.mc.Worlds;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;
import bl.rotation.SmoothAim;

public final class AimAssist extends Module {

    private final Setting range = setting(Setting.decimal("Range", 4.5, 2.0, 6.0));
    private final Setting strength = setting(Setting.decimal("Strength", 0.35, 0.05, 1.0));
    private final Setting turnSpeed = setting(Setting.integer("Turn speed", 900, 60, 7200));
    private final Setting players = setting(Setting.bool("Target players", true));
    private final Setting mobs = setting(Setting.bool("Target hostile mobs", true));

    private final SmoothAim smoothAim = new SmoothAim();
    private Object target;

    public AimAssist() {
        super("AimAssist", Category.COMBAT, true);
        Bl.bus().subscribe(this, FrameEvent.class, event -> {
            if (enabled) {
                frame(event.nanos);
            }
        });
    }

    @Override
    protected void onTick() {
        // KillAura owns the rotation when it has a live target; two writers cause missed swings.
        if (KillAura.INSTANCE != null && KillAura.INSTANCE.enabled
                && KillAura.INSTANCE.currentTarget() != null) {
            target = null;
            smoothAim.reset();
            return;
        }
        Object player = Reflect.player();
        Object minecraft = Reflect.instance();
        if (player == null || minecraft == null
                || Reflect.fieldOfType(minecraft, "net/minecraft/client/gui/screens/Screen") != null) {
            target = null;
            smoothAim.reset();
            return;
        }

        if (target == null || !isValidTarget(player, target)) {
            target = select(player);
        }
        if (target == null) {
            smoothAim.reset();
        }
    }

    @Override
    protected void onDisable() {
        target = null;
        smoothAim.reset();
    }

    private void frame(long now) {
        if (KillAura.INSTANCE != null && KillAura.INSTANCE.enabled
                && KillAura.INSTANCE.currentTarget() != null) {
            smoothAim.reset();
            return;
        }
        if (AutoKbDisplace.INSTANCE != null && AutoKbDisplace.INSTANCE.isTurning()) {
            smoothAim.reset();
            return;
        }
        Object player = Reflect.player();
        Object minecraft = Reflect.instance();
        if (player == null || minecraft == null
                || Reflect.fieldOfType(minecraft, "net/minecraft/client/gui/screens/Screen") != null) {
            smoothAim.reset();
            return;
        }
        if (target == null || !isValidTarget(player, target)) {
            smoothAim.reset();
            return;
        }

        double dx = Worlds.coordinate(target, "getX", "x") - Worlds.coordinate(player, "getX", "x");
        double dz = Worlds.coordinate(target, "getZ", "z") - Worlds.coordinate(player, "getZ", "z");
        double dy = eyeY(target) - eyeY(player);
        float targetYaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0f;
        float targetPitch = (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
        targetPitch = Math.max(-90.0f, Math.min(90.0f, targetPitch));

        // A small proportional pull per frame, capped by SmoothAim's per-frame
        // step limit, reads as a mouse slide instead of a sudden correction.
        float strengthValue = (float) strength.getDouble();
        float response = 0.12f + 0.20f * strengthValue;
        smoothAim.toward(targetYaw, targetPitch, turnSpeed.getInt(), response, now);
    }

    private Object select(Object player) {
        Object best = null;
        double closest = range.getDouble() * range.getDouble();
        for (Object entity : Worlds.entitiesView()) {
            if (entity == player || !isTargetType(entity) || !Worlds.alive(entity)) {
                continue;
            }
            double distance = Worlds.distanceSquared(player, entity);
            if (Double.isFinite(distance) && distance < closest) {
                closest = distance;
                best = entity;
            }
        }
        return best;
    }

    private boolean isValidTarget(Object player, Object candidate) {
        if (candidate == null || candidate == player || !isTargetType(candidate) || !Worlds.alive(candidate)) {
            return false;
        }
        double distance = Worlds.distanceSquared(player, candidate);
        return Double.isFinite(distance) && distance <= range.getDouble() * range.getDouble();
    }

    private double eyeY(Object entity) {
        Object value = Reflect.call(entity, "getEyeY");
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        double y = Worlds.coordinate(entity, "getY", "y");
        Object height = Reflect.call(entity, "getHeight");
        double h = height instanceof Number number ? number.doubleValue() : 1.8;
        return y + h * 0.85;
    }

    private boolean isTargetType(Object entity) {
        return (players.getBool() && Worlds.isPlayer(entity))
                || (mobs.getBool() && Worlds.isHostileMob(entity));
    }
}
