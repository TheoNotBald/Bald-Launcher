package bl.mc;

import java.lang.reflect.Constructor;

import bl.Bl;

/**
 * Reflection-based constructors and senders for the handful of packets the
 * movement modules need. Namespace-specific class names are resolved through
 * {@link Types}, so the same code works in a Fabric intermediary runtime and in
 * a vanilla official-name runtime.
 */
public final class Packets {

    private Packets() {
    }

    public static boolean send(Object packet) {
        if (packet == null) {
            return false;
        }
        Object minecraft = Reflect.instance();
        Object network = minecraft == null ? null : Reflect.call(minecraft, "getNetworkHandler");
        if (network != null && Reflect.invoke(network, "sendPacket", packet)) {
            return true;
        }
        Object connection = Bl.connection();
        return connection != null && Reflect.invoke(connection, "send", packet);
    }

    /** A full position + rotation + ground movement packet for the local player. */
    public static Object fullMove(Object player) {
        if (player == null) {
            return null;
        }
        Object collision = Reflect.getField(player, "horizontalCollision");
        return construct("net/minecraft/network/packet/c2s/play/PlayerMoveC2SPacket$Full",
                new Class<?>[] { double.class, double.class, double.class, float.class, float.class,
                        boolean.class, boolean.class },
                Worlds.coordinate(player, "getX", "x"),
                Worlds.coordinate(player, "getY", "y"),
                Worlds.coordinate(player, "getZ", "z"),
                Reflect.yaw(),
                Reflect.pitch(),
                Worlds.onGround(player),
                collision instanceof Boolean value && value);
    }

    public static Object position(double x, double y, double z, boolean onGround,
            boolean horizontalCollision) {
        return construct("net/minecraft/network/packet/c2s/play/PlayerMoveC2SPacket$PositionAndOnGround",
                new Class<?>[] { double.class, double.class, double.class, boolean.class, boolean.class },
                x, y, z, onGround, horizontalCollision);
    }

    public static Object keepAlive(long id) {
        return construct("net/minecraft/network/packet/c2s/common/KeepAliveC2SPacket",
                new Class<?>[] { long.class }, id);
    }

    /** Tells the server which hotbar slot the client switched to. */
    public static Object heldSlot(int slot) {
        return construct("net/minecraft/network/packet/c2s/play/UpdateSelectedSlotC2SPacket",
                new Class<?>[] { int.class }, slot);
    }

    private static Object construct(String typeName, Class<?>[] parameters, Object... arguments) {
        Class<?> type = Types.find(typeName);
        if (type == null) {
            return null;
        }
        try {
            Constructor<?> constructor = type.getDeclaredConstructor(parameters);
            constructor.setAccessible(true);
            return constructor.newInstance(arguments);
        } catch (ReflectiveOperationException error) {
            Bl.reportFailure("Packet construction " + typeName, error);
            return null;
        }
    }
}
