package bl.util;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Human-readable GLFW key names used by the {@code /baldclient bind} command. */
public final class KeyNames {

    private static final Map<String, Integer> CODES = new LinkedHashMap<>();
    private static final Map<Integer, String> NAMES = new LinkedHashMap<>();

    static {
        named("NONE", 0);
        named("ESCAPE", 256);
        named("ENTER", 257);
        named("TAB", 258);
        named("BACKSPACE", 259);
        named("INSERT", 260);
        named("DELETE", 261);
        named("RIGHT", 262);
        named("LEFT", 263);
        named("DOWN", 264);
        named("UP", 265);
        named("PAGE UP", 266);
        named("PAGE DOWN", 267);
        named("HOME", 268);
        named("END", 269);
        named("CAPS LOCK", 280);
        named("SCROLL LOCK", 281);
        named("PRINT SCREEN", 283);
        named("PAUSE", 284);
        named("F1", 290);
        named("F2", 291);
        named("F3", 292);
        named("F4", 293);
        named("F5", 294);
        named("F6", 295);
        named("F7", 296);
        named("F8", 297);
        named("F9", 298);
        named("F10", 299);
        named("F11", 300);
        named("F12", 301);
        named("LEFT SHIFT", 340);
        named("LEFT CONTROL", 341);
        named("LEFT ALT", 342);
        named("LEFT SUPER", 343);
        named("RIGHT SHIFT", 344);
        named("RIGHT CONTROL", 345);
        named("RIGHT ALT", 346);
        named("RIGHT SUPER", 347);
        named("SPACE", 32);
        named("APOSTROPHE", 39);
        named("COMMA", 44);
        named("MINUS", 45);
        named("PERIOD", 46);
        named("SLASH", 47);
        named("SEMICOLON", 59);
        named("EQUAL", 61);
        named("LEFT BRACKET", 91);
        named("BACKSLASH", 92);
        named("RIGHT BRACKET", 93);
        named("GRAVE", 96);
        for (int key = 'A'; key <= 'Z'; key++) {
            named(String.valueOf((char) key), key);
        }
        for (int key = '0'; key <= '9'; key++) {
            named(String.valueOf((char) key), key);
        }
        alias("RSHIFT", "RIGHT SHIFT");
        alias("LSHIFT", "LEFT SHIFT");
        alias("RCTRL", "RIGHT CONTROL");
        alias("LCTRL", "LEFT CONTROL");
        alias("RALT", "RIGHT ALT");
        alias("LALT", "LEFT ALT");
        alias("CTRL", "LEFT CONTROL");
        alias("SHIFT", "LEFT SHIFT");
        alias("ALT", "LEFT ALT");
        alias("ESC", "ESCAPE");
        alias("RETURN", "ENTER");
        alias("DEL", "DELETE");
        alias("INS", "INSERT");
        alias("PGUP", "PAGE UP");
        alias("PGDN", "PAGE DOWN");
        alias("`", "GRAVE");
        alias("-", "MINUS");
        alias("=", "EQUAL");
        alias("[", "LEFT BRACKET");
        alias("]", "RIGHT BRACKET");
        alias("\\", "BACKSLASH");
        alias(";", "SEMICOLON");
        alias("'", "APOSTROPHE");
        alias(",", "COMMA");
        alias(".", "PERIOD");
        alias("/", "SLASH");
    }

    private KeyNames() {
    }

    private static void named(String name, int code) {
        CODES.put(normalize(name), code);
        NAMES.put(code, name);
    }

    private static void alias(String alias, String target) {
        Integer code = CODES.get(normalize(target));
        if (code != null) {
            CODES.put(normalize(alias), code);
        }
    }

    /** Returns -1 for an unknown key name. */
    public static int parse(String name) {
        if (name == null) {
            return -1;
        }
        String normalized = normalize(name);
        Integer named = CODES.get(normalized);
        if (named != null) {
            return named;
        }
        try {
            int numeric = Integer.parseInt(normalized);
            return numeric >= 0 && numeric <= 400 ? numeric : -1;
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    public static String label(int code) {
        if (code == 0) {
            return "NONE";
        }
        return NAMES.getOrDefault(code, "KEY " + code);
    }

    private static String normalize(String name) {
        return name.trim().replace('_', ' ').replace('-', ' ')
                .replaceAll("\\s+", " ").toUpperCase(Locale.ROOT);
    }
}
