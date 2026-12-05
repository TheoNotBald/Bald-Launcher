package bl.module.movement;

import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;

/**
 * Scales the number of client ticks the game loop runs per frame.
 *
 * <p>The old implementation wrote {@code DeltaTracker$Timer.msPerTick}, a final
 * field that the JIT can constant-fold, and it looked for a {@code Timer} typed
 * field on {@code Minecraft} even though that field is typed as the
 * {@code DeltaTracker} interface. This version leaves the timer alone and scales
 * the integer returned by {@code advanceTime} through a bytecode hook, so 1 is
 * exactly vanilla and 2 runs two vanilla ticks per vanilla tick.</p>
 */
public final class Timer extends Module {

    public static Timer INSTANCE;

    private final Setting speed = setting(Setting.decimal("Speed", 1.00, 0.0, 20.0));
    private double carry;

    public Timer() {
        super("Timer", Category.WORLD);
        INSTANCE = this;
    }

    @Override
    protected void onTick() {
    }

    /** Called from the DeltaTracker$Timer.advanceTime return hook. */
    public int scaleTicks(int ticks) {
        if (!enabled) {
            carry = 0.0;
            return ticks;
        }
        double multiplier = speed.getDouble();
        if (multiplier <= 0.0 || Math.abs(multiplier - 1.0) < 0.0001) {
            carry = 0.0;
            return ticks;
        }
        // Accumulate the requested tick budget in raw tick units. Keeping the
        // residual after output (instead of multiplying the residual by the
        // speed) also works for speeds below 1, where some raw ticks must be
        // dropped entirely rather than rounded up every time.
        carry += ticks * multiplier;
        int whole = (int) Math.floor(carry);
        carry -= whole;
        if (carry < 0.0) {
            carry = 0.0;
        }
        return Math.max(0, whole);
    }

    @Override
    protected void onDisable() {
        carry = 0.0;
    }
}
