package bl.module.combat;

import bl.mc.Packets;
import bl.mc.Reflect;
import bl.mc.Types;
import bl.mc.Worlds;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;
/**
 * Fakes the fall distance the server uses for the mace's smash attack.
 *
 * <p>The sequence mirrors LiquidBounce's MaceKill: climb the server-side
 * position in ten-block steps (so Paper's teleport guard accepts each one), send
 * the configured height, then send the real position again before the attack
 * packet. This is a packet exploit, not a movement-legit bypass; Grim and other
 * movement checks can reject it.</p>
 */
public final class MaceKill extends Module {

    public static MaceKill INSTANCE;

    private final Setting fallHeight = setting(Setting.integer("Fall height", 22, 1, 170));
    private final Setting clearPath = setting(Setting.bool("Clear path only", true));

    public MaceKill() {
        super("MaceKill", Category.COMBAT, true);
        INSTANCE = this;
    }

    /**
     * Fall height this module contributes to the next attack, or 0 when the
     * module is off or the player is not holding a mace. The attack hook takes
     * the tallest of MaceKill and MaceDMG and spoofs it once.
     */
    public int spoofHeight(Object player) {
        if (!enabled || player == null || !holdingMace(player)) {
            return 0;
        }
        return height(player);
    }

    @Override
    protected void onTick() {
    }

    static boolean holdingMace(Object player) {
        Object stack = Reflect.call(player, "getMainHandStack");
        if (stack == null) {
            stack = Reflect.call(player, "getMainHandItem");
        }
        Object item = stack == null ? null : Reflect.call(stack, "getItem");
        return Types.isInstanceOf(item, "net/minecraft/item/MaceItem")
                || (item != null && item.getClass().getSimpleName().contains("Mace"));
    }

    private int height(Object player) {
        int requested = fallHeight.getInt();
        if (!clearPath.getBool()) {
            return requested;
        }
        Object world = Reflect.world();
        if (world == null) {
            return requested;
        }
        double x = Worlds.coordinate(player, "getX", "x");
        double y = Worlds.coordinate(player, "getY", "y");
        double z = Worlds.coordinate(player, "getZ", "z");
        int feet = (int) Math.floor(y);
        for (int offset = 1; offset <= requested; offset++) {
            if (Worlds.solid(world, x, feet + offset, z)) {
                return offset - 1;
            }
        }
        return requested;
    }

    /**
     * Sends the fake climb and return packets. Public so MaceDMG can reuse the
     * exact packet order instead of maintaining a second, drifting copy.
     */
    public static void spoofFall(Object player, int height) {
        double x = Worlds.coordinate(player, "getX", "x");
        double y = Worlds.coordinate(player, "getY", "y");
        double z = Worlds.coordinate(player, "getZ", "z");
        Object collision = Reflect.getField(player, "horizontalCollision");
        boolean horizontal = collision instanceof Boolean value && value;
        if (height <= 10) {
            // Two identical packets neutralise the horizontal difference on
            // servers that compare the last position before the teleport.
            for (int index = 0; index < 2; index++) {
                Packets.send(Packets.position(x, y, z, false, horizontal));
            }
        } else {
            for (int step = 10; step < height; step += 10) {
                Packets.send(Packets.position(x, y + step, z, false, horizontal));
            }
        }
        Packets.send(Packets.position(x, y + height, z, false, horizontal));
        // Descend in the same ten-block steps. A single packet that drops the
        // whole height is rejected by the server's "moved too quickly" check
        // before it updates fall distance, so the smash landed with no bonus;
        // each accepted step adds its drop to the server-side fall distance.
        for (int step = height - 10; step > 0; step -= 10) {
            Packets.send(Packets.position(x, y + step, z, false, horizontal));
        }
        Packets.send(Packets.position(x, y, z, false, horizontal));
    }
}
