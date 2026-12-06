package bl.module.combat;

import bl.mc.Interactions;
import bl.mc.Reflect;
import bl.mc.Worlds;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;

/**
 * Respawn-anchor aura: place an anchor beside the target, charge it with
 * glowstone and detonate it. Anchors do not explode in the Nether, so the
 * module stays out of that dimension.
 */
public final class AnchorAura extends Module {

    private static final double ANCHOR_DAMAGE = 10.0;
    private static final double ANCHOR_RADIUS = 10.0;

    private final Setting targetRange = setting(Setting.decimal("Target range", 8.0, 3.0, 12.0));
    private final Setting placeRange = setting(Setting.decimal("Place range", 4.5, 2.0, 6.0));
    private final Setting interactRange = setting(Setting.decimal("Interact range", 4.5, 2.0, 6.0));
    private final Setting minDamage = setting(Setting.decimal("Minimum damage", 6.0, 0.0, 20.0));
    private final Setting maxSelfDamage = setting(Setting.decimal("Maximum self damage", 8.0, 0.0, 20.0));
    private final Setting targetPlayers = setting(Setting.bool("Target players", true));
    private final Setting targetMobs = setting(Setting.bool("Target hostile mobs", false));
    private final Setting rotate = setting(Setting.bool("Rotate", true));
    private final Setting onlyOutsideNether = setting(Setting.bool("Not in the Nether", true));
    private final Setting placeDelay = setting(Setting.integer("Place delay", 2, 0, 10));

    private int stage;
    private int delay;
    private int anchorX;
    private int anchorY;
    private int anchorZ;
    private int originalSlot = -1;

    public AnchorAura() {
        super("AnchorAura", Category.COMBAT);
        originalSlot = -1;
    }

    @Override
    protected void onEnable() {
        stage = 0;
        delay = 0;
        originalSlot = -1;
        Object player = Reflect.player();
        if (player != null) {
            originalSlot = Interactions.selectedSlot(player);
        }
    }

    @Override
    protected void onDisable() {
        restoreSlot();
        stage = 0;
        delay = 0;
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
        if (onlyOutsideNether.getBool() && Interactions.dimension(world).contains("nether")) {
            return;
        }
        if (delay > 0) {
            delay--;
            return;
        }
        if (stage == 1) {
            if (!isAnchor(world, anchorX, anchorY, anchorZ)) {
                stage = 0;
                return;
            }
            int glowstone = Interactions.findHotbar(player, "minecraft:glowstone");
            if (glowstone < 0) {
                stage = 0;
                return;
            }
            Interactions.selectSlot(player, glowstone);
            if (rotate.getBool()) {
                Interactions.lookAtBlock(player, anchorX, anchorY, anchorZ);
                Interactions.syncLook(player);
            }
            Interactions.useOnBlock(player, gameMode, anchorX, anchorY, anchorZ, "UP");
            stage = 2;
            delay = 1;
            return;
        }
        if (stage == 2) {
            if (!isAnchor(world, anchorX, anchorY, anchorZ)) {
                stage = 0;
                return;
            }
            int slot = detonationSlot(player);
            if (slot < 0) {
                stage = 0;
                return;
            }
            Interactions.selectSlot(player, slot);
            if (rotate.getBool()) {
                Interactions.lookAtBlock(player, anchorX, anchorY, anchorZ);
                Interactions.syncLook(player);
            }
            Interactions.useOnBlock(player, gameMode, anchorX, anchorY, anchorZ, "UP");
            Worlds.swingMainHand(player);
            stage = 0;
            delay = placeDelay.getInt();
            return;
        }
        Object target = bestTarget(player);
        if (target == null) {
            return;
        }
        int[] placement = bestPlacement(player, world, target);
        if (placement == null) {
            return;
        }
        int slot = Interactions.findHotbar(player, "minecraft:respawn_anchor");
        if (slot < 0) {
            return;
        }
        Interactions.selectSlot(player, slot);
        if (rotate.getBool()) {
            Interactions.lookAt(player, placement[0] + 0.5, placement[1] + 1.0,
                    placement[2] + 0.5);
            Interactions.syncLook(player);
        }
        if (Interactions.useOnBlock(player, gameMode, placement[0], placement[1],
                placement[2], "UP")) {
            anchorX = placement[0];
            anchorY = placement[1] + 1;
            anchorZ = placement[2];
            stage = 1;
            delay = 1;
            Worlds.swingMainHand(player);
        }
    }

    private Object bestTarget(Object player) {
        Object best = null;
        double bestDistance = Double.MAX_VALUE;
        for (Object entity : Worlds.entitiesView()) {
            if (entity == player || !Worlds.alive(entity)) {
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

    private int[] bestPlacement(Object player, Object world, Object target) {
        double targetX = Worlds.coordinate(target, "getX", "x");
        double targetY = Worlds.coordinate(target, "getY", "y");
        double targetZ = Worlds.coordinate(target, "getZ", "z");
        int range = (int) Math.ceil(placeRange.getDouble());
        int[] best = null;
        double bestDamage = 0.0;
        for (int dx = -range; dx <= range; dx++) {
            for (int dy = -2; dy <= 2; dy++) {
                for (int dz = -range; dz <= range; dz++) {
                    int x = (int) Math.floor(targetX) + dx;
                    int y = (int) Math.floor(targetY) + dy;
                    int z = (int) Math.floor(targetZ) + dz;
                    if (Interactions.distanceToBlock(player, x, y, z) > placeRange.getDouble()) {
                        continue;
                    }
                    if (!Worlds.solid(world, x + 0.5, y + 0.5, z + 0.5)
                            || !Interactions.isAir(world, x, y + 1, z)) {
                        continue;
                    }
                    double damage = damage(x + 0.5, y + 1.5, z + 0.5, target);
                    if (damage < minDamage.getDouble() || damage <= bestDamage) {
                        continue;
                    }
                    if (damage(x + 0.5, y + 1.5, z + 0.5, player) > maxSelfDamage.getDouble()) {
                        continue;
                    }
                    bestDamage = damage;
                    best = new int[] { x, y, z };
                }
            }
        }
        return best;
    }

    private int detonationSlot(Object player) {
        int empty = Interactions.firstEmptyHotbar(player);
        if (empty >= 0) {
            return empty;
        }
        int current = Interactions.selectedSlot(player);
        for (int slot = 0; slot < 9; slot++) {
            String id = Interactions.itemId(Interactions.hotbarStack(player, slot));
            if (id == null) {
                return slot;
            }
            if (!id.endsWith(":glowstone") && !id.endsWith(":respawn_anchor")) {
                return slot;
            }
        }
        return current;
    }

    private static boolean isAnchor(Object world, int x, int y, int z) {
        String id = Interactions.blockId(world, x, y, z);
        return id != null && id.endsWith(":respawn_anchor");
    }

    private static double damage(double x, double y, double z, Object entity) {
        double dx = x - Worlds.coordinate(entity, "getX", "x");
        double dy = y - (Worlds.coordinate(entity, "getY", "y") + 0.9);
        double dz = z - Worlds.coordinate(entity, "getZ", "z");
        double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (!Double.isFinite(distance) || distance >= ANCHOR_RADIUS) {
            return 0.0;
        }
        return ANCHOR_DAMAGE * (1.0 - distance / ANCHOR_RADIUS);
    }

    private void restoreSlot() {
        int slot = originalSlot;
        originalSlot = -1;
        Object player = Reflect.player();
        if (slot >= 0 && player != null) {
            Interactions.selectSlot(player, slot);
        }
    }
}
