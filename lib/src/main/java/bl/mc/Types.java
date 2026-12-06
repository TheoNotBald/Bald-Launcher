package bl.mc;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class Types {

    private static final ConcurrentHashMap<String, Optional<Class<?>>> classes = new ConcurrentHashMap<>();

    private Types() {
    }

    public static Class<?> find(String internalName) {
        String normalizedName = internalName.replace('.', '/');
        return classes.computeIfAbsent(normalizedName, Types::load).orElse(null);
    }

    private static Optional<Class<?>> load(String internalName) {
        ClassLoader loader = RuntimeMappings.gameLoader();
        if (loader == null) {
            loader = Thread.currentThread().getContextClassLoader();
        }
        // Try every mapped name: the runtime namespace is a guess taken from
        // the last transformed hook class and must not disable the agent.
        for (String runtimeName : RuntimeMappings.classNames(internalName)) {
            try {
                // Load without initializing: registries and packet statics are
                // not ready when the agent reflects on them, and static field
                // access initializes the class when the game actually needs it.
                return Optional.of(Class.forName(runtimeName.replace('/', '.'), false, loader));
            } catch (ClassNotFoundException | LinkageError ignored) {
                // Fall through to the next alias.
            }
        }
        return Optional.empty();
    }

    public static boolean matches(Class<?> type, String internalName) {
        return RuntimeMappings.matchesClass(type, internalName);
    }

    public static boolean isInstanceOf(Object value, String internalName) {
        if (value == null) {
            return false;
        }
        Class<?> targetType = find(internalName);
        return targetType != null && targetType.isAssignableFrom(value.getClass());
    }

    public static Class<?> clipContext() {
        return find("net/minecraft/world/level/ClipContext");
    }

    public static Class<?> entity() {
        return find("net/minecraft/world/entity/Entity");
    }

    public static Class<?> attributes() {
        return find("net/minecraft/world/entity/ai/attributes/Attributes");
    }

    public static Class<?> itemStack() {
        return find("net/minecraft/world/item/ItemStack");
    }
}
