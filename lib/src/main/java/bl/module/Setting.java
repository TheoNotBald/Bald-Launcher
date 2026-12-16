package bl.module;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.BooleanSupplier;

public final class Setting {

    public enum Type {
        BOOL,
        INT,
        DOUBLE,
        ENUM,
        COLOR,
        KEY,
        TEXT,
        LIST
    }

    public final String name;
    public final Type type;
    private final BooleanSupplier visibility;

    private boolean bool;
    private int number;
    private double decimal;
    private String choice;
    private int color;
    private int key;
    private int min;
    private int max;
    private double dmin;
    private double dmax;
    private List<String> options;
    private String text = "";
    private int textLimit = 128;
    private String selectionKind = "";
    private final Set<String> selection = new LinkedHashSet<>();

    private Setting(String name, Type type, BooleanSupplier visibility) {
        this.name = name;
        this.type = type;
        this.visibility = visibility;
    }

    public static Setting bool(String name, boolean value) {
        return bool(name, value, () -> true);
    }

    public static Setting bool(String name, boolean value, BooleanSupplier visibility) {
        Setting setting = new Setting(name, Type.BOOL, visibility);
        setting.bool = value;
        return setting;
    }

    public static Setting integer(String name, int value, int min, int max) {
        return integer(name, value, min, max, () -> true);
    }

    public static Setting integer(String name, int value, int min, int max, BooleanSupplier visibility) {
        if (min > max || value < min || value > max) {
            throw new IllegalArgumentException("Invalid integer setting range or default: " + name);
        }
        Setting setting = new Setting(name, Type.INT, visibility);
        setting.number = value;
        setting.min = min;
        setting.max = max;
        return setting;
    }

    public static Setting decimal(String name, double value, double min, double max) {
        return decimal(name, value, min, max, () -> true);
    }

    public static Setting decimal(String name, double value, double min, double max, BooleanSupplier visibility) {
        if (!Double.isFinite(min) || !Double.isFinite(max) || !Double.isFinite(value)
                || min > max || value < min || value > max) {
            throw new IllegalArgumentException("Invalid decimal setting range or default: " + name);
        }
        Setting setting = new Setting(name, Type.DOUBLE, visibility);
        setting.decimal = value;
        setting.dmin = min;
        setting.dmax = max;
        return setting;
    }

    public static Setting enumeration(String name, String value, List<String> options) {
        return enumeration(name, value, options, () -> true);
    }

    public static Setting enumeration(String name, String value, List<String> options,
            BooleanSupplier visibility) {
        if (options == null || options.isEmpty() || !options.contains(value)) {
            throw new IllegalArgumentException("Invalid enum setting default: " + name);
        }
        Setting setting = new Setting(name, Type.ENUM, visibility);
        setting.choice = value;
        setting.options = List.copyOf(options);
        return setting;
    }

    public static Setting enumOf(String name, Enum<?> value) {
        if (value == null) {
            throw new IllegalArgumentException("Enum setting default cannot be null: " + name);
        }
        List<String> options = new java.util.ArrayList<>();
        for (Object option : value.getDeclaringClass().getEnumConstants()) {
            options.add(((Enum<?>) option).name());
        }
        return enumeration(name, value.name(), options);
    }

    public static Setting color(String name, int value) {
        Setting setting = new Setting(name, Type.COLOR, () -> true);
        setting.color = value;
        return setting;
    }

    public static Setting key(String name, int value) {
        return key(name, value, () -> true);
    }

    public static Setting key(String name, int value, BooleanSupplier visibility) {
        Setting setting = new Setting(name, Type.KEY, visibility);
        setting.key = value;
        return setting;
    }

    /** Free text edited in the dashboard; newlines are rejected by the config format. */
    public static Setting text(String name, String value) {
        return text(name, value, 128);
    }

    public static Setting text(String name, String value, int maxLength) {
        return text(name, value, maxLength, () -> true);
    }

    public static Setting text(String name, String value, int maxLength,
            BooleanSupplier visibility) {
        if (maxLength < 8 || maxLength > 1024) {
            throw new IllegalArgumentException("Invalid text setting length: " + name);
        }
        Setting setting = new Setting(name, Type.TEXT, visibility);
        setting.textLimit = maxLength;
        setting.setText(value == null ? "" : value);
        return setting;
    }

    /** A multi-select list of item ids such as {@code minecraft:trident}. */
    public static Setting items(String name, String... defaults) {
        return selection(name, "item", defaults);
    }

    /** A multi-select list of block ids such as {@code minecraft:diamond_ore}. */
    public static Setting blocks(String name, String... defaults) {
        return selection(name, "block", defaults);
    }

    /** A multi-select list of entity type ids such as {@code minecraft:zombie}. */
    public static Setting entities(String name, String... defaults) {
        return selection(name, "entity", defaults);
    }

    public static Setting selection(String name, String kind, String... defaults) {
        if (kind == null || !(kind.equals("block") || kind.equals("entity") || kind.equals("item"))) {
            throw new IllegalArgumentException("Unknown selection kind: " + kind);
        }
        Setting setting = new Setting(name, Type.LIST, () -> true);
        setting.selectionKind = kind;
        if (defaults != null) {
            for (String defaultValue : defaults) {
                String normalized = normalizeSelection(defaultValue);
                if (normalized != null) {
                    setting.selection.add(normalized);
                }
            }
        }
        return setting;
    }

    public boolean visible() {
        return visibility.getAsBoolean();
    }

    public boolean getBool() {
        return bool;
    }

    public int getInt() {
        return number;
    }

    public double getDouble() {
        return decimal;
    }

    public String getEnum() {
        return choice;
    }

    public String getText() {
        return text;
    }

    public int getTextLimit() {
        return textLimit;
    }

    public void setText(String value) {
        String cleaned = value == null ? "" : value.replace('\r', ' ').replace('\n', ' ');
        text = cleaned.length() > textLimit ? cleaned.substring(0, textLimit) : cleaned;
    }

    public <E extends Enum<E>> E getEnum(Class<E> enumType) {
        return Enum.valueOf(enumType, choice);
    }

    public int getColor() {
        return color;
    }

    public int getKey() {
        return key;
    }

    public String selectionKind() {
        return selectionKind;
    }

    public List<String> getSelection() {
        return List.copyOf(selection);
    }

    /** Cheap guard so per-entity selection checks can be skipped when unused. */
    public boolean hasSelection() {
        return !selection.isEmpty();
    }

    public boolean selectionContains(String id) {
        String normalized = normalizeSelection(id);
        return normalized != null && selection.contains(normalized);
    }

    /** Adds or removes one id and returns true when it is now selected. */
    public boolean toggleSelection(String id) {
        String normalized = normalizeSelection(id);
        if (normalized == null) {
            return false;
        }
        if (!selection.remove(normalized)) {
            selection.add(normalized);
            return true;
        }
        return false;
    }

    public void setSelection(Collection<String> ids) {
        selection.clear();
        if (ids == null) {
            return;
        }
        for (String id : ids) {
            String normalized = normalizeSelection(id);
            if (normalized != null) {
                selection.add(normalized);
            }
        }
    }

    public void clearSelection() {
        selection.clear();
    }

    private static String normalizeSelection(String id) {
        if (id == null) {
            return null;
        }
        String value = id.trim().toLowerCase(Locale.ROOT);
        if (value.isEmpty() || value.length() > 120 || value.indexOf(',') >= 0
                || value.chars().anyMatch(Character::isWhitespace)) {
            return null;
        }
        if (value.indexOf(':') < 0) {
            value = "minecraft:" + value;
        }
        if (value.startsWith(":") || value.endsWith(":")) {
            return null;
        }
        return value;
    }

    public int getMin() {
        return min;
    }

    public int getMax() {
        return max;
    }

    public double getDMin() {
        return dmin;
    }

    public double getDMax() {
        return dmax;
    }

    public List<String> getOptions() {
        return options;
    }

    public void setBool(boolean value) {
        bool = value;
    }

    public void setInt(int value) {
        number = Math.max(min, Math.min(max, value));
    }

    public void setDouble(double value) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException("Setting value must be finite: " + name);
        }
        decimal = Math.max(dmin, Math.min(dmax, value));
    }

    public void setEnum(String value) {
        if (options == null || !options.contains(value)) {
            throw new IllegalArgumentException("Unknown option for " + name + ": " + value);
        }
        choice = value;
    }

    public void setColor(int value) {
        color = value;
    }

    public void setKey(int value) {
        if (value < 0) {
            throw new IllegalArgumentException("Key code cannot be negative: " + name);
        }
        key = value;
    }

    public String display() {
        return switch (type) {
            case BOOL -> bool ? "on" : "off";
            case INT -> String.valueOf(number);
            case DOUBLE -> String.format("%.2f", decimal);
            case ENUM -> choice;
            case COLOR -> String.format("#%06X", color & 0xFFFFFF);
            case KEY -> key == 0 ? "-" : String.valueOf(key);
            case TEXT -> text;
            case LIST -> selection.size() + " selected";
        };
    }
}
