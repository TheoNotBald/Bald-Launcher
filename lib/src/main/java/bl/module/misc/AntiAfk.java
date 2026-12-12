package bl.module.misc;

import java.lang.reflect.Constructor;
import java.util.List;

import bl.AgentLog;
import bl.mc.KeyHold;
import bl.mc.Reflect;
import bl.mc.Types;
import bl.mc.Worlds;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;

/**
 * Keeps an idle session alive: every interval the player makes one small,
 * reversible movement, and if the connection drops the module rejoins the last
 * server after the configured delay.
 *
 * <p>The movement goes through the vanilla key bindings, so the input packet
 * and the position the server simulates agree. A step alternates left and right
 * so the player ends up where they started, and it is skipped when the block
 * next to the player is not solid ground.</p>
 */
public final class AntiAfk extends Module {

    private static final int STEP_TICKS = 5;
    private static final int JUMP_TICKS = 2;
    private static final float ROTATION = 2.5f;

    private final Setting interval = setting(Setting.integer("Interval", 30, 5, 300));
    private final Setting mode = setting(Setting.enumeration("Mode", "Step",
            List.of("Step", "Jump", "Rotate")));
    private final Setting autoReconnect = setting(Setting.bool("AutoReconnect", true));
    private final Setting reconnectDelay = setting(
            Setting.integer("ReconnectDelay", 5, 1, 300, () -> autoReconnect.getBool()));

    private final KeyHold left = new KeyHold("keyLeft");
    private final KeyHold right = new KeyHold("keyRight");
    private final KeyHold jump = new KeyHold("keyJump");

    private int idleTicks;
    private int actionTicks;
    private boolean stepLeft;
    private boolean turnLeft;
    private double lastX;
    private double lastY;
    private double lastZ;
    private boolean hasPosition;

    private int reconnectWait = -1;
    private Object serverEntry;
    private String serverAddress;
    private boolean reconnectFailureReported;

    public AntiAfk() {
        super("AntiAfk", Category.MISC);
    }

    @Override
    protected void onTick() {
        Object minecraft = Reflect.instance();
        if (minecraft == null) {
            return;
        }
        Object player = Reflect.player();
        if (player != null) {
            reconnectWait = -1;
            captureServer(minecraft);
            maintain(player, minecraft);
            return;
        }
        cancelAction();
        maintainConnection(minecraft);
    }

    @Override
    protected void onDisable() {
        cancelAction();
        reconnectWait = -1;
        idleTicks = 0;
        hasPosition = false;
        reconnectFailureReported = false;
    }

    /** Moves the player a little once the plain interval has elapsed. */
    private void maintain(Object player, Object minecraft) {
        if (Reflect.getField(minecraft, "currentScreen") != null) {
            cancelAction();
            idleTicks = 0;
            return;
        }
        if (actionTicks > 0) {
            if (!Worlds.onGround(player)) {
                cancelAction();
                return;
            }
            actionTicks--;
            if (actionTicks == 0) {
                cancelAction();
            }
            return;
        }
        double x = Reflect.posX();
        double y = Reflect.posY();
        double z = Reflect.posZ();
        boolean moved = hasPosition
                && (x - lastX) * (x - lastX)
                        + (y - lastY) * (y - lastY)
                        + (z - lastZ) * (z - lastZ) > 0.0025;
        lastX = x;
        lastY = y;
        lastZ = z;
        hasPosition = true;
        if (moved) {
            idleTicks = 0;
            return;
        }
        if (++idleTicks < interval.getInt() * 20) {
            return;
        }
        idleTicks = 0;
        perform(player, x, y, z);
    }

    private void perform(Object player, double x, double y, double z) {
        switch (mode.getEnum()) {
            case "Step" -> step(player, x, y, z);
            case "Jump" -> jump(player, x, y, z);
            default -> {
                turnLeft = !turnLeft;
                Reflect.applyRotation(Reflect.yaw() + (turnLeft ? ROTATION : -ROTATION),
                        Reflect.pitch());
            }
        }
    }

    /** Short strafe burst, alternating direction so net displacement stays small. */
    private void step(Object player, double x, double y, double z) {
        if (!Worlds.onGround(player)) {
            return;
        }
        stepLeft = !stepLeft;
        if (!groundAhead(x, y, z)) {
            return;
        }
        if (stepLeft) {
            left.set(true);
        } else {
            right.set(true);
        }
        actionTicks = STEP_TICKS;
    }

    /** The destination block must be solid ground, never a drop. */
    private boolean groundAhead(double x, double y, double z) {
        Object world = Reflect.world();
        if (world == null) {
            return false;
        }
        double yaw = Math.toRadians(Reflect.yaw());
        double direction = stepLeft ? 1.0 : -1.0;
        double dx = Math.cos(yaw) * direction;
        double dz = Math.sin(yaw) * direction;
        return Worlds.solid(world, x + dx * 0.8, y - 0.5, z + dz * 0.8);
    }

    /** A jump in place, only with ground below and head room above. */
    private void jump(Object player, double x, double y, double z) {
        if (!Worlds.onGround(player)) {
            return;
        }
        Object world = Reflect.world();
        if (world != null && Worlds.solid(world, x, y + 2.0, z)) {
            return;
        }
        jump.set(true);
        actionTicks = JUMP_TICKS;
    }

    private void cancelAction() {
        actionTicks = 0;
        left.release();
        right.release();
        jump.release();
    }

    /** Remembers the last multiplayer server while the player is still in it. */
    private void captureServer(Object minecraft) {
        Object entry = Reflect.call(minecraft, "getCurrentServerEntry");
        if (entry == null) {
            Object network = Reflect.call(minecraft, "getNetworkHandler");
            entry = network == null ? null : Reflect.call(network, "getServerInfo");
        }
        if (entry == null) {
            return;
        }
        Object address = Reflect.getFieldAny(entry, "address", "ip");
        if (address instanceof String value && !value.isBlank()) {
            serverEntry = entry;
            serverAddress = value;
        }
    }

    private void maintainConnection(Object minecraft) {
        if (!autoReconnect.getBool() || serverAddress == null) {
            reconnectWait = -1;
            return;
        }
        Object screen = Reflect.getField(minecraft, "currentScreen");
        if (!disconnected(screen)) {
            // Keep the countdown while the connect screen is up; any other
            // screen means the player left on purpose.
            if (screen != null && !Types.isInstanceOf(screen,
                    "net/minecraft/client/gui/screens/ConnectScreen")) {
                reconnectWait = -1;
            }
            return;
        }
        if (reconnectWait < 0) {
            reconnectWait = reconnectDelay.getInt() * 20;
            AgentLog.info("[Bald AntiAfk] Connection lost; reconnecting to " + serverAddress
                    + " in " + reconnectDelay.getInt() + "s");
            return;
        }
        if (reconnectWait > 0) {
            reconnectWait--;
            return;
        }
        reconnectWait = reconnectDelay.getInt() * 20;
        reconnect(minecraft, screen);
    }

    private static boolean disconnected(Object screen) {
        if (Types.isInstanceOf(screen, "net/minecraft/client/gui/screens/DisconnectedScreen")) {
            return true;
        }
        return screen != null && screen.getClass().getSimpleName().contains("Disconnect");
    }

    private void reconnect(Object minecraft, Object screen) {
        Object address = parseAddress(serverAddress);
        Object data = serverEntry != null ? serverEntry : buildServerData(serverAddress);
        Class<?> connectScreen = Types.find("net/minecraft/client/gui/screens/ConnectScreen");
        if (address == null || data == null || connectScreen == null) {
            fail("Could not rebuild the connection to " + serverAddress);
            return;
        }
        if (!Reflect.invoke(connectScreen, "startConnecting",
                screen, minecraft, address, data, false, null)) {
            fail("Could not start the reconnect to " + serverAddress);
            return;
        }
        reconnectFailureReported = false;
        AgentLog.info("[Bald AntiAfk] Reconnecting to " + serverAddress);
    }

    private void fail(String message) {
        if (reconnectFailureReported) {
            return;
        }
        reconnectFailureReported = true;
        AgentLog.error("[Bald AntiAfk] " + message);
    }

    private static Object parseAddress(String value) {
        Class<?> type = Types.find("net/minecraft/client/multiplayer/resolver/ServerAddress");
        if (type == null) {
            type = Types.find("net/minecraft/client/network/ServerAddress");
        }
        if (type == null) {
            return null;
        }
        Object parsed = Reflect.call(type, "parseString", value);
        if (parsed != null) {
            return parsed;
        }
        int split = value.lastIndexOf(':');
        if (split <= 0 || split == value.length() - 1) {
            return null;
        }
        try {
            int port = Integer.parseInt(value.substring(split + 1));
            Constructor<?> constructor = type.getDeclaredConstructor(String.class, int.class);
            constructor.setAccessible(true);
            return constructor.newInstance(value.substring(0, split), port);
        } catch (ReflectiveOperationException | NumberFormatException error) {
            return null;
        }
    }

    private static Object buildServerData(String address) {
        Class<?> type = Types.find("net/minecraft/client/multiplayer/ServerData");
        Class<?> kind = Types.find("net/minecraft/client/multiplayer/ServerData$Type");
        Object other = kind == null ? null : Reflect.call(kind, "OTHER");
        if (type == null || other == null) {
            return null;
        }
        try {
            Constructor<?> constructor = type.getDeclaredConstructor(String.class, String.class, kind);
            constructor.setAccessible(true);
            return constructor.newInstance("Bald AutoReconnect", address, other);
        } catch (ReflectiveOperationException error) {
            return null;
        }
    }
}
