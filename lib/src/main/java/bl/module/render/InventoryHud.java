package bl.module.render;

import java.util.ArrayList;
import java.util.List;

import bl.AgentLog;
import bl.Bl;
import bl.event.events.RenderLevelEvent;
import bl.mc.Interactions;
import bl.mc.Reflect;
import bl.mc.Types;
import bl.mc.Worlds;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;
import bl.render.BitmapFont;
import bl.render.EspOverlay;
import bl.render.EspScene;
import bl.render.GuiSnapshot;
import bl.render.IconCatalog;

/**
 * Floating equipment card above every other player's head: the held item, the
 * four armor pieces and the offhand, each with its stack count and, when it can
 * take damage, the remaining durability as a coloured bar plus the value.
 *
 * <p>The card is recorded as a GUI display list and painted by the same
 * click-through overlay as ESP. Its anchor is the top of the player's
 * interpolated ESP box, projected with the exact matrices the game used for the
 * frame, so the strip follows the head in the world instead of sitting in a
 * corner of the screen. The Height setting raises it further above the head.</p>
 */
public final class InventoryHud extends Module {

    private static final int SLOT = 20;
    private static final int GAP = 4;
    private static final int PAD = 3;
    private static final int SLOTS = 6;

    private final Setting height = setting(Setting.integer("Height", 12, 0, 100));
    private final Setting range = setting(Setting.integer("Range", 64, 8, 128));
    private final Setting scale = setting(Setting.decimal("Scale", 0.8, 0.1, 3.0));
    private final Setting minScale = setting(Setting.decimal("Min scale", 0.5, 0.1, 2.0));
    private final Setting maxScale = setting(Setting.decimal("Max scale", 2.0, 0.5, 4.0));

    private final float[] screen = new float[4];
    private boolean reported;

    public InventoryHud() {
        super("InventoryHud", Category.RENDER);
        Bl.bus().subscribe(this, RenderLevelEvent.class, event -> {
            if (enabled) {
                draw();
            }
        });
    }

    @Override
    protected void onEnable() {
        EspOverlay overlay = EspOverlay.get();
        if (overlay.canHost()) {
            overlay.start();
        }
    }

    @Override
    protected void onDisable() {
        EspOverlay.get().submitHud(null);
    }

    @Override
    protected void onTick() {
    }

    private void draw() {
        Object minecraft = Reflect.instance();
        EspOverlay overlay = EspOverlay.get();
        if (minecraft == null || !enabled || !overlay.canHost()) {
            overlay.submitHud(null);
            return;
        }
        Object player = Reflect.player();
        Object currentScreen = Reflect.getField(minecraft, "currentScreen");
        EspScene scene = EspScene.get();
        if (player == null || currentScreen != null) {
            overlay.submitHud(null);
            return;
        }
        if (scene.blocked()) {
            // A frame that falls between two overlay presents. Keep the card
            // the overlay is already showing instead of flickering it off.
            return;
        }
        int width = scene.frameWidth();
        int heightPixels = scene.frameHeight();
        int[] scaled = screenSize(minecraft);
        if (width <= 0 || heightPixels <= 0 || scaled == null) {
            overlay.submitHud(null);
            if (!reported) {
                reported = true;
                AgentLog.info("[Bald HUD] could not read the game window size");
            }
            return;
        }
        if (!overlay.isActive()) {
            overlay.start();
        }
        float guiScale = Math.max(1.0f, width / (float) Math.max(1, scaled[0]));
        if (!reported) {
            reported = true;
            AgentLog.info("[Bald HUD] equipment cards at " + width + "x" + heightPixels
                    + " scale=" + guiScale);
        }
        overlay.submitHud(build(scene, player, width, heightPixels, guiScale));
    }

    /**
     * Builds one card per visible player, in framebuffer pixels. Every card is
     * laid out around the projected top centre of the player's box, so the item
     * strip stays over that player's head while the camera moves.
     */
    private GuiSnapshot build(EspScene scene, Object self, int width, int frameHeight,
            float guiScale) {
        List<GuiSnapshot.Primitive> primitives = new ArrayList<>();
        double max = range.getInt();
        double maxSquared = max * max;
        // Scale is the manual size and always applies. Min scale and Max scale
        // bound the distance factor: close players can grow up to Max scale and
        // far players shrink down to Min scale, never further.
        double low = Math.min(minScale.getDouble(), maxScale.getDouble());
        double high = Math.max(minScale.getDouble(), maxScale.getDouble());

        for (Object entity : scene.entities()) {
            if (entity == self || !Worlds.isPlayer(entity) || !Worlds.alive(entity)) {
                continue;
            }
            double distanceSquared = scene.distanceSquared(entity);
            if (!(distanceSquared <= maxSquared)) {
                continue;
            }
            double distance = Math.max(1.0, Math.sqrt(distanceSquared));
            double factor = Math.max(low, Math.min(high,
                    1.0 - (distance - 8.0) / 48.0));
            float unit = guiScale * (float) (scale.getDouble() * factor);
            int slot = Math.max(6, Math.round(SLOT * unit));
            int gap = Math.max(1, Math.round(GAP * unit));
            int pad = Math.max(1, Math.round(PAD * unit));
            int cardWidth = pad * 2 + SLOTS * slot + (SLOTS - 1) * gap;
            int meta = Math.max(2, Math.round(8 * unit));
            int cardHeight = pad * 2 + slot + meta;
            float offset = 4 * unit + height.getInt() * unit;
            float countScale = 0.9f * unit;
            float durabilityScale = 0.6f * unit;
            float[] bounds = scene.entityBox(entity);
            if (bounds == null) {
                continue;
            }
            float headX = (bounds[0] + bounds[3]) * 0.5f;
            float headY = bounds[4];
            float headZ = (bounds[2] + bounds[5]) * 0.5f;
            if (!scene.projectPoint(headX, headY, headZ, screen)) {
                continue;
            }
            Object[] stacks = equipment(entity);
            if (empty(stacks)) {
                continue;
            }
            int cardX = Math.round(screen[0] - cardWidth * 0.5f);
            int cardY = Math.round(screen[1] - offset) - cardHeight;
            if (cardX + cardWidth < 0 || cardX > width
                    || cardY + cardHeight < 0 || cardY > frameHeight) {
                continue;
            }
            card(primitives, stacks, cardX, cardY, cardWidth, cardHeight,
                    slot, gap, pad, countScale, durabilityScale, width, frameHeight);
        }
        return new GuiSnapshot(width, frameHeight,
                primitives.toArray(new GuiSnapshot.Primitive[0]));
    }

    private static void card(List<GuiSnapshot.Primitive> primitives, Object[] stacks,
            int x, int y, int width, int height, int slot, int gap, int pad,
            float countScale, float durabilityScale, int screenWidth, int screenHeight) {
        rect(primitives, x, y, x + width, y + height,
                0xE60A0F0D, 0xE60A0F0D, screenWidth, screenHeight);
        rect(primitives, x, y, x + width, y + 1,
                0xFF2A3A32, 0xFF2A3A32, screenWidth, screenHeight);
        rect(primitives, x, y + height - 1, x + width, y + height,
                0xFF1A2520, 0xFF1A2520, screenWidth, screenHeight);

        for (int index = 0; index < stacks.length; index++) {
            int slotX = x + pad + index * (slot + gap);
            int slotY = y + pad;
            boolean hand = index == 0;
            int border = hand ? 0xFF3DDC84 : 0xFF29352F;
            int background = hand ? 0xE61A2B22 : 0xE6131A17;
            rect(primitives, slotX, slotY, slotX + slot, slotY + slot,
                    border, border, screenWidth, screenHeight);
            rect(primitives, slotX + 1, slotY + 1, slotX + slot - 1, slotY + slot - 1,
                    background, background, screenWidth, screenHeight);

            Object stack = stacks[index];
            if (isEmpty(stack)) {
                continue;
            }
            String id = Interactions.itemId(stack);
            if (id != null) {
                int iconSize = Math.max(6, slot - 4);
                int iconX = slotX + (slot - iconSize) / 2;
                int iconY = slotY + (slot - iconSize) / 2;
                primitives.add(new GuiSnapshot.Icon(iconX, iconY, iconSize,
                        "item:" + id, iconFor(stack, id),
                        0, 0, screenWidth, screenHeight));
            }

            int count = number(Reflect.call(stack, "getCount"), 0);
            if (count > 1 || (hand && count > 0)) {
                String value = Integer.toString(count);
                int textX = Math.round(slotX + slot - 1 - BitmapFont.width(value, countScale));
                int textY = slotY + slot - Math.round(BitmapFont.height(countScale)) - 1;
                text(primitives, value, textX + 1, textY + 1, countScale,
                        0xB0000000, screenWidth, screenHeight);
                text(primitives, value, textX, textY, countScale,
                        0xFFFFFFFF, screenWidth, screenHeight);
            }

            int maxDamage = number(Reflect.call(stack, "getMaxDamage"), 0);
            if (maxDamage > 0) {
                int damage = number(Reflect.call(stack, "getDamage"), 0);
                int remaining = Math.max(0, maxDamage - damage);
                float fraction = remaining / (float) maxDamage;
                int color = fraction > 0.55f ? 0xFF4CE06B
                        : fraction > 0.25f ? 0xFFFFC857 : 0xFFFF5C5C;
                int barLeft = slotX + 1;
                int barRight = slotX + slot - 1;
                int barTop = slotY + slot + 1;
                rect(primitives, barLeft, barTop, barRight, barTop + 2,
                        0xFF202925, 0xFF202925, screenWidth, screenHeight);
                rect(primitives, barLeft, barTop,
                        barLeft + Math.round((barRight - barLeft) * fraction), barTop + 2,
                        color, color, screenWidth, screenHeight);
                text(primitives, Integer.toString(remaining), slotX, barTop + 4,
                        durabilityScale, 0xFFE6F3EC, screenWidth, screenHeight);
            }
        }
    }

    /**
     * The six displayed stacks. Equipment packets keep {@code getEquippedStack}
     * current for remote players, including their selected main hand, so that
     * is the primary source; inventory slots are only a fallback for runtimes
     * that expose a synced inventory instead.
     */
    private static Object[] equipment(Object entity) {
        Object inventory = Reflect.call(entity, "getInventory");
        Object main = Reflect.call(entity, "getMainHandStack");
        if (isEmpty(main) && inventory != null) {
            main = inventoryStack(inventory, selectedSlot(inventory));
        }
        Object offhand = Reflect.call(entity, "getOffHandStack");
        if (isEmpty(offhand)) {
            offhand = equipped(entity, inventory, "OFFHAND", 40);
        }
        return new Object[] {
                main,
                equipped(entity, inventory, "HEAD", 39),
                equipped(entity, inventory, "CHEST", 38),
                equipped(entity, inventory, "LEGS", 37),
                equipped(entity, inventory, "FEET", 36),
                offhand
        };
    }

    private static Object equipped(Object entity, Object inventory, String slotName,
            int fallbackSlot) {
        Object slot = equipmentSlot(slotName);
        Object stack = slot == null ? null : Reflect.call(entity, "getEquippedStack", slot);
        if (!isEmpty(stack)) {
            return stack;
        }
        return inventoryStack(inventory, fallbackSlot);
    }

    /** Resolves one EquipmentSlot enum constant by its mapped field name. */
    private static Object equipmentSlot(String name) {
        Class<?> type = Types.find("net/minecraft/world/entity/EquipmentSlot");
        return type == null ? null : Reflect.call(type, name);
    }

    /** Block items use the block atlas; ordinary items use the item atlas. */
    private static int[] iconFor(Object stack, String id) {
        Object item = Reflect.call(stack, "getItem");
        Object block = item == null ? null : Reflect.call(item, "getBlock");
        if (block != null) {
            String blockId = IconCatalog.idOf(IconCatalog.BLOCK, block);
            if (blockId != null) {
                return IconCatalog.icon(IconCatalog.BLOCK, blockId);
            }
        }
        return IconCatalog.icon(IconCatalog.ITEM, id);
    }

    private static Object inventoryStack(Object inventory, int slot) {
        return inventory == null ? null : Reflect.call(inventory, "getStack", slot);
    }

    private static int selectedSlot(Object inventory) {
        Object value = inventory == null ? null : Reflect.call(inventory, "getSelectedSlot");
        if (!(value instanceof Number)) {
            value = inventory == null ? null : Reflect.getField(inventory, "selectedSlot");
        }
        return value instanceof Number number ? number.intValue() : 0;
    }

    private static boolean empty(Object[] stacks) {
        for (Object stack : stacks) {
            if (!isEmpty(stack)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isEmpty(Object stack) {
        if (stack == null) {
            return true;
        }
        return Boolean.TRUE.equals(Reflect.call(stack, "isEmpty"))
                || number(Reflect.call(stack, "getCount"), 0) <= 0;
    }

    private static int number(Object value, int fallback) {
        return value instanceof Number number ? number.intValue() : fallback;
    }

    /** Scaled GUI size, used to convert the card layout from GUI pixels. */
    private static int[] screenSize(Object minecraft) {
        Object window = Reflect.call(minecraft, "getWindow");
        if (window == null) {
            return null;
        }
        // Window lives in com.mojang.blaze3d.platform at runtime, outside the
        // generated Minecraft mapping table. Its accessors are therefore only
        // reachable by their real names: Yarn getScaledWidth, or the official
        // getGuiScaledWidth used by this version.
        int width = number(Reflect.call(window, "getScaledWidth"), -1);
        int height = number(Reflect.call(window, "getScaledHeight"), -1);
        if (width <= 0) {
            width = number(Reflect.call(window, "getGuiScaledWidth"), -1);
        }
        if (height <= 0) {
            height = number(Reflect.call(window, "getGuiScaledHeight"), -1);
        }
        if (width <= 0) {
            width = number(Reflect.call(window, "method_4486"), -1);
        }
        if (height <= 0) {
            height = number(Reflect.call(window, "method_4502"), -1);
        }
        if (width <= 0) {
            width = number(Reflect.call(window, "o"), -1);
        }
        if (height <= 0) {
            height = number(Reflect.call(window, "p"), -1);
        }
        if (width <= 0) {
            width = number(Reflect.getField(window, "scaledWidth"), -1);
        }
        if (width <= 0) {
            width = number(Reflect.getField(window, "guiScaledWidth"), -1);
        }
        if (width <= 0) {
            width = number(Reflect.getField(window, "field_5180"), -1);
        }
        if (width <= 0) {
            width = number(Reflect.getField(window, "u"), -1);
        }
        if (height <= 0) {
            height = number(Reflect.getField(window, "scaledHeight"), -1);
        }
        if (height <= 0) {
            height = number(Reflect.getField(window, "guiScaledHeight"), -1);
        }
        if (height <= 0) {
            height = number(Reflect.getField(window, "field_5194"), -1);
        }
        if (height <= 0) {
            height = number(Reflect.getField(window, "v"), -1);
        }
        return width > 0 && height > 0 ? new int[] { width, height } : null;
    }

    private static void rect(List<GuiSnapshot.Primitive> primitives,
            float x0, float y0, float x1, float y1, int top, int bottom,
            int width, int height) {
        primitives.add(new GuiSnapshot.Rect(x0, y0, x1, y1, top, bottom,
                0, 0, width, height));
    }

    private static void text(List<GuiSnapshot.Primitive> primitives,
            String value, float x, float y, float scale, int color,
            int width, int height) {
        primitives.add(new GuiSnapshot.Text(x, y, scale, color, value,
                0, 0, width, height));
    }
}
