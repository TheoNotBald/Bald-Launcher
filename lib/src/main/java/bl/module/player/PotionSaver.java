package bl.module.player;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

import bl.mc.Reflect;
import bl.mc.Types;
import bl.mc.Worlds;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;

/**
 * Holds the client-side duration of active effects while the player stands
 * still, so the effect timer does not appear to run down while idling.
 *
 * <p>This is a client copy of the effect list; the server still owns the real
 * duration. Effects that the server removes disappear normally.</p>
 */
public final class PotionSaver extends Module {

    private final Setting onlyWhenStationary = setting(Setting.bool("Only when stationary", true));
    private final Setting allEffects = setting(Setting.bool("All effects", true));
    private final Setting effects = setting(Setting.text("Effects",
            "speed,strength,resistance,fire_resistance,regeneration,absorption,water_breathing,slow_falling",
            256, () -> !allEffects.getBool()));

    private final Map<Object, Integer> frozen = new IdentityHashMap<>();
    private double lastX = Double.NaN;
    private double lastZ = Double.NaN;

    public PotionSaver() {
        super("PotionSaver", Category.PLAYER);
    }

    /** Runs after the client has ticked and decremented the effect timers. */
    @Override
    protected boolean runsAfterVanillaTick() {
        return true;
    }

    @Override
    protected void onEnable() {
        frozen.clear();
        lastX = Double.NaN;
        lastZ = Double.NaN;
    }

    @Override
    protected void onDisable() {
        frozen.clear();
    }

    @Override
    protected void onTick() {
        Object player = Reflect.player();
        if (player == null) {
            frozen.clear();
            return;
        }
        boolean stationary = isStationary(player);
        if (onlyWhenStationary.getBool() && !stationary) {
            frozen.clear();
            return;
        }
        Object list = Reflect.call(player, "getStatusEffects");
        if (list == null) {
            list = Reflect.call(player, "getActiveEffects");
        }
        if (!(list instanceof Iterable<?> active)) {
            return;
        }
        Set<Object> present = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Object effect : active) {
            if (effect == null) {
                continue;
            }
            Object type = Reflect.call(effect, "getEffectType");
            if (type == null) {
                type = Reflect.getField(effect, "type");
            }
            Object key = type == null ? effect : type;
            if (!allEffects.getBool() && !wanted(type)) {
                continue;
            }
            Object duration = Reflect.call(effect, "getDuration");
            if (!(duration instanceof Number number)) {
                continue;
            }
            present.add(key);
            Integer saved = frozen.get(key);
            if (saved == null || number.intValue() > saved) {
                frozen.put(key, number.intValue());
            } else {
                Reflect.setField(effect, "duration", saved);
            }
        }
        // Forget effects the server removed or that are no longer selected, so
        // a later re-application starts from its real duration.
        frozen.keySet().retainAll(present);
    }

    private boolean isStationary(Object player) {
        double x = Worlds.coordinate(player, "getX", "x");
        double z = Worlds.coordinate(player, "getZ", "z");
        if (!Double.isFinite(x) || !Double.isFinite(z)) {
            return false;
        }
        boolean stationary;
        if (Double.isNaN(lastX) || Double.isNaN(lastZ)) {
            stationary = true;
        } else {
            double dx = x - lastX;
            double dz = z - lastZ;
            stationary = dx * dx + dz * dz < 0.0004;
        }
        lastX = x;
        lastZ = z;
        return stationary;
    }

    private boolean wanted(Object type) {
        if (type == null) {
            return false;
        }
        String id = effectId(type);
        if (id == null) {
            return true;
        }
        String shortId = id.startsWith("minecraft:") ? id.substring("minecraft:".length()) : id;
        for (String token : effects.getText().split(",")) {
            String wanted = token.trim().toLowerCase(java.util.Locale.ROOT);
            if (!wanted.isEmpty() && (shortId.equals(wanted) || shortId.contains(wanted))) {
                return true;
            }
        }
        return false;
    }

    private static String effectId(Object type) {
        Class<?> registries = Types.find("net/minecraft/core/registries/BuiltInRegistries");
        Object registry = registries == null ? null : Reflect.call(registries, "STATUS_EFFECT");
        Object id = registry == null ? null : Reflect.call(registry, "getId", type);
        return id == null ? null : id.toString().toLowerCase(java.util.Locale.ROOT);
    }
}
