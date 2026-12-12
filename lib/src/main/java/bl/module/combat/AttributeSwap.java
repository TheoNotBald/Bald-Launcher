package bl.module.combat;

import java.util.List;

import bl.Bl;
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
 *
 * <p>The key action is the manual version: press the configured key (or the
 * hotbar key of Slot A) to move to Slot B without attacking. The same key can
 * run a spear dash instead: select the spear, use it, then optionally swap
 * back.</p>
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

    private final Setting slotA = setting(Setting.integer("Slot A", 1, 1, 9));
    private final Setting slotB = setting(Setting.integer("Slot B", 9, 1, 9));
    private final Setting swapKey = setting(Setting.key("Swap key", 0));
    private final Setting keyAction = setting(Setting.enumeration("Key action", "Swap slots",
            List.of("Swap slots", "Spear dash")));
    private final Setting slotKeyTrigger = setting(Setting.bool("Use Slot A key", false));
    private final Setting restoreKeySwap = setting(Setting.bool("Restore key swap", false,
            () -> "Swap slots".equals(keyAction.getEnum())));
    private final Setting restoreDash = setting(Setting.bool("Restore after dash", true,
            () -> "Spear dash".equals(keyAction.getEnum())));

    private int originalSlot = -1;
    private int ticksToRestore = -1;
    private boolean slotAKeyDown;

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
    public boolean onKeyPressed(int key) {
        if (!enabled || key == 0 || key != swapKey.getInt()) {
            return false;
        }
        return runKeyAction();
    }

    @Override
    protected void onTick() {
        pollSlotKey();
        if (originalSlot < 0) {
            return;
        }
        if (ticksToRestore < 0) {
            if (!swapBack.getBool()) {
                // The attack swap is meant to stay.
                originalSlot = -1;
            }
            return;
        }
        if (ticksToRestore-- <= 0) {
            restore(Reflect.player());
        }
    }

    @Override
    protected void onDisable() {
        restore(Reflect.player());
        slotAKeyDown = false;
    }

    /**
     * Runs after the vanilla tick so the hotbar key has already selected Slot
     * A; the swap to Slot B then wins for the rest of the tick.
     */
    @Override
    protected boolean runsAfterVanillaTick() {
        return true;
    }

    /**
     * Pressing the hotbar key of Slot A moves the selection to Slot B. The
     * vanilla key press selects Slot A first, so the swap always ends on B.
     */
    private void pollSlotKey() {
        if (!enabled || !slotKeyTrigger.getBool() || Interactions.screenOpen()) {
            slotAKeyDown = false;
            return;
        }
        int glfwKey = 49 + slotA.getInt() - 1;
        boolean down = Bl.isPhysicalKeyDown(glfwKey);
        if (down && !slotAKeyDown) {
            Object player = Reflect.player();
            if (player != null) {
                int current = Interactions.selectedSlot(player);
                // Always finish on Slot B. Vanilla selects Slot A later in the
                // same tick, so the old selection must not toggle the result.
                moveTo(player, keyTarget(current, slotA.getInt(), slotB.getInt(), false),
                        restoreKeySwap.getBool());
            }
        }
        slotAKeyDown = down;
    }

    private boolean runKeyAction() {
        Object player = Reflect.player();
        if (player == null) {
            return false;
        }
        if (!"Swap slots".equals(keyAction.getEnum())) {
            return dash(player);
        }
        int current = Interactions.selectedSlot(player);
        int target = keyTarget(current, slotA.getInt(), slotB.getInt(), true);
        return moveTo(player, target, restoreKeySwap.getBool());
    }

    private boolean moveTo(Object player, int slot, boolean restoreAfter) {
        if (slot < 0 || slot == Interactions.selectedSlot(player)) {
            return false;
        }
        if (originalSlot >= 0) {
            restore(player);
        }
        int current = Interactions.selectedSlot(player);
        if (!Interactions.selectSlot(player, slot)) {
            return false;
        }
        if (restoreAfter) {
            originalSlot = current;
            ticksToRestore = swapBackDelay.getInt();
        }
        return true;
    }

    private boolean dash(Object player) {
        Object gameMode = Interactions.gameMode();
        int spear = Interactions.findHotbarSuffix(player, "_spear");
        if (gameMode == null || spear < 0) {
            return false;
        }
        if (originalSlot >= 0) {
            restore(player);
        }
        int current = Interactions.selectedSlot(player);
        if (!Interactions.selectSlot(player, spear)) {
            return false;
        }
        if (!Interactions.useItem(player, gameMode)) {
            return false;
        }
        Worlds.swingMainHand(player);
        if (restoreDash.getBool()) {
            originalSlot = current;
            ticksToRestore = swapBackDelay.getInt();
        }
        return true;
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

    /** Hotbar settings are one-based; the selected slot is zero-based. */
    static int keyTarget(int current, int slotA, int slotB, boolean toggles) {
        int from = slotA - 1;
        int to = slotB - 1;
        if (!toggles || current != to) {
            return to;
        }
        return from;
    }

    private static boolean isWeapon(String id) {
        if (id == null) {
            return false;
        }
        return id.endsWith("_sword") || id.endsWith("_axe") || id.endsWith("_spear")
                || id.endsWith("mace") || id.endsWith("trident");
    }
}
