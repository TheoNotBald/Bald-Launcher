package bl.module.combat;

import java.util.Locale;

import bl.mc.Reflect;
import bl.mc.Types;
import bl.module.Category;
import bl.module.Module;

/**
 * Gives the offhand shield the click instead of a trident in the main hand.
 *
 * <p>Vanilla's use handling tries the main hand first and only falls through to
 * the offhand when that hand declines, so a trident in the main hand always
 * started a throw and the shield never came up. The use-item hook asks
 * {@link #takesPriority(Object, Object)} before the main-hand use leaves the
 * client, and the click is sent for the offhand instead.</p>
 */
public final class ShieldImportance extends Module {

    public static ShieldImportance INSTANCE;

    private static final String MAIN_HAND = "MAIN_HAND";

    public ShieldImportance() {
        super("ShieldImportance", Category.COMBAT);
        INSTANCE = this;
    }

    /** The click is redirected in the use-item hook, so nothing runs per tick. */
    @Override
    protected void onTick() {
    }

    /**
     * True when this click belongs to the offhand: it came from the main hand,
     * the offhand holds a shield and the main hand holds only the trident that
     * must not be thrown.
     */
    public boolean takesPriority(Object player, Object hand) {
        if (!enabled || player == null || !MAIN_HAND.equals(String.valueOf(hand))) {
            return false;
        }
        Class<?> slots = Types.find("net/minecraft/world/entity/EquipmentSlot");
        Class<?> items = Types.find("net/minecraft/world/item/Items");
        if (slots == null || items == null) {
            return false;
        }
        Object offhandSlot = Reflect.call(slots, "valueOf", "OFFHAND");
        Object mainhandSlot = Reflect.call(slots, "valueOf", "MAINHAND");
        if (offhandSlot == null || mainhandSlot == null) {
            return false;
        }
        if (!matches(Reflect.call(player, "getItemBySlot", offhandSlot),
                Reflect.call(items, "SHIELD"), "shield")) {
            return false;
        }
        return matches(Reflect.call(player, "getItemBySlot", mainhandSlot),
                Reflect.call(items, "TRIDENT"), "trident");
    }

    /**
     * Compares both ways: the {@code Items} constant names the vanilla item even
     * when the registry id carries a namespace or a datapack rename.
     */
    private static boolean matches(Object stack, Object vanillaItem, String id) {
        if (stack == null || Boolean.TRUE.equals(Reflect.call(stack, "isEmpty"))) {
            return false;
        }
        Object item = Reflect.call(stack, "getItem");
        if (item == null) {
            return false;
        }
        if (vanillaItem != null && vanillaItem == item) {
            return true;
        }
        String text = String.valueOf(item).toLowerCase(Locale.ROOT);
        int namespace = text.indexOf(':');
        return id.equals(namespace < 0 ? text : text.substring(namespace + 1));
    }
}
