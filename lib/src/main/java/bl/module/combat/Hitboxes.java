package bl.module.combat;

import bl.AgentLog;
import bl.mc.Reflect;
import bl.mc.Worlds;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.util.math.Box;

/**
 * Expands the client-side bounding boxes used for picking targets.
 *
 * <p>Grim rebuilds every target box on its side, so expansion can never move the
 * server's box. What expansion can do is let the crosshair reach a target at the
 * edge of the server's 3.0 reach budget. The Grim-safe cap limits expansion to
 * the distance left between the eye and the real box, so the click that the
 * expansion enables still lies inside the budget Grim measures.</p>
 */
public final class Hitboxes extends Module {

    public static Hitboxes INSTANCE;

    private final Setting horizontal = setting(Setting.decimal("Horizontal", 0.15, 0.0, 0.5));
    private final Setting vertical = setting(Setting.decimal("Vertical", 0.0, 0.0, 0.5));
    private final Setting grimSafe = setting(Setting.bool("Grim safe", true));
    private final Setting mobs = setting(Setting.bool("Mobs", true));

    public int hits;

    public Hitboxes() {
        super("Hitboxes", Category.COMBAT, true);
        INSTANCE = this;
    }

    public double expansion() {
        return enabled ? horizontal.getDouble() : 0.0;
    }

    public boolean appliesTo(Entity entity) {
        if (!enabled) {
            return false;
        }
        if (entity == null || !(entity instanceof LivingEntity)) {
            return false;
        }
        if (entity instanceof MobEntity && !mobs.getBool()) {
            return false;
        }
        MinecraftClient mc = MinecraftClient.getInstance();
        return mc != null && entity != mc.player && entity.isAlive();
    }

    /**
     * Expands the box returned by {@code Entity#getBoundingBox}. The expansion is
     * applied symmetrically after being capped by the remaining reach budget.
     */
    public Object expand(Object rawBox, Object rawEntity) {
        if (!(rawBox instanceof Box box)) {
            return rawBox;
        }
        Entity entity = rawEntity instanceof Entity typed ? typed : null;
        if (!enabled || !appliesTo(entity)) {
            return box;
        }
        double width = horizontal.getDouble();
        double height = vertical.getDouble();
        if (grimSafe.getBool()) {
            double budget = Math.max(0.0, 3.0 - eyeDistance(box));
            width = Math.min(width, budget);
            height = Math.min(height, budget);
        }
        if (width <= 0.0 && height <= 0.0) {
            return box;
        }
        hits++;
        return new Box(box.minX - width, box.minY - height, box.minZ - width,
                box.maxX + width, box.maxY + height, box.maxZ + width);
    }

    /** Shortest distance from the local player's eye to the real (unexpanded) box. */
    private static double eyeDistance(Box box) {
        Object player = Reflect.player();
        if (player == null) {
            return 0.0;
        }
        double x = Worlds.coordinate(player, "getX", "x");
        double y = Worlds.coordinate(player, "getY", "y");
        double z = Worlds.coordinate(player, "getZ", "z");
        Object eye = Reflect.call(player, "getEyeY");
        double eyeY = eye instanceof Number number ? number.doubleValue() : y + 1.62;
        double dx = axisDistance(x, box.minX, box.maxX);
        double dy = axisDistance(eyeY, box.minY, box.maxY);
        double dz = axisDistance(z, box.minZ, box.maxZ);
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static double axisDistance(double value, double min, double max) {
        return value < min ? min - value : value > max ? value - max : 0.0;
    }

    @Override
    protected void onEnable() {
        hits = 0;
    }

    @Override
    protected void onTick() {
    }

    @Override
    protected void onDisable() {
        AgentLog.info("[Bald Agent] Hitboxes bounding-box calls: " + hits);
    }
}
