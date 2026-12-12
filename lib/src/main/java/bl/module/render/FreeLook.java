package bl.module.render;

import bl.mc.Cameras;
import bl.mc.Reflect;
import bl.module.Category;
import bl.module.Module;

/**
 * Turns the camera without turning the player.
 *
 * <p>The mouse delta is taken before the player can use it, so the body yaw and
 * pitch that go to the server never change. Movement and attacks keep using the
 * real rotation, which keeps the movement direction and aim consistent for
 * server-side checks.</p>
 */
public final class FreeLook extends Module {

    public FreeLook() {
        super("FreeLook", Category.RENDER);
    }

    @Override
    protected void onEnable() {
        Cameras.enableFreelook();
    }

    @Override
    protected void onTick() {
        if (enabled && Reflect.player() != null) {
            Cameras.ensureFreelook();
            Cameras.anchorToPlayer();
        }
    }

    @Override
    protected void onDisable() {
        Cameras.disableFreelook();
    }
}
