package bl.mc;

import bl.AgentLog;
import bl.Bl;

/**
 * Camera-only freecam and freelook.
 *
 * <p>Nothing here changes the player entity. The server keeps receiving the
 * same position and rotation, and no packet is built from the camera, so a
 * server-side freecam check has nothing to see. Freecam also clears the
 * movement, attack and use bindings before the player ticks, so the body stands
 * still and cannot interact through the detached camera. Freelook leaves normal
 * movement and attacks on the player's real rotation.</p>
 */
public final class Cameras {

    private static final double DEFAULT_SPEED = 12.0;
    private static final double MAX_STEP_SECONDS = 0.1;
    private static final float MOUSE_SCALE = 0.15f;

    private static boolean freecam;
    private static boolean freelook;
    private static float yaw;
    private static float pitch;
    private static double x;
    private static double y;
    private static double z;
    private static double speed = DEFAULT_SPEED;
    private static long lastFrame;
    private static Object owner;
    private static Object level;
    private static boolean moving;
    /** smartCull value from before freecam turned hidden-section culling off. */
    private static Boolean smartCullBefore;

    private Cameras() {
    }

    public static boolean active() {
        return freecam || freelook;
    }

    public static boolean freecam() {
        return freecam;
    }

    public static void setSpeed(double value) {
        if (Double.isFinite(value)) {
            speed = Math.max(1.0, Math.min(64.0, value));
        }
    }

    public static void enableFreecam() {
        Object player = Reflect.player();
        if (player == null) {
            return;
        }
        if (!active()) {
            yaw = Reflect.yaw();
            pitch = Reflect.pitch();
        }
        owner = player;
        level = Reflect.world();
        x = coordinate(player, "getX");
        y = eye(player);
        z = coordinate(player, "getZ");
        lastFrame = 0L;
        moving = false;
        freecam = true;
        AgentLog.info("[Bald Agent] Freecam on at " + round(x) + ", " + round(y)
                + ", " + round(z) + " yaw=" + round(yaw) + " pitch=" + round(pitch));
    }

    public static void enableFreelook() {
        Object player = Reflect.player();
        if (player == null) {
            return;
        }
        if (!active()) {
            yaw = Reflect.yaw();
            pitch = Reflect.pitch();
        }
        owner = player;
        level = Reflect.world();
        freelook = true;
    }

    public static void disableFreecam() {
        if (freecam) {
            freecam = false;
            lastFrame = 0L;
            AgentLog.info("[Bald Agent] Freecam off");
        }
        restoreCulling();
    }

    /**
     * Turns the game's hidden-section culling off while freecam is on.
     *
     * <p>Both the vanilla renderer and VulkanMod read {@code Minecraft.smartCull}.
     * With it off, VulkanMod skips its advanced chunk-culling path, so the
     * "Aggressive" advanced culling setting no longer prunes cave sections
     * behind corners. Every loaded section inside the view frustum then draws.</p>
     */
    public static void holdCulling(boolean hidden) {
        Object minecraft = Reflect.instance();
        if (minecraft == null) {
            return;
        }
        if (!hidden) {
            restoreCulling();
            return;
        }
        Object current = Reflect.getField(minecraft, "smartCull");
        if (smartCullBefore == null) {
            smartCullBefore = current instanceof Boolean value ? value : Boolean.TRUE;
        }
        if (!Boolean.FALSE.equals(current) && Reflect.setField(minecraft, "smartCull", false)) {
            AgentLog.info("[Bald Agent] Freecam section culling off");
            refreshRenderer();
        }
    }

    /** Puts the game's own hidden-section culling state back. */
    public static void restoreCulling() {
        if (smartCullBefore == null) {
            return;
        }
        boolean value = smartCullBefore;
        smartCullBefore = null;
        Object minecraft = Reflect.instance();
        if (minecraft != null && Reflect.setField(minecraft, "smartCull", value)) {
            AgentLog.info("[Bald Agent] Freecam section culling restored to " + value);
            refreshRenderer();
        }
    }

    /**
     * Asks the active renderer to rebuild its visible-section list now. Without
     * this the new culling state only takes effect after the camera moves.
     */
    private static void refreshRenderer() {
        // VulkanMod keeps its own section graph; mark it for a rebuild too.
        Class<?> vulkan = Types.find("net/vulkanmod/render/chunk/WorldRenderer");
        if (vulkan != null) {
            Object renderer = Reflect.call(vulkan, "getInstance");
            Reflect.invoke(renderer, "scheduleGraphUpdate");
        }
        Object minecraft = Reflect.instance();
        Object vanilla = minecraft == null ? null : Reflect.getField(minecraft, "levelRenderer");
        if (!Reflect.invoke(vanilla, "needsUpdate")) {
            Reflect.invoke(vanilla, "allChanged");
        }
    }

    public static void disableFreelook() {
        freelook = false;
    }

    /** Enables freecam again if it was switched on while no player existed. */
    public static void ensureFreecam() {
        if (!freecam) {
            enableFreecam();
        }
    }

    public static void ensureFreelook() {
        if (!freelook) {
            enableFreelook();
        }
    }

    /**
     * Follows a new player or world. Without this a freecam left on through a
     * respawn or a server join would start at the old world's coordinates.
     */
    public static void anchorToPlayer() {
        Object player = Reflect.player();
        Object currentLevel = Reflect.world();
        if (!freecam || player == null) {
            owner = player;
            level = currentLevel;
            return;
        }
        if (player != owner || currentLevel != level) {
            owner = player;
            level = currentLevel;
            x = coordinate(player, "getX");
            y = eye(player);
            z = coordinate(player, "getZ");
            lastFrame = 0L;
        }
    }

    /** Called from Entity#changeLookDirection before the player rotates. */
    public static boolean look(double dx, double dy) {
        if (!active()) {
            return false;
        }
        yaw += (float) dx * MOUSE_SCALE;
        pitch = Math.max(-90.0f, Math.min(90.0f, pitch + (float) dy * MOUSE_SCALE));
        return true;
    }

    /** Called at the end of Camera#update, before the view matrices are built. */
    public static void apply(Object camera) {
        if (camera == null || !active()) {
            return;
        }
        if (freecam) {
            move();
            Reflect.invoke(camera, "setPos", x, y, z);
        }
        Reflect.invoke(camera, "setRotation", yaw, pitch);
    }

    private static void move() {
        long now = System.nanoTime();
        if (lastFrame == 0L) {
            lastFrame = now;
            return;
        }
        double delta = Math.min(MAX_STEP_SECONDS, (now - lastFrame) / 1_000_000_000.0);
        lastFrame = now;
        if (delta <= 0.0 || screenOpen()) {
            return;
        }
        int forward = down(87) - down(83);
        int strafe = down(68) - down(65);
        int up = down(32) - down(340);
        if (forward == 0 && strafe == 0 && up == 0) {
            if (moving) {
                moving = false;
                AgentLog.info("[Bald Agent] Freecam stopped at " + round(x) + ", "
                        + round(y) + ", " + round(z));
            }
            return;
        }
        moving = true;
        double distance = speed * delta * (down(341) != 0 ? 2.5 : 1.0);
        double yawRad = Math.toRadians(yaw);
        double pitchRad = Math.toRadians(pitch);
        double lookX = -Math.sin(yawRad) * Math.cos(pitchRad);
        double lookY = -Math.sin(pitchRad);
        double lookZ = Math.cos(yawRad) * Math.cos(pitchRad);
        x += (lookX * forward - Math.cos(yawRad) * strafe) * distance;
        y += (lookY * forward + up) * distance;
        z += (lookZ * forward - Math.sin(yawRad) * strafe) * distance;
    }

    /**
     * Clears the movement, attack and use bindings while freecam is on, at the
     * head of the client tick before vanilla reads them. The physical keys are
     * read by {@link #move()} instead, so the body does not walk and no attack
     * or use packet can be made from the detached view.
     */
    public static void holdStill() {
        if (!freecam) {
            return;
        }
        Object options = options();
        if (options == null) {
            return;
        }
        freeze(options, "forwardKey", "keyUp");
        freeze(options, "backKey", "keyDown");
        freeze(options, "leftKey", "keyLeft");
        freeze(options, "rightKey", "keyRight");
        freeze(options, "jumpKey", "keyJump");
        freeze(options, "attackKey", "keyAttack");
        freeze(options, "useKey", "keyUse");
    }

    /** Puts the movement bindings back to the physical key state after freecam. */
    public static void restoreKeys() {
        Object options = options();
        if (options == null) {
            return;
        }
        restore(options, "forwardKey", "keyUp");
        restore(options, "backKey", "keyDown");
        restore(options, "leftKey", "keyLeft");
        restore(options, "rightKey", "keyRight");
        restore(options, "jumpKey", "keyJump");
        setPressed(binding(options, "attackKey", "keyAttack"), false);
        setPressed(binding(options, "useKey", "keyUse"), false);
    }

    private static Object options() {
        Object minecraft = Reflect.instance();
        return minecraft == null ? null : Reflect.getField(minecraft, "options");
    }

    private static void freeze(Object options, String yarnName, String officialName) {
        setPressed(binding(options, yarnName, officialName), false);
    }

    private static void restore(Object options, String yarnName, String officialName) {
        if (screenOpen()) {
            setPressed(binding(options, yarnName, officialName), false);
            return;
        }
        Object key = binding(options, yarnName, officialName);
        if (key != null) {
            setPressed(key, isPhysical(key));
        }
    }

    private static Object binding(Object options, String yarnName, String officialName) {
        return Reflect.getFieldAny(options, yarnName, officialName);
    }

    private static boolean isPhysical(Object binding) {
        Object bound = Reflect.getField(binding, "boundKey");
        if (bound == null) {
            bound = Reflect.getField(binding, "key");
        }
        Object code = Reflect.call(bound, "getCode");
        if (!(code instanceof Number)) {
            code = Reflect.call(bound, "getValue");
        }
        return code instanceof Number number && Bl.isPhysicalKeyDown(number.intValue());
    }

    private static void setPressed(Object binding, boolean pressed) {
        if (binding == null) {
            return;
        }
        if (!Reflect.invoke(binding, "setPressed", pressed)
                && !Reflect.setField(binding, "isDown", pressed)
                && !Reflect.setField(binding, "pressed", pressed)) {
            throw new IllegalStateException("Could not update a movement key");
        }
    }

    private static boolean screenOpen() {
        Object minecraft = Reflect.instance();
        return minecraft != null && Reflect.fieldOfType(minecraft,
                "net/minecraft/client/gui/screens/Screen") != null;
    }

    private static int down(int key) {
        return Bl.isPhysicalKeyDown(key) ? 1 : 0;
    }

    private static double coordinate(Object player, String method) {
        Object value = Reflect.call(player, method);
        return value instanceof Number number ? number.doubleValue() : 0.0;
    }

    private static double eye(Object player) {
        Object value = Reflect.call(player, "getEyeY");
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        return coordinate(player, "getY") + 1.62;
    }

    private static String round(double value) {
        return String.format(java.util.Locale.ROOT, "%.2f", value);
    }
}
