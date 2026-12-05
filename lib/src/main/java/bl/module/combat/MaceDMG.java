package bl.module.combat;

import bl.mc.Reflect;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;
/**
 * Multiplies the fall distance faked by the mace. Vanilla computes both the
 * Density bonus and the smash damage from server-side fall distance, so this is
 * the only client-authoritative input that can raise both at once. Breach is a
 * real enchantment and cannot be added by packets; a longer spoofed fall simply
 * lets the mace's existing Density/breach damage land harder.
 */
public final class MaceDMG extends Module {

    public static MaceDMG INSTANCE;

    private final Setting baseHeight = setting(Setting.integer("Base fall height", 22, 1, 170));
    private final Setting multiplier = setting(Setting.decimal("Damage multiplier", 1.50, 1.0, 10.0));
    private final Setting maxHeight = setting(Setting.integer("Maximum height", 170, 1, 170));

    public MaceDMG() {
        super("MaceDMG", Category.COMBAT, true);
        INSTANCE = this;
    }

    /**
     * Fall height this module contributes to the next attack, or 0 when the
     * module is off or the player is not holding a mace.
     */
    public int spoofHeight(Object player) {
        if (!enabled || player == null || !MaceKill.holdingMace(player)) {
            return 0;
        }
        int height = (int) Math.round(baseHeight.getInt() * multiplier.getDouble());
        return Math.max(1, Math.min(maxHeight.getInt(), height));
    }

    @Override
    protected void onTick() {
    }
}
