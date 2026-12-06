package bl.module.combat;

import java.util.ArrayList;
import java.util.List;

import bl.mc.Interactions;
import bl.mc.Reflect;
import bl.mc.Types;
import bl.mc.Worlds;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;

/**
 * End-crystal aura.
 *
 * <p>Damage is estimated with the vanilla explosion formula: the crystal has
 * power 6 (a 12-block damage radius), the target's box is sampled for blast
 * exposure, and armor plus toughness reduce the raw damage. This replaces the
 * old linear approximation, which treated a point-blank crystal as only six
 * hearts and made every damage threshold meaningless.</p>
 */
public final class CrystalAura extends Module {

    private static final String CRYSTAL = "net/minecraft/entity/decoration/EndCrystalEntity";
    private static final String LIVING = "net/minecraft/world/entity/LivingEntity";
    private static final double POWER = 6.0;
    private static final double RADIUS = 12.0;

    private final Setting targetRange = setting(Setting.decimal("Target range", 8.0, 3.0, 12.0));
    private final Setting placeRange = setting(Setting.decimal("Place range", 4.5, 2.0, 6.0));
    private final Setting breakRange = setting(Setting.decimal("Break range", 4.5, 2.0, 6.0));
    private final Setting minDamage = setting(Setting.decimal("Minimum damage", 6.0, 0.0, 100.0));
    private final Setting maxSelfDamage = setting(Setting.decimal("Maximum self damage", 12.0, 0.0, 100.0));
    private final Setting targetPlayers = setting(Setting.bool("Target players", true));
    private final Setting targetMobs = setting(Setting.bool("Target hostile mobs", false));
    private final Setting place = setting(Setting.bool("Place crystals", true));
    private final Setting detonate = setting(Setting.bool("Break crystals", true));
    private final Setting autoSwitch = setting(Setting.bool("Auto switch", true));
    private final Setting switchBack = setting(Setting.bool("Switch back", true));
    private final Setting rotate = setting(Setting.bool("Rotate", true));
    private final Setting prediction = setting(Setting.decimal("Prediction", 0.0, 0.0, 3.0));
    private final Setting placeDelay = setting(Setting.integer("Place delay", 2, 0, 10));
    private final Setting breakDelay = setting(Setting.integer("Break delay", 1, 0, 10));
    private final Setting lethalSafety = setting(Setting.bool("Lethal safety", true));
    private final Setting totemSafety = setting(Setting.bool("Allow with totem", true,
            () -> lethalSafety.getBool()));

    private int placeCooldown;
    private int breakCooldown;
    private int originalSlot = -1;

    public CrystalAura() {
        super("CrystalAura", Category.COMBAT);
    }

    @Override
    protected void onEnable() {
        placeCooldown = 0;
        breakCooldown = 0;
        originalSlot = -1;
    }

    @Override
    protected void onDisable() {
        placeCooldown = 0;
        breakCooldown = 0;
        int slot = originalSlot;
        originalSlot = -1;
        if (switchBack.getBool() && slot >= 0) {
            Object player = Reflect.player();
            if (player != null) {
                Interactions.selectSlot(player, slot);
            }
        }
    }

    @Override
    protected void onTick() {
        Object minecraft = Reflect.instance();
        Object player = Reflect.player();
        Object world = Reflect.world();
        Object gameMode = Interactions.gameMode();
        if (minecraft == null || player == null || world == null || gameMode == null) {
            return;
        }
        if (Reflect.fieldOfType(minecraft, "net/minecraft/client/gui/screens/Screen") != null) {
            return;
        }
        Object target = bestTarget(player);
        if (target == null) {
            return;
        }
        if (detonate.getBool() && breakCooldown-- <= 0) {
            Object crystal = bestCrystal(world, player, target);
            if (crystal != null) {
                if (rotate.getBool()) {
                    Interactions.lookAtEntity(player, crystal);
                    Interactions.syncLook(player);
                }
                Interactions.attack(player, crystal, gameMode);
                Worlds.swingMainHand(player);
                breakCooldown = Math.max(0, breakDelay.getInt());
                return;
            }
        }
        if (place.getBool() && placeCooldown-- <= 0) {
            int[] placement = bestPlacement(world, player, target);
            if (placement != null
                    && placeCrystal(player, gameMode, placement[0], placement[1], placement[2])) {
                placeCooldown = Math.max(0, placeDelay.getInt());
            }
        }
    }

    private Object bestTarget(Object player) {
        Object best = null;
        double bestDistance = Double.MAX_VALUE;
        for (Object entity : Worlds.entitiesView()) {
            if (entity == player || !Worlds.alive(entity) || Worlds.isSpectator(entity)) {
                continue;
            }
            boolean isPlayer = targetPlayers.getBool() && Worlds.isPlayer(entity);
            boolean isMob = targetMobs.getBool() && Worlds.isHostileMob(entity);
            if (!isPlayer && !isMob) {
                continue;
            }
            double distance = Worlds.distance(player, entity);
            if (!Double.isFinite(distance) || distance > targetRange.getDouble()) {
                continue;
            }
            if (distance < bestDistance) {
                bestDistance = distance;
                best = entity;
            }
        }
        return best;
    }

    private Object bestCrystal(Object world, Object player, Object target) {
        Object best = null;
        double bestDamage = 0.0;
        for (Object entity : Worlds.entitiesView()) {
            if (!Types.isInstanceOf(entity, CRYSTAL)) {
                continue;
            }
            double x = Worlds.coordinate(entity, "getX", "x");
            double y = Worlds.coordinate(entity, "getY", "y");
            double z = Worlds.coordinate(entity, "getZ", "z");
            if (Interactions.distance(player, x, y, z) > breakRange.getDouble()) {
                continue;
            }
            double damage = damage(world, x, y, z, target);
            if (damage < minDamage.getDouble() || damage <= bestDamage) {
                continue;
            }
            if (!safeSelf(world, player, x, y, z)) {
                continue;
            }
            bestDamage = damage;
            best = entity;
        }
        return best;
    }

    private int[] bestPlacement(Object world, Object player, Object target) {
        double tx = Worlds.coordinate(target, "getX", "x") + velocity(target, "x") * prediction.getDouble();
        double ty = Worlds.coordinate(target, "getY", "y");
        double tz = Worlds.coordinate(target, "getZ", "z") + velocity(target, "z") * prediction.getDouble();
        int baseX = (int) Math.floor(tx);
        int baseY = (int) Math.floor(ty);
        int baseZ = (int) Math.floor(tz);
        List<double[]> existing = crystalPositions();
        int[] best = null;
        double bestDamage = 0.0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dy = -1; dy <= 1; dy++) {
                    int supportX = baseX + dx;
                    int supportY = baseY + dy;
                    int supportZ = baseZ + dz;
                    String support = Interactions.blockId(world, supportX, supportY, supportZ);
                    if (!isSupport(support)) {
                        continue;
                    }
                    if (!Interactions.isAir(world, supportX, supportY + 1, supportZ)
                            || !Interactions.isAir(world, supportX, supportY + 2, supportZ)) {
                        continue;
                    }
                    double x = supportX + 0.5;
                    double y = supportY + 1.0;
                    double z = supportZ + 0.5;
                    if (Interactions.distance(player, x, y, z) > placeRange.getDouble()) {
                        continue;
                    }
                    if (crystalNear(existing, x, y, z)) {
                        continue;
                    }
                    if (inside(target, x, y, z) || inside(player, x, y, z)) {
                        continue;
                    }
                    double damage = damage(world, x, y, z, target);
                    if (damage < minDamage.getDouble() || damage <= bestDamage) {
                        continue;
                    }
                    if (!safeSelf(world, player, x, y, z)) {
                        continue;
                    }
                    bestDamage = damage;
                    best = new int[] { supportX, supportY, supportZ };
                }
            }
        }
        return best;
    }

    private boolean placeCrystal(Object player, Object gameMode, int x, int y, int z) {
        int slot = Interactions.findHotbar(player, "minecraft:end_crystal");
        if (slot < 0) {
            return false;
        }
        int current = Interactions.selectedSlot(player);
        if (current != slot) {
            if (!autoSwitch.getBool()) {
                return false;
            }
            if (originalSlot < 0) {
                originalSlot = current;
            }
            Interactions.selectSlot(player, slot);
        }
        if (rotate.getBool()) {
            Interactions.lookAt(player, x + 0.5, y + 1.0, z + 0.5);
            Interactions.syncLook(player);
        }
        boolean placed = Interactions.useOnBlock(player, gameMode, x, y, z, "UP");
        if (placed) {
            Worlds.swingMainHand(player);
        }
        return placed;
    }

    private boolean safeSelf(Object world, Object player, double x, double y, double z) {
        double self = damage(world, x, y, z, player);
        // A totem makes one bad trade survivable, so it also lifts the normal
        // self-damage cap. Without a totem the cap and the lethal check both
        // protect the player.
        boolean totem = totemSafety.getBool() && hasTotem(player);
        if (self > maxSelfDamage.getDouble() && !totem) {
            return false;
        }
        if (lethalSafety.getBool() && !totem) {
            double health = Worlds.health(player) + number(Reflect.call(player, "getAbsorptionAmount"), 0);
            if (self >= health) {
                return false;
            }
        }
        return true;
    }

    private static boolean hasTotem(Object player) {
        Object inventory = Reflect.call(player, "getInventory");
        Object offhand = inventory == null ? null : Reflect.call(inventory, "getStack", 40);
        if (isTotem(offhand)) {
            return true;
        }
        return Interactions.findHotbar(player, "minecraft:totem_of_undying") >= 0;
    }

    private static boolean isTotem(Object stack) {
        return stack != null && !Boolean.TRUE.equals(Reflect.call(stack, "isEmpty"))
                && "minecraft:totem_of_undying".equals(Interactions.itemId(stack));
    }

    private static boolean isSupport(String id) {
        return id != null && (id.endsWith(":obsidian") || id.endsWith(":crying_obsidian")
                || id.endsWith(":bedrock"));
    }

    private static List<double[]> crystalPositions() {
        List<double[]> positions = new ArrayList<>();
        for (Object entity : Worlds.entitiesView()) {
            if (!Types.isInstanceOf(entity, CRYSTAL)) {
                continue;
            }
            positions.add(new double[] {
                    Worlds.coordinate(entity, "getX", "x"),
                    Worlds.coordinate(entity, "getY", "y"),
                    Worlds.coordinate(entity, "getZ", "z")
            });
        }
        return positions;
    }

    private static boolean crystalNear(List<double[]> crystals, double x, double y, double z) {
        for (double[] position : crystals) {
            double dx = position[0] - x;
            double dy = position[1] - y;
            double dz = position[2] - z;
            if (dx * dx + dy * dy + dz * dz < 2.25) {
                return true;
            }
        }
        return false;
    }

    private static boolean inside(Object entity, double x, double y, double z) {
        Object box = Reflect.call(entity, "getBoundingBox");
        if (box == null) {
            return false;
        }
        double minX = number(Reflect.getField(box, "minX"), Double.NaN);
        double minY = number(Reflect.getField(box, "minY"), Double.NaN);
        double minZ = number(Reflect.getField(box, "minZ"), Double.NaN);
        double maxX = number(Reflect.getField(box, "maxX"), Double.NaN);
        double maxY = number(Reflect.getField(box, "maxY"), Double.NaN);
        double maxZ = number(Reflect.getField(box, "maxZ"), Double.NaN);
        if (!Double.isFinite(minX) || !Double.isFinite(minY) || !Double.isFinite(minZ)
                || !Double.isFinite(maxX) || !Double.isFinite(maxY) || !Double.isFinite(maxZ)) {
            return false;
        }
        return maxX > x - 0.5 && minX < x + 0.5
                && maxY > y && minY < y + 2.0
                && maxZ > z - 0.5 && minZ < z + 0.5;
    }

    private static double damage(Object world, double x, double y, double z, Object entity) {
        double entityX = Worlds.coordinate(entity, "getX", "x");
        double entityY = Worlds.coordinate(entity, "getY", "y");
        double entityZ = Worlds.coordinate(entity, "getZ", "z");
        double eyeY = Interactions.eyeY(entity);
        double dx = x - entityX;
        // Vanilla ExplosionBehavior measures the distance to the entity's
        // position (feet), not its eyes; only the exposure rays start at the eye.
        double dy = y - entityY;
        double dz = z - entityZ;
        double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (!Double.isFinite(distance) || distance >= RADIUS) {
            return 0.0;
        }
        double exposure = exposure(world, x, y, z, entityX, entityY, eyeY, entityZ, entity);
        if (exposure <= 0.0) {
            return 0.0;
        }
        double factor = (1.0 - distance / RADIUS) * exposure;
        double raw = (factor * factor + factor) / 2.0 * 7.0 * (POWER * 2.0) + 1.0;
        return reduceArmor(raw, entity);
    }

    /** Samples the eye, torso and feet; a clear sample is one third exposure. */
    private static double exposure(Object world, double x, double y, double z,
            double entityX, double entityY, double eyeY, double entityZ, Object entity) {
        double height = number(Reflect.call(entity, "getHeight"), 1.8);
        if (!Double.isFinite(height) || height <= 0.0) {
            height = 1.8;
        }
        int clear = 0;
        if (clearLine(world, x, y, z, entityX, eyeY, entityZ)) {
            clear++;
        }
        if (clearLine(world, x, y, z, entityX, entityY + height * 0.5, entityZ)) {
            clear++;
        }
        if (clearLine(world, x, y, z, entityX, entityY + 0.2, entityZ)) {
            clear++;
        }
        return clear / 3.0;
    }

    private static boolean clearLine(Object world, double x1, double y1, double z1,
            double x2, double y2, double z2) {
        double dx = x2 - x1;
        double dy = y2 - y1;
        double dz = z2 - z1;
        double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (!Double.isFinite(length) || length < 0.4) {
            return true;
        }
        int steps = (int) Math.ceil(length / 0.4);
        for (int index = 1; index < steps; index++) {
            double progress = (double) index / steps;
            if (Worlds.solid(world, x1 + dx * progress, y1 + dy * progress,
                    z1 + dz * progress)) {
                return false;
            }
        }
        return true;
    }

    private static double reduceArmor(double damage, Object entity) {
        if (!Types.isInstanceOf(entity, LIVING)) {
            return damage;
        }
        double armor = attribute(entity, "ARMOR");
        if (armor <= 0.0) {
            armor = number(Reflect.call(entity, "getArmor"), 0.0);
        }
        double toughness = attribute(entity, "ARMOR_TOUGHNESS");
        if (armor <= 0.0 && toughness <= 0.0) {
            return damage;
        }
        double factor = 2.0 + toughness / 4.0;
        double effective = Math.max(armor * 0.2, Math.min(20.0, armor - damage / factor));
        return damage * (1.0 - effective / 25.0);
    }

    private static double attribute(Object entity, String name) {
        Class<?> attributes = Types.find(
                "net/minecraft/world/entity/ai/attributes/EntityAttributes");
        if (attributes == null) {
            attributes = Types.find("net/minecraft/world/entity/attribute/EntityAttributes");
        }
        Object entry = attributes == null ? null : Reflect.call(attributes, name);
        if (entry == null) {
            return 0.0;
        }
        return number(Reflect.call(entity, "getAttributeValue", entry), 0.0);
    }

    private static double velocity(Object entity, String axis) {
        Object vector = Reflect.call(entity, "getVelocity");
        Object value = vector == null ? null : Reflect.getField(vector, axis);
        return number(value, 0.0);
    }

    private static double number(Object value, double fallback) {
        return value instanceof Number number && Double.isFinite(number.doubleValue())
                ? number.doubleValue()
                : fallback;
    }
}
