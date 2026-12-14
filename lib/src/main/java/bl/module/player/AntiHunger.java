package bl.module.player;

import bl.mc.Packets;
import bl.mc.Reflect;
import bl.mc.Types;
import bl.mc.Worlds;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;

/**
 * Reduces hunger drain by hiding the two server-side states that add most of
 * the exhaustion: sprinting and standing on the ground. The client keeps
 * sprinting and walking normally; only the packets the server receives change.
 *
 * <p>The server adds the sprint exhaustion when it receives START_SPRINTING, so
 * that command is dropped. The ground flag is cleared on movement packets while
 * the player stands, but the first packet after a fall is always let through,
 * so the server still resets its fall distance and fall damage is unchanged.
 * Water, vehicles and block breaking are left alone. Distance, mining and
 * attack exhaustion still apply on the server: this module reduces hunger
 * loss, it does not remove it.</p>
 */
public final class AntiHunger extends Module {

    public static AntiHunger INSTANCE;

    /** Guards the replacement packet from passing through this hook again. */
    private static final ThreadLocal<Boolean> REPLACING = ThreadLocal.withInitial(() -> Boolean.FALSE);
    /** Time a deliberate sprint command, such as a sprint hit, stays allowed. */
    private static final long SPRINT_GRACE_NANOS = 400_000_000L;

    private final Setting hideSprint = setting(Setting.bool("Hide sprint", true));
    private final Setting fakeAirborne = setting(Setting.bool("Fake airborne", true));

    private boolean wasOnGround;
    private long sprintGraceUntil;
    /** True while the server has not been told about the player's sprint. */
    private boolean serverSprintHidden;

    public AntiHunger() {
        super("AntiHunger", Category.PLAYER);
        INSTANCE = this;
    }

    @Override
    protected void onEnable() {
        Object player = Reflect.player();
        wasOnGround = player != null && Worlds.onGround(player);
        sprintGraceUntil = 0L;
    }

    @Override
    protected void onDisable() {
        restoreServerSprint();
        wasOnGround = false;
        sprintGraceUntil = 0L;
    }

    @Override
    protected void onTick() {
        // Turning the setting off must also undo the hidden state; the server
        // never saw the START_SPRINTING the client sent at the time.
        if (!hideSprint.getBool()) {
            restoreServerSprint();
        }
    }

    /** Entry point for the outgoing-packet hook; true drops the packet. */
    public boolean onSend(Object packet) {
        if (!enabled || packet == null || REPLACING.get()) {
            return false;
        }
        if (hideSprint.getBool() && startsSprint(packet)) {
            if (System.nanoTime() <= sprintGraceUntil) {
                sprintGraceUntil = 0L;
                serverSprintHidden = false;
                return false;
            }
            serverSprintHidden = true;
            return true;
        }
        if (!Types.isInstanceOf(packet,
                "net/minecraft/network/packet/c2s/play/PlayerMoveC2SPacket")) {
            return false;
        }
        Object player = Reflect.player();
        if (player == null) {
            return false;
        }
        // Track the real ground state even while the spoof is off, so turning
        // it on in mid-air still lets the landing packet through.
        boolean grounded = Worlds.onGround(player);
        boolean landing = grounded && !wasOnGround;
        wasOnGround = grounded;
        if (!fakeAirborne.getBool()) {
            return false;
        }
        return hideGround(packet, player, landing);
    }

    /** True while the module keeps the server from seeing a sprint. */
    public static boolean hidesSprint() {
        AntiHunger module = INSTANCE;
        return module != null && module.enabled && module.hideSprint.getBool();
    }

    /**
     * Lets the next sprint command pass. A module that starts a sprint on
     * purpose, such as a sprint hit, must still reach the server once.
     */
    public static void allowSprintPacket() {
        AntiHunger module = INSTANCE;
        if (module != null) {
            module.sprintGraceUntil = System.nanoTime() + SPRINT_GRACE_NANOS;
        }
    }

    /**
     * Shows the server a sprint again when one was hidden. A sprint hit needs
     * the server-side sprint flag, so a combat module calls this before its
     * attack. Does nothing when no sprint is hidden.
     */
    public static void showSprintToServer() {
        AntiHunger module = INSTANCE;
        if (module == null || !hidesSprint() || !module.serverSprintHidden) {
            return;
        }
        Object player = Reflect.player();
        if (player == null || !Boolean.TRUE.equals(Reflect.call(player, "isSprinting"))) {
            return;
        }
        module.sprintGraceUntil = System.nanoTime() + SPRINT_GRACE_NANOS;
        if (!Packets.sprint(true)) {
            module.sprintGraceUntil = 0L;
        }
    }

    /** Sends the missing sprint command when the module stops hiding it. */
    private static void restoreServerSprint() {
        AntiHunger module = INSTANCE;
        if (module == null || !module.serverSprintHidden) {
            return;
        }
        module.serverSprintHidden = false;
        Object player = Reflect.player();
        if (player == null || !Boolean.TRUE.equals(Reflect.call(player, "isSprinting"))) {
            return;
        }
        module.sprintGraceUntil = System.nanoTime() + SPRINT_GRACE_NANOS;
        Packets.sprint(true);
    }

    private boolean hideGround(Object packet, Object player, boolean landing) {
        if (landing) {
            // The first standing packet after a fall must reach the server, or
            // its fall distance never resets and the landing hurts.
            return false;
        }
        if (Boolean.TRUE.equals(Reflect.call(player, "hasVehicle")) || Worlds.inLiquid(player)) {
            return false;
        }
        Object minecraft = Reflect.instance();
        Object interaction = Reflect.getFieldAny(minecraft, "interactionManager", "gameMode");
        if (Boolean.TRUE.equals(Reflect.call(interaction, "isBreakingBlock"))) {
            return false;
        }
        double fallDistance = Worlds.fallDistance(player);
        if (!(fallDistance <= 0.0)) {
            return false;
        }
        if (!Boolean.TRUE.equals(Reflect.call(packet, "isOnGround"))) {
            return false;
        }
        Object replacement = rebuild(packet);
        if (replacement == null) {
            return false;
        }
        REPLACING.set(Boolean.TRUE);
        try {
            return Packets.send(replacement);
        } finally {
            REPLACING.set(Boolean.FALSE);
        }
    }

    /**
     * Builds the same movement packet with the ground flag off. The packet type
     * follows the fields the original carried, so position and look updates are
     * kept exactly as the game sent them.
     */
    private static Object rebuild(Object packet) {
        boolean position = Boolean.TRUE.equals(Reflect.call(packet, "changesPosition"));
        boolean look = Boolean.TRUE.equals(Reflect.call(packet, "changesLook"));
        boolean collision = Boolean.TRUE.equals(Reflect.call(packet, "horizontalCollision"));
        if (!position && !look) {
            return Packets.onGroundOnly(false, collision);
        }
        float yaw = packetFloat(packet, "getYaw", "getYRot", Reflect.yaw());
        float pitch = packetFloat(packet, "getPitch", "getXRot", Reflect.pitch());
        if (!position) {
            return Packets.look(yaw, pitch, false, collision);
        }
        double x = packetDouble(packet, "getX", Reflect.posX());
        double y = packetDouble(packet, "getY", Reflect.posY());
        double z = packetDouble(packet, "getZ", Reflect.posZ());
        if (!look) {
            return Packets.position(x, y, z, false, collision);
        }
        return Packets.full(x, y, z, yaw, pitch, false, collision);
    }

    private static float packetFloat(Object packet, String name, String fallbackName, float fallback) {
        Object value = Reflect.call(packet, name, fallback);
        if (!(value instanceof Number)) {
            value = Reflect.call(packet, fallbackName, fallback);
        }
        return value instanceof Number number ? number.floatValue() : fallback;
    }

    private static double packetDouble(Object packet, String name, double fallback) {
        Object value = Reflect.call(packet, name, fallback);
        return value instanceof Number number ? number.doubleValue() : fallback;
    }

    private static boolean startsSprint(Object packet) {
        if (!Types.isInstanceOf(packet,
                "net/minecraft/network/packet/c2s/play/ClientCommandC2SPacket")) {
            return false;
        }
        Object mode = Reflect.call(packet, "getMode");
        if (mode == null) {
            mode = Reflect.getField(packet, "mode");
        }
        return "START_SPRINTING".equals(String.valueOf(mode));
    }
}
