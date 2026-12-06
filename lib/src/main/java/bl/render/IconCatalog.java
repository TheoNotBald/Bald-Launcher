package bl.render;

import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import javax.imageio.ImageIO;

import bl.mc.Reflect;
import bl.mc.RuntimeMappings;
import bl.mc.Types;

/**
 * Enumerates the block and entity-type registries and turns their ids into
 * names plus small 16x16 icons for the ClickGui picker.
 *
 * <p>Vanilla ships block textures and per-entity spawn-egg textures inside the
 * client jar, so icons are decoded straight from the game classloader. Resource
 * packs that are not on the classpath simply fall back to a generated tile.
 * Everything here runs on the game thread; the overlay only receives finished
 * pixel arrays through {@link GuiSnapshot}.</p>
 */
public final class IconCatalog {

    public static final String BLOCK = "block";
    public static final String ENTITY = "entity";
    public static final String ITEM = "item";

    public record Entry(String kind, String id, String name) {
    }

    private static final Map<String, List<Entry>> lists = new HashMap<>();
    private static final Map<String, Object> values = new ConcurrentHashMap<>();
    private static final Map<Object, String> ids = Collections.synchronizedMap(new IdentityHashMap<>());
    private static final Map<String, int[]> icons = new ConcurrentHashMap<>();
    private static final Map<String, Integer> averages = new ConcurrentHashMap<>();

    private IconCatalog() {
    }

    /** All registered values of one kind, sorted by display name. */
    public static List<Entry> entries(String kind) {
        synchronized (lists) {
            List<Entry> cached = lists.get(kind);
            if (cached != null) {
                return cached;
            }
        }
        Object registry = registry(kind);
        if (registry == null) {
            return List.of();
        }
        List<Entry> built = build(kind, registry);
        synchronized (lists) {
            List<Entry> cached = lists.get(kind);
            if (cached != null) {
                return cached;
            }
            lists.put(kind, built);
            return built;
        }
    }

    public static Entry find(String kind, String id) {
        String normalized = normalize(id);
        for (Entry entry : entries(kind)) {
            if (entry.id().equals(normalized)) {
                return entry;
            }
        }
        return null;
    }

    /** Id of a live registry value, cached because entity types are singletons. */
    public static String idOf(String kind, Object value) {
        if (value == null) {
            return null;
        }
        String cached = ids.get(value);
        if (cached != null) {
            return cached;
        }
        Object registry = registry(kind);
        if (registry == null) {
            return null;
        }
        Object id = Reflect.call(registry, "getId", value);
        if (id == null) {
            id = Reflect.call(registry, "getKey", value);
        }
        if (id == null) {
            return null;
        }
        String text = id.toString();
        ids.put(value, text);
        return text;
    }

    /** Looks up the live Block or EntityType object for a registry id. */
    public static Object value(String kind, String id) {
        String key = kind + ":" + normalize(id);
        Object cached = values.get(key);
        if (cached != null) {
            return cached;
        }
        entries(kind);
        return values.get(key);
    }

    public static Set<Object> blockValues(Collection<String> selected) {
        entries(BLOCK);
        Set<Object> result = Collections.newSetFromMap(new IdentityHashMap<>());
        if (selected == null) {
            return result;
        }
        for (String id : selected) {
            Object block = values.get(BLOCK + ":" + normalize(id));
            if (block != null) {
                result.add(block);
            }
        }
        return result;
    }

    public static String displayName(String kind, String id) {
        Entry entry = find(kind, id);
        if (entry != null) {
            return entry.name();
        }
        Object value = value(kind, id);
        return value == null ? prettify(id) : nameOf(kind, value, normalize(id));
    }

    /**
     * 16x16 ARGB pixels for one registry value. The first texture that exists is
     * used, otherwise a generated tile keeps the row recognizable.
     */
    public static int[] icon(String kind, String id) {
        String normalized = normalize(id);
        String key = kind + ":" + normalized;
        int[] cached = icons.get(key);
        if (cached != null) {
            return cached;
        }
        int[] pixels = load(kind, pathOf(normalized));
        if (pixels == null) {
            pixels = generated(kind, key);
        }
        if (icons.size() > 4096) {
            icons.clear();
        }
        icons.put(key, pixels);
        return pixels;
    }

    public static int averageColor(String kind, String id) {
        String key = kind + ":" + normalize(id);
        Integer cached = averages.get(key);
        if (cached != null) {
            return cached;
        }
        int[] pixels = icon(kind, id);
        long red = 0;
        long green = 0;
        long blue = 0;
        long count = 0;
        for (int pixel : pixels) {
            int alpha = (pixel >>> 24) & 0xFF;
            if (alpha < 24) {
                continue;
            }
            red += (pixel >>> 16) & 0xFF;
            green += (pixel >>> 8) & 0xFF;
            blue += pixel & 0xFF;
            count++;
        }
        int color = count == 0 ? fallbackColor(kind, key)
                : 0xFF000000 | (int) (red / count) << 16 | (int) (green / count) << 8
                        | (int) (blue / count);
        averages.put(key, color);
        return color;
    }

    private static List<Entry> build(String kind, Object registry) {
        if (!(registry instanceof Iterable<?> iterable)) {
            return List.of();
        }
        List<Entry> built = new ArrayList<>();
        for (Object value : iterable) {
            String id = idOf(kind, value);
            if (id == null || isUnrenderableAir(kind, id)) {
                continue;
            }
            values.put(kind + ":" + id, value);
            built.add(new Entry(kind, id, nameOf(kind, value, id)));
        }
        built.sort(Comparator.comparing(entry -> entry.name().toLowerCase(Locale.ROOT)));
        return List.copyOf(built);
    }

    private static Object registry(String kind) {
        Class<?> type = Types.find("net/minecraft/core/registries/BuiltInRegistries");
        if (type == null) {
            type = Types.find("net/minecraft/registry/Registries");
        }
        if (type == null) {
            return null;
        }
        return Reflect.call(type, BLOCK.equals(kind) ? "BLOCK"
                : ITEM.equals(kind) ? "ITEM" : "ENTITY_TYPE");
    }

    private static boolean isUnrenderableAir(String kind, String id) {
        return BLOCK.equals(kind) && (id.endsWith(":air") || id.endsWith(":cave_air")
                || id.endsWith(":void_air"));
    }

    private static String nameOf(String kind, Object value, String id) {
        Object text = Reflect.call(value, "getName");
        if (text == null && ENTITY.equals(kind)) {
            text = Reflect.call(value, "getDescription");
        }
        Object string = text == null ? null : Reflect.call(text, "getString");
        if (string instanceof String name && !name.isBlank()) {
            return name;
        }
        return prettify(id);
    }

    private static int[] load(String kind, String path) {
        for (String candidate : textureCandidates(kind, path)) {
            String resource = "assets/minecraft/textures/" + (BLOCK.equals(kind) ? "block/" : "item/")
                    + candidate;
            int[] pixels = read(resource);
            if (pixels != null) {
                return pixels;
            }
        }
        return null;
    }

    private static List<String> textureCandidates(String kind, String path) {
        List<String> candidates = new ArrayList<>();
        if (BLOCK.equals(kind)) {
            candidates.add(path + ".png");
            candidates.add(path + "_still.png");
            candidates.add(path + "_0.png");
            candidates.add(path + "_top.png");
            candidates.add(path + "_side.png");
            candidates.add(path + "_front.png");
            String base = stripVariant(path);
            if (!base.equals(path)) {
                candidates.add(base + ".png");
                candidates.add(base + "_planks.png");
                candidates.add(base + "s.png");
                candidates.add(base + "_block.png");
            }
        } else if (ITEM.equals(kind)) {
            candidates.add(path + ".png");
        } else {
            candidates.add(path + "_spawn_egg.png");
            if ("player".equals(path)) {
                candidates.add("player_head.png");
            }
            candidates.add("egg.png");
        }
        return candidates;
    }

    private static String stripVariant(String path) {
        for (String suffix : new String[] { "_stairs", "_slab", "_wall", "_fence_gate", "_fence",
                "_trapdoor", "_door", "_pressure_plate", "_button", "_hanging_sign", "_sign",
                "_carpet", "_pane", "_bars" }) {
            if (path.endsWith(suffix) && path.length() > suffix.length()) {
                return path.substring(0, path.length() - suffix.length());
            }
        }
        return path;
    }

    private static int[] read(String resource) {
        ClassLoader gameLoader = RuntimeMappings.gameLoader();
        if (gameLoader != null) {
            int[] pixels = read(gameLoader, resource);
            if (pixels != null) {
                return pixels;
            }
        }
        ClassLoader context = Thread.currentThread().getContextClassLoader();
        if (context != null) {
            int[] pixels = read(context, resource);
            if (pixels != null) {
                return pixels;
            }
        }
        return read(IconCatalog.class.getClassLoader(), resource);
    }

    private static int[] read(ClassLoader loader, String resource) {
        if (loader == null) {
            return null;
        }
        try (InputStream stream = loader.getResourceAsStream(resource)) {
            if (stream == null) {
                return null;
            }
            BufferedImage image = ImageIO.read(stream);
            return image == null ? null : sample(image);
        } catch (Throwable unavailable) {
            return null;
        }
    }

    /** Nearest-neighbour 16x16 crop; animated strips contribute their first frame. */
    private static int[] sample(BufferedImage image) {
        int width = image.getWidth();
        int height = image.getHeight();
        if (width <= 0 || height <= 0) {
            return null;
        }
        int frameHeight = Math.min(16, height);
        int[] pixels = new int[16 * 16];
        for (int y = 0; y < 16; y++) {
            int sourceY = Math.min(height - 1, y * frameHeight / 16);
            for (int x = 0; x < 16; x++) {
                int sourceX = Math.min(width - 1, x * width / 16);
                pixels[y * 16 + x] = image.getRGB(sourceX, sourceY);
            }
        }
        return pixels;
    }

    private static int[] generated(String kind, String key) {
        int color = fallbackColor(kind, key);
        int[] pixels = new int[16 * 16];
        if (BLOCK.equals(kind)) {
            cube(pixels, color);
        } else {
            letter(pixels, color, initial(key));
        }
        return pixels;
    }

    private static int fallbackColor(String kind, String key) {
        if (BLOCK.equals(kind)) {
            Object block = values.get(key);
            if (block == null) {
                entries(BLOCK);
                block = values.get(key);
            }
            Object mapColor = block == null ? null : Reflect.call(block, "getDefaultMapColor");
            Object raw = mapColor == null ? null
                    : Reflect.getFieldAny(mapColor, "color", "col", "colorValue");
            if (raw instanceof Number number && (number.intValue() & 0xFFFFFF) != 0) {
                return 0xFF000000 | (number.intValue() & 0xFFFFFF);
            }
        }
        int hash = key.hashCode() * 0x9E3779B9;
        int red = 70 + Math.abs((hash >>> 16) & 0x7F);
        int green = 70 + Math.abs((hash >>> 8) & 0x7F);
        int blue = 70 + Math.abs(hash & 0x7F);
        return 0xFF000000 | red << 16 | green << 8 | blue;
    }

    private static void cube(int[] pixels, int color) {
        int top = lighten(color, 1.28f);
        int left = color;
        int right = darken(color, 0.72f);
        for (int y = 2; y <= 6; y++) {
            for (int x = 2; x <= 13; x++) {
                pixels[y * 16 + x] = top;
            }
        }
        for (int y = 7; y <= 13; y++) {
            for (int x = 2; x <= 7; x++) {
                pixels[y * 16 + x] = left;
            }
            for (int x = 8; x <= 13; x++) {
                pixels[y * 16 + x] = right;
            }
        }
        for (int x = 2; x <= 13; x++) {
            pixels[14 * 16 + x] = darken(color, 0.55f);
        }
    }

    private static void letter(int[] pixels, int color, char value) {
        int background = darken(color, 0.55f);
        int border = lighten(color, 1.35f);
        for (int y = 1; y < 15; y++) {
            for (int x = 1; x < 15; x++) {
                pixels[y * 16 + x] = background;
            }
        }
        for (int index = 1; index < 15; index++) {
            pixels[1 * 16 + index] = border;
            pixels[14 * 16 + index] = border;
            pixels[index * 16 + 1] = border;
            pixels[index * 16 + 14] = border;
        }
        for (int row = 0; row < 7; row++) {
            int bits = BitmapFont.glyphRow(value, row);
            for (int column = 0; column < 5; column++) {
                if ((bits & (1 << (4 - column))) == 0) {
                    continue;
                }
                int x = 3 + column * 2;
                int y = 1 + row * 2;
                for (int dy = 0; dy < 2; dy++) {
                    for (int dx = 0; dx < 2; dx++) {
                        pixels[(y + dy) * 16 + x + dx] = 0xFFFFFFFF;
                    }
                }
            }
        }
    }

    private static char initial(String key) {
        String path = key.substring(key.lastIndexOf(':') + 1);
        for (int index = 0; index < path.length(); index++) {
            char character = path.charAt(index);
            if (Character.isLetterOrDigit(character)) {
                return Character.toUpperCase(character);
            }
        }
        return '?';
    }

    private static int lighten(int color, float factor) {
        int red = Math.min(255, (int) (((color >>> 16) & 0xFF) * factor));
        int green = Math.min(255, (int) (((color >>> 8) & 0xFF) * factor));
        int blue = Math.min(255, (int) ((color & 0xFF) * factor));
        return 0xFF000000 | red << 16 | green << 8 | blue;
    }

    private static int darken(int color, float factor) {
        int red = (int) (((color >>> 16) & 0xFF) * factor);
        int green = (int) (((color >>> 8) & 0xFF) * factor);
        int blue = (int) ((color & 0xFF) * factor);
        return 0xFF000000 | red << 16 | green << 8 | blue;
    }

    private static String pathOf(String id) {
        int colon = id.indexOf(':');
        return colon < 0 ? id : id.substring(colon + 1);
    }

    private static String normalize(String id) {
        if (id == null) {
            return "";
        }
        String value = id.trim().toLowerCase(Locale.ROOT);
        return value.indexOf(':') < 0 ? "minecraft:" + value : value;
    }

    private static String prettify(String id) {
        String path = id == null ? "" : id;
        int colon = path.indexOf(':');
        if (colon >= 0) {
            path = path.substring(colon + 1);
        }
        StringBuilder result = new StringBuilder(path.length());
        boolean capitalize = true;
        for (int index = 0; index < path.length(); index++) {
            char character = path.charAt(index);
            if (character == '_' || character == '/') {
                result.append(' ');
                capitalize = true;
            } else {
                result.append(capitalize ? Character.toUpperCase(character) : character);
                capitalize = false;
            }
        }
        return result.length() == 0 ? "Unknown" : result.toString();
    }
}
