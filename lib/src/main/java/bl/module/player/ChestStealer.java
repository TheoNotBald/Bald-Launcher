package bl.module.player;

import java.util.List;

import bl.mc.Interactions;
import bl.mc.Reflect;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;

/** Quick-moves items out of an open chest, barrel or shulker box. */
public final class ChestStealer extends Module {

    private final Setting delay = setting(Setting.integer("Click delay", 2, 1, 10));
    private final Setting mode = setting(Setting.enumeration("Mode", "All",
            List.of("All", "Whitelist", "Blacklist")));
    private final Setting items = setting(Setting.items("Items"));
    private final Setting closeWhenEmpty = setting(Setting.bool("Close when empty", false));

    private int ticks;

    public ChestStealer() {
        super("ChestStealer", Category.PLAYER);
    }

    @Override
    protected void onEnable() {
        ticks = 0;
    }

    @Override
    protected void onDisable() {
        ticks = 0;
    }

    @Override
    protected void onTick() {
        if (++ticks < delay.getInt()) {
            return;
        }
        ticks = 0;
        Object minecraft = Reflect.instance();
        Object player = Reflect.player();
        if (minecraft == null || player == null) {
            return;
        }
        Object menu = Reflect.getField(player, "containerMenu");
        Object rows = menu == null ? null : Reflect.getField(menu, "containerRows");
        if (!(rows instanceof Number rowCount) || rowCount.intValue() <= 0) {
            return;
        }
        Object slots = Reflect.getField(menu, "slots");
        if (!(slots instanceof Iterable<?> slotList)) {
            return;
        }
        int chestSlots = rowCount.intValue() * 9;
        boolean anyItem = false;
        for (Object slot : slotList) {
            Object slotIndex = Reflect.getField(slot, "index");
            if (!(slotIndex instanceof Number index)
                    || index.intValue() < 0 || index.intValue() >= chestSlots) {
                continue;
            }
            Object stack = Reflect.call(slot, "getItem");
            if (stack == null || Boolean.TRUE.equals(Reflect.call(stack, "isEmpty"))) {
                continue;
            }
            anyItem = true;
            String id = Interactions.itemId(stack);
            if (!accepts(id)) {
                continue;
            }
            if (!InventoryActions.click(player, index.intValue(), 0, "QUICK_MOVE")) {
                throw new IllegalStateException("Could not transfer chest item " + id);
            }
            return;
        }
        if (!anyItem && closeWhenEmpty.getBool()) {
            Reflect.invoke(minecraft, "setScreen", (Object) null);
        }
    }

    private boolean accepts(String id) {
        if (id == null) {
            return false;
        }
        String selected = mode.getEnum();
        if (selected.equals("All")) {
            return true;
        }
        boolean listed = items.selectionContains(id);
        return selected.equals("Whitelist") == listed;
    }
}
