package bl.module.combat;

import java.util.Locale;

import bl.mc.Interactions;
import bl.mc.Reflect;
import bl.mc.Types;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;

/**
 * Gives the offhand shield the click instead of a selected main-hand item.
 *
 * <p>Vanilla's use handling tries the main hand first and only falls through to
 * the offhand when that hand declines, so a trident (or a bow, crossbow or wind
 * charge) in the main hand always started its own use and the shield never came
 * up. The use-item hook asks {@link #takesPriority(Object, Object)} before the
 * main-hand use leaves the client, and the click is sent for the offhand
 * instead.</p>
 *
 * <p>The priority list is a multi-select of item ids. Only the trident is
 * selected by default; add wind charges, bows, crossbows or anything else that
 * should never take the click away from a raised shield.</p>
 */
public final class ShieldImportance extends Module {

    public static ShieldImportance INSTANCE;

    private static final String MAIN_HAND = "MAIN_HAND";

    private final Setting priority = setting(Setting.items("Priority items",
            "minecraft:trident"));
    private final Setting shieldOnly = setting(Setting.bool("Require offhand shield", true));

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
     * the offhand holds a shield and the main hand holds an item whose use must
     * not interrupt the shield.
     */
    public boolean takesPriority(Object player, Object hand) {
        if (!enabled || player == null || !MAIN_HAND.equals(String.valueOf(hand))
                || !priority.hasSelection()) {
            return false;
        }
        Object offhand = Reflect.call(player, "getItemBySlot",
                enumValue("net/minecraft/world/entity/EquipmentSlot", "OFFHAND"));
        if (shieldOnly.getBool() && !"minecraft:shield".equals(Interactions.itemId(offhand))) {
            return false;
        }
        Object mainhand = Reflect.call(player, "getItemBySlot",
                enumValue("net/minecraft/world/entity/EquipmentSlot", "MAINHAND"));
        String id = Interactions.itemId(mainhand);
        if (id != null && priority.selectionContains(id)) {
            return true;
        }
        // Registry lookup can be unavailable early in a session; the item class
        // name still identifies the same selected ids.
        Object item = Reflect.call(mainhand, "getItem");
        String simple = item == null ? ""
                : item.getClass().getSimpleName().toLowerCase(Locale.ROOT);
        for (String selected : priority.getSelection()) {
            int colon = selected.indexOf(':');
            String shortId = (colon >= 0 ? selected.substring(colon + 1) : selected)
                    .replace("_", "");
            if (!shortId.isEmpty() && simple.contains(shortId)) {
                return true;
            }
        }
        return false;
    }

    private Object enumValue(String className, String name) {
        Class<?> type = Types.find(className);
        Object value = type == null ? null : Reflect.call(type, "valueOf", name);
        if (value == null) {
            throw new IllegalStateException("Could not resolve " + className + "." + name);
        }
        return value;
    }
}
