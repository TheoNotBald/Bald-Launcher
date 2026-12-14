package bl.mc;

/**
 * Shared state for the block-breaking modules: the attack key, the block under
 * the crosshair and the client break timer on the player controller.
 *
 * <p>The player controller keeps the break progress in {@code destroyProgress}
 * and the pause after one block breaks in {@code destroyDelay}. Vanilla breaks
 * a block when the progress reaches 1.0 and then waits five ticks before the
 * next block. Writing those two fields is enough to change both.
 *
 * <p>A failed write throws, so a mapping drift disables the module with a log
 * entry instead of turning it into a silent no-op.
 */
public final class Mining {

    /** The 1.21 client pauses this many ticks after one block breaks. */
    private static final int VANILLA_BREAK_DELAY = 5;

    private Mining() {
    }

    /** The player controller of the running game, or null before a world loads. */
    public static Object gameMode() {
        Object minecraft = Reflect.instance();
        return minecraft == null ? null : Reflect.getField(minecraft, "gameMode");
    }

    /** True while the attack key is held and the crosshair is over a block. */
    public static boolean breaking() {
        Object minecraft = Reflect.instance();
        if (minecraft == null) {
            return false;
        }
        Object options = Reflect.getField(minecraft, "options");
        if (!keyDown(Reflect.getField(options, "keyAttack"))) {
            return false;
        }
        Object hit = Reflect.getField(minecraft, "hitResult");
        Object type = Reflect.call(hit, "getType");
        return type != null && "BLOCK".equals(type.toString());
    }

    /**
     * Reads a key binding. 1.21.11 renamed {@code isPressed} to {@code isDown},
     * and the mapping table carries both, so the second call is a fallback for
     * a runtime where the first name does not resolve.
     */
    public static boolean keyDown(Object binding) {
        Object down = Reflect.call(binding, "isPressed");
        if (!(down instanceof Boolean)) {
            down = Reflect.call(binding, "isDown");
        }
        return Boolean.TRUE.equals(down);
    }

    /** Current break progress of the targeted block, 0 when nothing is breaking. */
    public static float progress(Object gameMode) {
        Object value = Reflect.getField(gameMode, "destroyProgress");
        return value instanceof Number number ? number.floatValue() : 0.0f;
    }

    /** Removes the pause the controller applies after one block breaks. */
    public static void clearDelay(Object gameMode) {
        setDelay(gameMode, 0);
    }

    /** Puts the vanilla pause back when a module is switched off. */
    public static void restoreDelay() {
        Object gameMode = gameMode();
        if (gameMode != null) {
            setDelay(gameMode, VANILLA_BREAK_DELAY);
        }
    }

    /** Raises the break progress of the targeted block. */
    public static void setProgress(Object gameMode, float value) {
        if (!Reflect.setField(gameMode, "destroyProgress", value)) {
            throw new IllegalStateException("Could not set the client break progress");
        }
    }

    private static void setDelay(Object gameMode, int ticks) {
        if (!Reflect.setField(gameMode, "destroyDelay", ticks)) {
            throw new IllegalStateException("Could not set the client break delay");
        }
    }
}
