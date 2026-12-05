package bl.module.movement;

import bl.mc.Reflect;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;

/** Multiplies elytra velocity while the player is gliding. */
public final class ElytraSpeed extends Module {

    private final Setting speed = setting(Setting.decimal("Speed", 1.50, 1.0, 3.0));
    private final Setting vertical = setting(Setting.decimal("Vertical boost", 0.00, 0.0, 0.50));

    public ElytraSpeed() {
        super("ElytraSpeed", Category.MOVEMENT, true);
    }

    @Override
    protected void onTick() {
        Object player = Reflect.player();
        if (player == null) {
            return;
        }
        Object gliding = Reflect.call(player, "isGliding");
        if (!(gliding instanceof Boolean value && value)) {
            gliding = Reflect.call(player, "isFallFlying");
        }
        if (!(gliding instanceof Boolean value && value)) {
            return;
        }
        Object motion = Reflect.call(player, "getDeltaMovement");
        if (motion == null) {
            return;
        }
        double x = component(motion, "x");
        double y = component(motion, "y");
        double z = component(motion, "z");
        double factor = speed.getDouble();
        double boost = vertical.getDouble();
        // Multiplying the live velocity every tick compounds. Cap the horizontal
        // result so a high slider value cannot turn into an instant kick.
        double horizontal = Math.sqrt(x * x + z * z);
        if (horizontal > 0.0 && horizontal * factor > 3.0) {
            factor = 3.0 / horizontal;
        }
        if (!Reflect.invoke(player, "setDeltaMovement", x * factor,
                Math.min(4.0, y + boost), z * factor)) {
            return;
        }
    }

    private static double component(Object vector, String axis) {
        Object value = Reflect.getField(vector, axis);
        if (!(value instanceof Number)) {
            value = Reflect.call(vector, axis);
        }
        return value instanceof Number number ? number.doubleValue() : 0.0;
    }
}
