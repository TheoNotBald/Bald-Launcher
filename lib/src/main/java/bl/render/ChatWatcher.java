package bl.render;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Locale;

import bl.mc.Reflect;

/**
 * Rolling buffer of client chat lines.
 *
 * <p>Used to confirm a suspected logout: a marker is only shown when the same
 * player's name shows up in chat around the moment their tab entry vanished,
 * which is what the server prints for a real disconnect ("Steve left the
 * game"). The buffer is read from the chat HUD list on the client thread.</p>
 */
public final class ChatWatcher {

    private static final long POLL_INTERVAL_MILLIS = 200L;
    private static final long BUFFER_MILLIS = 60_000L;
    private static final int MAX_LINES = 160;
    private static final int FIRST_POLL_LINES = 8;
    private static final int SCAN_LIMIT = 40;

    private final Deque<Line> lines = new ArrayDeque<>();
    private final Deque<String> pending = new ArrayDeque<>();
    private Object lastSeen;
    // Starts at 0 rather than Long.MIN_VALUE: now - Long.MIN_VALUE overflows
    // and would keep the first poll from ever passing the interval check.
    private long lastPollMillis;

    private record Line(long at, String text) {
    }

    static boolean pollDue(long now, long lastPollMillis) {
        return now - lastPollMillis >= POLL_INTERVAL_MILLIS;
    }

    /** Appends any chat that arrived since the previous poll. */
    public void poll(long now) {
        if (!pollDue(now, lastPollMillis)) {
            return;
        }
        lastPollMillis = now;
        List<?> messages = messages();
        if (messages == null || messages.isEmpty()) {
            return;
        }
        boolean first = lastSeen == null;
        // ChatHud stores the newest message at index 0, so walk from newest
        // towards older entries until the marker from the previous poll.
        List<String> fresh = scanNewestFirst(messages, lastSeen, SCAN_LIMIT, ChatWatcher::textOf);
        lastSeen = messages.get(0);
        if (fresh.isEmpty()) {
            return;
        }
        Collections.reverse(fresh);
        if (first) {
            // Existing history is old and must not confirm anything by itself.
            fresh = fresh.subList(Math.max(0, fresh.size() - FIRST_POLL_LINES), fresh.size());
        }
        for (String text : fresh) {
            lines.addLast(new Line(now, text));
            pending.addLast(text);
        }
        while (pending.size() > MAX_LINES) {
            pending.removeFirst();
        }
        while (lines.size() > MAX_LINES) {
            lines.removeFirst();
        }
        lines.removeIf(line -> now - line.at() > BUFFER_MILLIS);
    }

    /** Fresh texts in newest-first order, stopping at the previous marker. */
    static List<String> scanNewestFirst(List<?> messages, Object lastSeen, int limit,
            java.util.function.Function<Object, String> extract) {
        List<String> fresh = new ArrayList<>();
        for (int index = 0; index < messages.size() && fresh.size() < limit; index++) {
            Object line = messages.get(index);
            if (line == lastSeen) {
                break;
            }
            String text = extract.apply(line);
            if (text != null && !text.isEmpty()) {
                fresh.add(text);
            }
        }
        return fresh;
    }

    /** Lines that arrived since the previous call, oldest first. */
    public List<String> drain(long now) {
        poll(now);
        List<String> out = new ArrayList<>(pending);
        pending.clear();
        return out;
    }

    /** True when {@code name} appears in a buffered line at or after {@code sinceMillis}. */
    public boolean mentioned(String name, long sinceMillis) {
        if (name == null || name.isEmpty()) {
            return false;
        }
        for (Line line : lines) {
            if (line.at() < sinceMillis) {
                continue;
            }
            if (mentions(line.text(), name)) {
                return true;
            }
        }
        return false;
    }

    public void clear() {
        lines.clear();
        pending.clear();
        lastSeen = null;
    }

    /** Whole-word, case-insensitive match so "Steve" does not match "Steveo". */
    static boolean mentions(String text, String name) {
        if (text == null || name == null || name.isEmpty()) {
            return false;
        }
        String haystack = text.toLowerCase(Locale.ROOT);
        String needle = name.toLowerCase(Locale.ROOT);
        int from = 0;
        while (from <= haystack.length() - needle.length()) {
            int index = haystack.indexOf(needle, from);
            if (index < 0) {
                return false;
            }
            int before = index - 1;
            int after = index + needle.length();
            boolean startOk = before < 0 || !isNameChar(haystack.charAt(before));
            boolean endOk = after >= haystack.length() || !isNameChar(haystack.charAt(after));
            if (startOk && endOk) {
                return true;
            }
            from = index + 1;
        }
        return false;
    }

    private static boolean isNameChar(char value) {
        return Character.isLetterOrDigit(value) || value == '_';
    }

    private static List<?> messages() {
        Object minecraft = Reflect.instance();
        if (minecraft == null) {
            return null;
        }
        Object hud = Reflect.fieldOfType(minecraft, "net/minecraft/client/gui/hud/InGameHud");
        if (hud == null) {
            hud = Reflect.call(minecraft, "getInGameHud");
        }
        Object chat = hud == null ? null : Reflect.call(hud, "getChatHud");
        if (chat == null) {
            return null;
        }
        // ChatHud keeps the full list in a private field with no accessor. The
        // intermediary name is mapped at runtime; a plain List field fallback
        // covers runtimes where that alias is missing.
        Object raw = Reflect.getField(chat, "field_2061");
        if (raw == null) {
            raw = Reflect.getFieldAny(chat, "messages", "allMessages");
        }
        if (raw instanceof List<?> list) {
            return list;
        }
        for (java.lang.reflect.Field field : chat.getClass().getDeclaredFields()) {
            if (!List.class.isAssignableFrom(field.getType())) {
                continue;
            }
            try {
                field.setAccessible(true);
                Object value = field.get(chat);
                if (value instanceof List<?> fallback) {
                    return fallback;
                }
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                // Try the next list-shaped field.
            }
        }
        return null;
    }

    private static String textOf(Object line) {
        Object content = Reflect.call(line, "content");
        Object text = content == null ? null : Reflect.call(content, "getString");
        return text instanceof String value ? value : null;
    }
}
