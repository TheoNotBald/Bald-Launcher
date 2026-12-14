package bl.module.render;

import bl.mc.Cameras;
import bl.mc.Reflect;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;

/**
 * Detaches the camera and flies it with the movement keys.
 *
 * <p>The player entity is not touched: its position and rotation stay the same,
 * the movement keys are cleared before each tick, and attacks and use are
 * blocked. The server only sees a normal standing player, so no outgoing packet
 * points at the free camera.</p>
 */
public final class Freecam extends Module {

    private final Setting speed = setting(Setting.decimal("Speed", 12.0, 1.0, 64.0));
    private final Setting hiddenCaves = setting(Setting.bool("See hidden caves", true));

    public Freecam() {
        super("Freecam", Category.RENDER);
    }

    @Override
    protected void onEnable() {
        Cameras.enableFreecam();
        Cameras.setSpeed(speed.getDouble());
    }

    @Override
    protected void onTick() {
        if (!enabled) {
            return;
        }
        Object player = Reflect.player();
        if (player == null) {
            return;
        }
        Cameras.ensureFreecam();
        Cameras.anchorToPlayer();
        Cameras.setSpeed(speed.getDouble());
        // The setting can change while the game runs, so keep it applied.
        Cameras.holdCulling(hiddenCaves.getBool());
        Cameras.holdStill();
    }

    @Override
    protected void onDisable() {
        // disableFreecam also puts the section culling state back.
        Cameras.disableFreecam();
        Cameras.restoreKeys();
    }
}
