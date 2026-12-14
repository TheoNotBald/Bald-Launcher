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

    /** Full movement packet with explicit values, used when rebuilding one. */
    public static Object full(double x, double y, double z, float yaw, float pitch,
            boolean onGround, boolean horizontalCollision) {
        return construct("net/minecraft/network/packet/c2s/play/PlayerMoveC2SPacket$Full",
                new Class<?>[] { double.class, double.class, double.class, float.class, float.class,
                        boolean.class, boolean.class },
                x, y, z, yaw, pitch, onGround, horizontalCollision);
    }

    /** Rotation-only movement packet, used to flick the server-side yaw for one packet. */
    public static Object look(float yaw, float pitch, boolean onGround,
            boolean horizontalCollision) {
        return construct("net/minecraft/network/packet/c2s/play/PlayerMoveC2SPacket$LookAndOnGround",
                new Class<?>[] { float.class, float.class, boolean.class, boolean.class },
                yaw, pitch, onGround, horizontalCollision);
    }

    public static Object position(double x, double y, double z, boolean onGround,
            boolean horizontalCollision) {
        return construct("net/minecraft/network/packet/c2s/play/PlayerMoveC2SPacket$PositionAndOnGround",
                new Class<?>[] { double.class, double.class, double.class, boolean.class, boolean.class },
                x, y, z, onGround, horizontalCollision);
    }

    /** Ground-only movement packet, used when the original carried no other change. */
    public static Object onGroundOnly(boolean onGround, boolean horizontalCollision) {
        return construct("net/minecraft/network/packet/c2s/play/PlayerMoveC2SPacket$OnGroundOnly",
                new Class<?>[] { boolean.class, boolean.class }, onGround, horizontalCollision);
    }

    public static Object keepAlive(long id) {
        return construct("net/minecraft/network/packet/c2s/common/KeepAliveC2SPacket",
                new Class<?>[] { long.class }, id);
    }

    /**
     * Asks the server to tab-complete a command. Bukkit suggests every plugin
     * name for {@code /version <tab>}, which is how the scan finds plugins that
     * have no namespaced command of their own.
     */
    public static Object commandSuggestion(int id, String command) {
        return construct("net/minecraft/network/protocol/game/ServerboundCommandSuggestionPacket",
                new Class<?>[] { int.class, String.class }, id, command);
    }

    /** Builds a raw attack packet for the deferred combat path. */
    public static boolean attackEntity(Object target, boolean sneaking) {
        if (target == null) {
            return false;
        }
        Class<?> type = Types.find("net/minecraft/network/protocol/game/ServerboundInteractPacket");
        if (type == null) {
            type = Types.find("net/minecraft/network/packet/c2s/play/PlayerInteractEntityC2SPacket");
        }
        if (type == null) {
            return false;
        }
        Object packet = Reflect.call(type, "createAttackPacket", target, sneaking);
        if (packet == null) {
            packet = Reflect.call(type, "attack", target, sneaking);
        }
        return send(packet);
    }

    /**
     * Sends a sprint command immediately. The client normally sends it at the
     * end of the tick, after an attack, so a deferred hit needs this to reach
     * the server first.
     */
    public static boolean sprint(boolean start) {
        Object player = Reflect.player();
        Class<?> modeType = Types.find(
                "net/minecraft/network/packet/c2s/play/ClientCommandC2SPacket$Mode");
        Class<?> entityType = Types.find("net/minecraft/world/entity/Entity");
        if (player == null || modeType == null || entityType == null) {
            return false;
        }
        Object mode = Reflect.call(modeType, "valueOf",
                start ? "START_SPRINTING" : "STOP_SPRINTING");
        if (mode == null) {
            return false;
        }
        Object packet = construct("net/minecraft/network/packet/c2s/play/ClientCommandC2SPacket",
                new Class<?>[] { entityType, modeType }, player, mode);
        return send(packet);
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
