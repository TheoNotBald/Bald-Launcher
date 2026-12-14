package bl.module.world;

import bl.mc.Mining;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;

/**
 * Mines blocks faster by pushing the break progress of the targeted block.
 *
 * <p>The progress is only raised once vanilla has moved it above zero, so the
 * module cannot break a block the client is not already breaking (bedrock,
 * barriers, protected blocks) and never slows a block down. {@code Break
 * progress} is the share of the break the module keeps: 1.0 breaks the block on
 * the next tick, 0.5 halves the mining time.
 */
public final class SpeedMine extends Module {

    private final Setting breakProgress = setting(Setting.decimal("Break progress", 1.0, 0.5, 1.0));

    public SpeedMine() {
        super("SpeedMine", Category.PLAYER, true);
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
        float current = Mining.progress(gameMode);
        float target = (float) breakProgress.getDouble();
        if (current <= 0.0f || current >= target) {
            return;
        }
        Mining.setProgress(gameMode, target);
    }

    @Override
    protected void onDisable() {
        Mining.restoreDelay();
    }
}
