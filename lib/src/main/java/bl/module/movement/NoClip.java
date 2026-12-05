package bl.module.movement;

import bl.mc.Reflect;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;

/**
 * Disables client-side block collision for the local player. There is no packet
 * that makes a server accept walking through a wall; servers with a movement
 * check will setback, so this is intentionally a client-side movement toggle
 * rather than a claimed bypass.
 *
 * <p>To keep the phase usable on a server, the saved position corrections that
 * would snap the player back can be dropped while this is enabled.</p>
 */
public final class NoClip extends Module {

    public static NoClip INSTANCE;

    private final Setting restoreOnDisable = setting(Setting.bool("Restore collision", true));
    private final Setting ignoreSetbacks = setting(Setting.bool("Ignore setbacks", true));
    private Object trackedPlayer;
    private boolean original;

    public NoClip() {
        super("NoClip", Category.MOVEMENT, true);
        INSTANCE = this;
    }

    /** True while the server's position corrections should be dropped. */
    public boolean ignoresSetbacks() {
        return ignoreSetbacks.getBool();
    }

    @Override
    protected void onTick() {
        Object player = Reflect.player();
        if (player == null) {
            return;
        }
        if (trackedPlayer != player) {
            trackedPlayer = player;
            Object value = Reflect.getField(player, "noClip");
            original = value instanceof Boolean bool && bool;
        }
        if (!Boolean.TRUE.equals(Reflect.getField(player, "noClip"))) {
            Reflect.setField(player, "noClip", true);
        }
        // Keep fall distance at zero while phasing; otherwise leaving a wall at
        // height can turn into fall damage the moment collision returns.
        Reflect.setField(player, "fallDistance", 0.0f);
    }

    @Override
    protected void onDisable() {
        if (trackedPlayer != null && restoreOnDisable.getBool()) {
            Reflect.setField(trackedPlayer, "noClip", original);
        }
        trackedPlayer = null;
    }
}
