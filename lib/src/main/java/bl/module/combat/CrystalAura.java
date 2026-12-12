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
import bl.module.player.InventoryActions;

/**
 * End-crystal aura.
 *
 * <p>Damage is estimated with the vanilla explosion formula: the crystal has
 * power 6 (a 12-block damage radius), the target's box is sampled for blast
 * exposure, and armor plus toughness reduce the raw damage. This replaces the
 * old linear approximation, which treated a point-blank crystal as only six
 * hearts and made every damage threshold meaningless.</p>
 *
 * <p>Vanilla only allows a crystal on obsidian or bedrock. When no such support
 * is near the target, the aura can place obsidian itself and put the crystal on
 * that block on a later tick.</p>
 */
public final class CrystalAura extends Module {

    private static final String CRYSTAL = "net/minecraft/entity/decoration/EndCrystalEntity";
    private static final String LIVING = "net/minecraft/world/entity/LivingEntity";
    private static final double POWER = 6.0;
    private static final double RADIUS = 12.0;

    private record ObsidianPlacement(int x, int y, int z,
            int clickX, int clickY, int clickZ, String face) {
    }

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
    private final Setting placeObsidian = setting(Setting.bool("Place obsidian", true));
    private final Setting refill = setting(Setting.bool("Refill from inventory", true));

    private int placeCooldown;
    private int breakCooldown;
    private int refillCooldown;
    private int originalSlot = -1;

    public CrystalAura() {
        super("CrystalAura", Category.COMBAT);
    }

    @Override
    protected void onEnable() {
        placeCooldown = 0;
        breakCooldown = 0;
        refillCooldown = 0;
        originalSlot = -1;
    }

    @Override
    protected void onDisable() {
        placeCooldown = 0;
        breakCooldown = 0;
        refillCooldown = 0;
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
        if (refillCooldown > 0) {
            refillCooldown--;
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
            if (placement != null) {
                if (placeCrystal(player, gameMode, placement[0], placement[1], placement[2])) {
                    placeCooldown = Math.max(0, placeDelay.getInt());
                }
                return;
            }
            if (placeObsidian.getBool()) {
                ObsidianPlacement support = bestObsidianPlacement(world, player, target);
                if (support != null && placeSupport(player, gameMode, support)) {
                    placeCooldown = Math.max(0, placeDelay.getInt());
                }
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

    /**
     * Looks for an air block next to the target where obsidian can be placed,
     * with room for a crystal on top of it. The spot must already touch a solid
     * block, because the placement packet has to click a real face.
     */
    private ObsidianPlacement bestObsidianPlacement(Object world, Object player, Object target) {
        int baseX = (int) Math.floor(Worlds.coordinate(target, "getX", "x"));
        int baseY = (int) Math.floor(Worlds.coordinate(target, "getY", "y"));
        int baseZ = (int) Math.floor(Worlds.coordinate(target, "getZ", "z"));
        List<double[]> existing = crystalPositions();
        ObsidianPlacement best = null;
        double bestDamage = 0.0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                for (int dy = -1; dy <= 1; dy++) {
                    int x = baseX + dx;
                    int y = baseY + dy;
                    int z = baseZ + dz;
                    if (!Interactions.isAir(world, x, y, z)
                            || !Interactions.isAir(world, x, y + 1, z)
                            || !Interactions.isAir(world, x, y + 2, z)) {
                        continue;
                    }
                    double crystalX = x + 0.5;
                    double crystalY = y + 1.0;
                    double crystalZ = z + 0.5;
                    if (Interactions.distance(player, crystalX, crystalY, crystalZ)
                            > placeRange.getDouble()) {
                        continue;
                    }
                    if (crystalNear(existing, crystalX, crystalY, crystalZ)) {
                        continue;
                    }
                    if (inside(target, crystalX, crystalY, crystalZ)
                            || inside(player, crystalX, crystalY, crystalZ)) {
                        continue;
                    }
                    double damage = damage(world, crystalX, crystalY, crystalZ, target);
                    if (damage < minDamage.getDouble() || damage <= bestDamage) {
                        continue;
                    }
                    if (!safeSelf(world, player, crystalX, crystalY, crystalZ)) {
                        continue;
                    }
                    ObsidianPlacement placement = findSupport(world, player, x, y, z);
                    if (placement == null) {
                        continue;
                    }
                    bestDamage = damage;
                    best = placement;
                }
            }
        }
        return best;
    }

    /** Finds a solid neighbour of an air spot to click for a placement there. */
    private ObsidianPlacement findSupport(Object world, Object player, int x, int y, int z) {
        int[][] neighbours = {
                { 0, -1, 0 },
                { 0, 1, 0 },
                { 0, 0, -1 },
                { 0, 0, 1 },
                { -1, 0, 0 },
                { 1, 0, 0 },
        };
        String[] faces = { "UP", "DOWN", "SOUTH", "NORTH", "EAST", "WEST" };
        for (int index = 0; index < neighbours.length; index++) {
            int[] offset = neighbours[index];
            int nx = x + offset[0];
            int ny = y + offset[1];
            int nz = z + offset[2];
            if (!Worlds.solid(world, nx + 0.5, ny + 0.5, nz + 0.5)) {
                continue;
            }
            if (Interactions.distanceToBlock(player, nx, ny, nz) > placeRange.getDouble() + 0.5) {
                continue;
            }
            return new ObsidianPlacement(x, y, z, nx, ny, nz, faces[index]);
        }
        return null;
    }

    private boolean placeCrystal(Object player, Object gameMode, int x, int y, int z) {
        int slot = Interactions.findHotbar(player, "minecraft:end_crystal");
        if (slot < 0) {
            // Move a stack into the hotbar and use it on the next attempt, after
            // the inventory prediction has landed.
            refillItem(player, "minecraft:end_crystal");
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

    private boolean placeSupport(Object player, Object gameMode, ObsidianPlacement placement) {
        int slot = Interactions.findHotbar(player, "minecraft:obsidian");
        if (slot < 0) {
            refillItem(player, "minecraft:obsidian");
            return false;
        }
        if (!autoSwitch.getBool() && Interactions.selectedSlot(player) != slot) {
            return false;
        }
        int current = Interactions.selectedSlot(player);
        if (current != slot) {
            if (originalSlot < 0) {
                originalSlot = current;
            }
            Interactions.selectSlot(player, slot);
        }
        if (rotate.getBool()) {
            Interactions.lookAt(player, placement.clickX() + 0.5,
                    placement.clickY() + 0.5, placement.clickZ() + 0.5);
            Interactions.syncLook(player);
        }
        boolean placed = Interactions.useOnBlock(player, gameMode,
                placement.clickX(), placement.clickY(), placement.clickZ(), placement.face());
        if (placed) {
            Worlds.swingMainHand(player);
        }
        return placed;
    }

    /** Moves a stack from the main inventory into a free hotbar slot. */
    private boolean refillItem(Object player, String id) {
        if (!refill.getBool() || refillCooldown > 0 || Interactions.screenOpen()) {
            return false;
        }
        Object inventory = Reflect.call(player, "getInventory");
        if (inventory == null) {
            return false;
        }
        int target = Interactions.firstEmptyHotbar(player);
        if (target < 0) {
            target = Interactions.selectedSlot(player);
        }
        for (int index = 9; index < 36; index++) {
            Object stack = Reflect.call(inventory, "getStack", index);
            if (stack == null || Boolean.TRUE.equals(Reflect.call(stack, "isEmpty"))
                    || !id.equals(Interactions.itemId(stack))) {
                continue;
            }
            if (!InventoryActions.click(player, index, target, "SWAP")) {
                return false;
            }
            refillCooldown = 3;
            return true;
        }
        return false;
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
