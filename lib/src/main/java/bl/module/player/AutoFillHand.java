package bl.module.player;

import bl.mc.Interactions;
import bl.mc.Reflect;
import bl.mc.Types;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;

/** Refills the selected hotbar slot from the main inventory. */
public final class AutoFillHand extends Module {

    private final Setting minimum = setting(Setting.integer("Minimum count", 8, 1, 64));
    private final Setting delay = setting(Setting.integer("Delay", 2, 1, 20));
    private final Setting onlyBlocks = setting(Setting.bool("Only blocks", false));

    private int ticks;

    public AutoFillHand() {
        super("AutoFillHand", Category.PLAYER);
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
        if (minecraft == null || player == null
                || Reflect.getField(minecraft, "currentScreen") != null) {
            return;
        }
        Object inventory = Reflect.call(player, "getInventory");
        if (inventory == null) {
            return;
        }
        int selected = Interactions.selectedSlot(player);
        Object held = Interactions.hotbarStack(player, selected);
        if (held == null || Boolean.TRUE.equals(Reflect.call(held, "isEmpty"))) {
            return;
        }
        Object countValue = Reflect.call(held, "getCount");
        if (!(countValue instanceof Number count) || count.intValue() > minimum.getInt()) {
            return;
        }
        Object item = Reflect.call(held, "getItem");
        if (onlyBlocks.getBool()
                && !Types.isInstanceOf(item, "net/minecraft/item/BlockItem")) {
            return;
        }
        String id = Interactions.itemId(held);
        if (id == null) {
            return;
        }
        int source = matchingSlot(inventory, id, count.intValue());
        if (source < 0) {
            return;
        }
        if (!InventoryActions.click(player,
                InventoryActions.menuSlotForInventoryIndex(source), selected, "SWAP")) {
            throw new IllegalStateException("Could not refill the held stack from slot " + source);
        }
    }

    private static int matchingSlot(Object inventory, String id, int heldCount) {
        int best = -1;
        int bestCount = heldCount;
        for (int index = 9; index < 36; index++) {
            Object stack = Reflect.call(inventory, "getStack", index);
            if (stack == null || Boolean.TRUE.equals(Reflect.call(stack, "isEmpty"))
                    || !id.equals(Interactions.itemId(stack))) {
                continue;
            }
            Object count = Reflect.call(stack, "getCount");
            if (count instanceof Number number && number.intValue() > bestCount) {
                bestCount = number.intValue();
                best = index;
            }
        }
        return best;
    }
}
