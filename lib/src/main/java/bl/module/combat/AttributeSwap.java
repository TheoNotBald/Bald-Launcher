package bl.module.combat;

import java.util.List;

import bl.mc.Interactions;
import bl.mc.Reflect;
import bl.mc.Worlds;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;

/**
 * Swaps the held hotbar slot for the attack and puts it back afterwards.
 *
 * <p>1.21.11 resolves several item attributes from the slot the server has
 * selected when it processes the attack, so sending a held-slot packet right
 * before the attack makes the swapped item's attributes apply to that hit. The
 * swap itself is a normal hotbar switch, not custom payload trickery.</p>
 */
public final class AttributeSwap extends Module {

    public static AttributeSwap INSTANCE;

    private final Setting mode = setting(Setting.enumeration("Mode", "Simple",
            List.of("Simple", "Smart")));
    private final Setting swapSlot = setting(Setting.integer("Swap slot", 2, 1, 9));
    private final Setting swapOnMiss = setting(Setting.bool("Swap on miss", false));
    private final Setting shieldBreaker = setting(Setting.bool("Shield breaker", true,
            () -> "Smart".equals(mode.getEnum())));
    private final Setting swapBack = setting(Setting.bool("Swap back", true));
    private final Setting swapBackDelay = setting(Setting.integer("Swap back delay", 2, 0, 20,
            () -> swapBack.getBool()));
    private final Setting onlyWithWeapon = setting(Setting.bool("Only with a weapon", true));

    private int originalSlot = -1;
    private int ticksToRestore = -1;

    public AttributeSwap() {
        super("AttributeSwap", Category.COMBAT);
        INSTANCE = this;
    }

    /**
     * Called before the player's attack packet goes out. Returning true means
     * the hotbar was changed and the attack should continue with the new item.
     */
    public boolean beforeAttack(Object player, Object target) {
        if (!enabled || player == null || originalSlot >= 0) {
            return false;
        }
        if (target == null && !swapOnMiss.getBool()) {
            return false;
        }
        int current = Interactions.selectedSlot(player);
        if (onlyWithWeapon.getBool() && !isWeapon(Interactions.itemId(
                Interactions.hotbarStack(player, current)))) {
            return false;
        }
        int desired = desiredSlot(player, target, current);
        if (desired < 0 || desired == current) {
            return false;
        }
        if (!Interactions.selectSlot(player, desired)) {
            return false;
        }
        originalSlot = current;
        // Keeping the swap (swapBack off) is intentional: the selected item
        // stays in hand until the module is disabled or the player switches.
        ticksToRestore = swapBack.getBool() ? swapBackDelay.getInt() : -1;
        return true;
    }

    @Override
    protected void onTick() {
        if (originalSlot < 0) {
            return;
        }
        if (!swapBack.getBool()) {
            // The swap is meant to stay; do not pull the item out later.
            originalSlot = -1;
            ticksToRestore = -1;
            return;
        }
        if (ticksToRestore < 0) {
            return;
        }
        if (ticksToRestore-- <= 0) {
            restore(Reflect.player());
        }
    }

    @Override
    protected void onDisable() {
        restore(Reflect.player());
    }

    private int desiredSlot(Object player, Object target, int current) {
        if ("Simple".equals(mode.getEnum())) {
            return swapSlot.getInt() - 1;
        }
        if (target != null && shieldBreaker.getBool() && Interactions.isBlocking(target)) {
            int axe = Interactions.findHotbarSuffix(player, "_axe");
            if (axe >= 0) {
                return axe;
            }
        }
        if (target != null && Worlds.fallDistance(player) > 1.5) {
            int mace = Interactions.findHotbar(player, "minecraft:mace");
            if (mace >= 0) {
                return mace;
            }
        }
        int fallback = swapSlot.getInt() - 1;
        return fallback == current ? -1 : fallback;
    }

    private void restore(Object player) {
        int slot = originalSlot;
        originalSlot = -1;
        ticksToRestore = -1;
        if (slot >= 0 && player != null) {
            Interactions.selectSlot(player, slot);
        }
    }

    private static boolean isWeapon(String id) {
        if (id == null) {
            return false;
        }
        return id.endsWith("_sword") || id.endsWith("_axe") || id.endsWith("_spear")
                || id.endsWith("mace") || id.endsWith("trident");
    }
}
