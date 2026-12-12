package bl.render;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import bl.AgentLog;
import bl.mc.Reflect;
import bl.mc.RuntimeMappings;

/**
 * Re-creates the vanilla command-suggestion list in the click-through overlay.
 *
 * <p>Minecraft draws the list straight into its own framebuffer, so a screen
 * share records every command the player types. {@code SuggestionListHook} stops
 * that drawing and calls {@link #render}; the list is laid out again from the
 * same values the vanilla list uses (area, visible range, selection, fill
 * colour), so it sits exactly where the game would have put it. The overlay
 * window is excluded from display capture, so only the player sees it.</p>
 *
 * <p>Only Bald client command lists are moved. A list for any other command is
 * drawn by the game as usual and stays visible in a screen share.</p>
 *
 * <p>Only drawing is replaced. Tab completion, the arrow keys, the mouse wheel
 * and clicking a line are handled by the vanilla list object, which still
 * receives and handles those events with the same area and row layout.</p>
 */
public final class ChatCompletions {

    private static final int SELECTED_TEXT = 0xFFFFFF55;
    private static final int NORMAL_TEXT = 0xFFAAAAAA;
    private static final int ROW_HEIGHT = 12;

    private static boolean submitted;
    private static boolean reported;
    private static Method getText;

    private ChatCompletions() {
    }

    /**
     * Called at the head of the vanilla list's render method. Returns true when
     * the overlay took the frame, false to let Minecraft draw as usual.
     */
    public static boolean render(Object list, Object context, int mouseX, int mouseY) {
        try {
            if (!isClientCommand(typedText(list))) {
                // Only Bald command completions are hidden from the capture.
                // Every other list stays with the game.
                if (submitted) {
                    submitted = false;
                    EspOverlay.get().submitCompletions(null);
                }
                return false;
            }
            EspOverlay overlay = EspOverlay.get();
            if (!overlay.canHost()) {
                return false;
            }
            if (!overlay.passthroughSupported()) {
                // The window is created on the game thread, the thread this
                // runs on, so the very first list frame is already hosted.
                overlay.start();
                if (!overlay.passthroughSupported()) {
                    return false;
                }
            }
            GuiSnapshot snapshot = build(list, context);
            if (snapshot == null) {
                return false;
            }
            overlay.submitCompletions(snapshot);
            submitted = true;
            if (!reported) {
                reported = true;
                AgentLog.info("[Bald Agent] chat completion list handed to the overlay");
            }
            if (!overlay.externalPreferred()) {
                overlay.submitCompletions(null);
                submitted = false;
                return false;
            }
            return true;
        } catch (Throwable ignored) {
            // Falling back to the vanilla list is always safe.
            return false;
        }
    }

    /** Drops the overlay copy as soon as the chat suggestions are closed. */
    public static void tick() {
        if (!submitted) {
            return;
        }
        try {
            Object minecraft = Reflect.instance();
            Object screen = minecraft == null ? null : Reflect.getField(minecraft, "currentScreen");
            boolean open = false;
            if (screen != null && RuntimeMappings.matchesClass(screen.getClass(),
                    "net/minecraft/client/gui/screen/ChatScreen")) {
                Object suggestor = Reflect.getField(screen, "chatInputSuggestor");
                open = Boolean.TRUE.equals(Reflect.call(suggestor, "isOpen"));
            }
            if (!open) {
                EspOverlay.get().submitCompletions(null);
                submitted = false;
            }
        } catch (Throwable ignored) {
            // A stale list disappears on its own after the overlay stamp expires.
        }
    }

    /** Text the player had typed when this list was made, or null if unknown. */
    private static String typedText(Object list) {
        Object value = Reflect.getField(list, "typedText");
        return value instanceof String text ? text : null;
    }

    /**
     * True when the typed text is a Bald client command or a prefix of one.
     * Chat completion is only offered for slash commands, so the leading slash
     * is dropped before the root word is checked.
     */
    private static boolean isClientCommand(String typed) {
        if (typed == null) {
            return false;
        }
        String text = typed.trim().toLowerCase(Locale.ROOT);
        if (text.startsWith("/") || text.startsWith(".")) {
            text = text.substring(1);
        }
        int space = text.indexOf(' ');
        String root = space < 0 ? text : text.substring(0, space);
        if (root.isEmpty()) {
            return false;
        }
        if (root.equals("bald")) {
            return true;
        }
        if (root.startsWith("vclip") || root.startsWith("hclip")) {
            return true;
        }
        // /baldclient, and the partly typed /baldc... form. A shorter prefix
        // such as /ba is left alone because server commands share it.
        return root.length() >= 4 && "baldclient".startsWith(root);
    }

    private static GuiSnapshot build(Object list, Object context) {
        Object suggestor = Reflect.fieldOfType(list,
                "net/minecraft/client/gui/screen/ChatInputSuggestor");
        Object area = Reflect.getField(list, "area");
        Object value = Reflect.getField(list, "suggestions");
        if (suggestor == null || area == null || !(value instanceof List<?> suggestions)) {
            return null;
        }
        int x = number(Reflect.call(area, "getX"), -1);
        int y = number(Reflect.call(area, "getY"), -1);
        int width = number(Reflect.call(area, "getWidth"), -1);
        int height = number(Reflect.call(area, "getHeight"), -1);
        if (x < 0 || y < 0 || width <= 0 || height <= 0) {
            return null;
        }
        int screenWidth = number(Reflect.call(context, "getScaledWindowWidth"), -1);
        int screenHeight = number(Reflect.call(context, "getScaledWindowHeight"), -1);
        if (screenWidth <= 0 || screenHeight <= 0) {
            return null;
        }
        int limit = number(Reflect.getField(suggestor, "maxSuggestionSize"), height / ROW_HEIGHT);
        int rows = Math.min(height / ROW_HEIGHT, Math.min(suggestions.size(), Math.max(0, limit)));
        int first = number(Reflect.getField(list, "inWindowIndex"), 0);
        int selected = number(Reflect.getField(list, "selection"), 0);
        if (rows <= 0 || first < 0 || first + rows > suggestions.size()) {
            return null;
        }
        int fill = number(Reflect.getField(suggestor, "color"), 0xD0000000);
        int background = (fill & 0x00FFFFFF) | 0xC0000000;
        int top = y;
        int bottom = y + rows * ROW_HEIGHT;
        List<GuiSnapshot.Primitive> primitives = new ArrayList<>(rows + 3);
        rect(primitives, x, top, x + width, bottom, background, screenWidth, screenHeight);
        rect(primitives, x, top, x + width, top + 1, 0xFF2A2A2A, screenWidth, screenHeight);
        rect(primitives, x, bottom - 1, x + width, bottom, 0xFF2A2A2A, screenWidth, screenHeight);
        for (int row = 0; row < rows; row++) {
            Object suggestion = suggestions.get(first + row);
            String text = text(suggestion);
            if (text.isEmpty()) {
                continue;
            }
            int rowY = top + row * ROW_HEIGHT;
            boolean active = first + row == selected;
            primitives.add(new GuiSnapshot.Text(x + 1, rowY + 2, 1.0f,
                    active ? SELECTED_TEXT : NORMAL_TEXT, text, 0, 0, screenWidth, screenHeight));
        }
        return new GuiSnapshot(screenWidth, screenHeight,
                primitives.toArray(new GuiSnapshot.Primitive[0]));
    }

    private static String text(Object suggestion) {
        try {
            Method method = getText;
            if (method == null) {
                method = suggestion.getClass().getMethod("getText");
                method.setAccessible(true);
                getText = method;
            }
            Object value = method.invoke(suggestion);
            return value instanceof String string ? string : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static void rect(List<GuiSnapshot.Primitive> primitives,
            int x0, int y0, int x1, int y1, int color, int width, int height) {
        primitives.add(new GuiSnapshot.Rect(x0, y0, x1, y1, color, color,
                0, 0, width, height));
    }

    private static int number(Object value, int fallback) {
        return value instanceof Number number ? number.intValue() : fallback;
    }
}
