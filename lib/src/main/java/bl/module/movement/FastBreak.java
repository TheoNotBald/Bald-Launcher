package bl.module.movement;

import bl.mc.Mining;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;

/**
 * Breaks blocks faster.
 *
 * <p>Vanilla pauses five ticks after each block and always plays out the last
 * part of the break animation. This module removes the pause and finishes the
 * block as soon as the progress passes {@code Break damage}, the same way other
 * clients do it: a block that never gains progress (bedrock, barriers) is left
 * alone, so no ghost blocks appear.
 */
public final class FastBreak extends Module {

    private final Setting breakDamage = setting(Setting.decimal("Break damage", 0.8, 0.1, 1.0));

    public FastBreak() {
        super("FastBreak", Category.WORLD, true);
    }

    @Override
    protected void onTick() {
        if (!Mining.breaking()) {
            return;
        }
        Object gameMode = Mining.gameMode();
        if (gameMode == null) {
            return;
        }
        Mining.clearDelay(gameMode);
        if (Mining.progress(gameMode) > (float) breakDamage.getDouble()) {
            Mining.setProgress(gameMode, 1.0f);
        }
    }

    @Override
    protected void onDisable() {
        Mining.restoreDelay();
    }
}
