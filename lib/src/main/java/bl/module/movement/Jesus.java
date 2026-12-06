package bl.module.movement;

import java.util.List;

import bl.mc.Interactions;
import bl.mc.Packets;
import bl.mc.Reflect;
import bl.mc.Worlds;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;

/**
 * Keeps the player on the surface of water by holding them against it.
 *
 * <p>Packet mode spoofs the on-ground flag on a movement packet each tick.
 * Bounce mode gives a small upward velocity instead, which looks more like
 * swimming on the surface but still gets flagged by strict movement checks.</p>
 */
public final class Jesus extends Module {

    private final Setting mode = setting(Setting.enumeration("Mode", "Bounce",
            List.of("Bounce", "Packet")));
    private final Setting onlySurface = setting(Setting.bool("Only at the surface", true));
    private final Setting boost = setting(Setting.decimal("Bounce boost", 0.08, 0.01, 0.3));

    public Jesus() {
        super("Jesus", Category.MOVEMENT);
    }

    @Override
    protected void onTick() {
        Object player = Reflect.player();
        Object world = Reflect.world();
        if (player == null || world == null) {
            return;
        }
        if (!Boolean.TRUE.equals(Reflect.call(player, "isTouchingWater"))
                || Boolean.TRUE.equals(Reflect.call(player, "isInLava"))) {
            return;
        }
        double x = Worlds.coordinate(player, "getX", "x");
        double y = Worlds.coordinate(player, "getY", "y");
        double z = Worlds.coordinate(player, "getZ", "z");
        int blockX = (int) Math.floor(x);
        int blockY = (int) Math.floor(y);
        int blockZ = (int) Math.floor(z);
        if (onlySurface.getBool() && !Interactions.isAir(world, blockX, blockY + 1, blockZ)) {
            return;
        }
        Reflect.setField(player, "fallDistance", 0.0d);
        if ("Packet".equals(mode.getEnum())) {
            Reflect.invoke(player, "setOnGround", true);
            Packets.send(Packets.position(x, y, z, true, false));
            return;
        }
        Object velocity = Reflect.call(player, "getVelocity");
        double vx = component(velocity, "x");
        double vy = component(velocity, "y");
        double vz = component(velocity, "z");
        if (vy < boost.getDouble()) {
            Reflect.invoke(player, "setVelocity", vx, boost.getDouble(), vz);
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
