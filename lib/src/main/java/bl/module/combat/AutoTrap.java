package bl.module.combat;

import java.util.ArrayList;
import java.util.List;

import bl.mc.Interactions;
import bl.mc.Reflect;
import bl.mc.Worlds;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;

/**
 * Builds a block cage around the nearest target. The mode chooses how complete
 * the cage is, and the block list is the palette taken from the hotbar.
 * Placements always click a real adjacent block face, so the packet has the
 * same shape as a manual placement.
 */
public final class AutoTrap extends Module {

    private record Placement(int x, int y, int z, String face) {
    }

    private final Setting mode = setting(Setting.enumeration("Mode", "Trap",
            List.of("Surround", "Trap", "Full", "Roof")));
    private final Setting blocks = setting(Setting.blocks("Blocks", "minecraft:obsidian"));
    private final Setting targetRange = setting(Setting.decimal("Target range", 6.0, 3.0, 12.0));
    private final Setting placeRange = setting(Setting.decimal("Place range", 4.5, 2.0, 6.0));
    private final Setting targetPlayers = setting(Setting.bool("Target players", true));
    private final Setting targetMobs = setting(Setting.bool("Target hostile mobs", false));
    private final Setting delay = setting(Setting.integer("Place delay", 1, 0, 10));
    private final Setting rotate = setting(Setting.bool("Rotate", true));
    private final Setting swing = setting(Setting.bool("Swing", true));

    private int cooldown;
    private int originalSlot = -1;

    public AutoTrap() {
        super("AutoTrap", Category.COMBAT);
    }

    @Override
    protected void onEnable() {
        cooldown = 0;
        originalSlot = -1;
    }

    @Override
    protected void onDisable() {
        int slot = originalSlot;
        originalSlot = -1;
        Object player = Reflect.player();
        if (slot >= 0 && player != null) {
            Interactions.selectSlot(player, slot);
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
        if (cooldown > 0) {
            cooldown--;
            return;
        }
        Object target = bestTarget(player);
        if (target == null) {
            return;
        }
        String[] table = blocks.getSelection().toArray(new String[0]);
        if (table.length == 0) {
            return;
        }
        for (int[] position : trapPositions(target)) {
            if (!valid(world, player, target, position)) {
                continue;
            }
            Placement placement = findPlacement(world, position[0], position[1], position[2]);
            if (placement == null
                    || Interactions.distanceToBlock(player, placement.x(), placement.y(), placement.z())
                            > placeRange.getDouble()) {
                continue;
            }
            int slot = Interactions.findHotbar(player, table);
            if (slot < 0) {
                return;
            }
            int current = Interactions.selectedSlot(player);
            if (current != slot) {
                if (originalSlot < 0) {
                    originalSlot = current;
                }
                Interactions.selectSlot(player, slot);
            }
            if (rotate.getBool()) {
                Interactions.lookAtBlock(player, placement.x(), placement.y(), placement.z());
                Interactions.syncLook(player);
            }
            boolean placed = Interactions.useOnBlock(player, gameMode,
                    placement.x(), placement.y(), placement.z(), placement.face());
            if (placed && swing.getBool()) {
                Worlds.swingMainHand(player);
            }
            cooldown = Math.max(placed ? delay.getInt() : 1, 0);
            return;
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

    private List<int[]> trapPositions(Object target) {
        int x = (int) Math.floor(Worlds.coordinate(target, "getX", "x"));
        int y = (int) Math.floor(Worlds.coordinate(target, "getY", "y"));
        int z = (int) Math.floor(Worlds.coordinate(target, "getZ", "z"));
        List<int[]> positions = new ArrayList<>();
        String selected = mode.getEnum();
        if (selected.equals("Roof")) {
            positions.add(new int[] { x, y + 2, z });
            return positions;
        }
        if (selected.equals("Surround")) {
            addSides(positions, x, y, z);
            return positions;
        }
        // Feet walls first: they are the support for the head walls, and the
        // head walls are the support for the roof.
        addSides(positions, x, y, z);
        addSides(positions, x, y + 1, z);
        if (selected.equals("Full")) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    positions.add(new int[] { x + dx, y + 2, z + dz });
                }
            }
        } else if (selected.equals("Trap")) {
            positions.add(new int[] { x, y + 2, z });
        }
        return positions;
    }

    private static void addSides(List<int[]> positions, int x, int y, int z) {
        positions.add(new int[] { x + 1, y, z });
        positions.add(new int[] { x - 1, y, z });
        positions.add(new int[] { x, y, z + 1 });
        positions.add(new int[] { x, y, z - 1 });
    }

    private boolean valid(Object world, Object player, Object target, int[] position) {
        int x = position[0];
        int y = position[1];
        int z = position[2];
        if (Interactions.distanceToBlock(player, x, y, z) > placeRange.getDouble()) {
            return false;
        }
        if (!Interactions.isAir(world, x, y, z)) {
            return false;
        }
        return !intersects(player, x, y, z) && !intersects(target, x, y, z);
    }

    private static boolean intersects(Object entity, int x, int y, int z) {
        Object box = Reflect.call(entity, "getBoundingBox");
        if (box == null) {
            return false;
        }
        double minX = number(box, "minX");
        double minY = number(box, "minY");
        double minZ = number(box, "minZ");
        double maxX = number(box, "maxX");
        double maxY = number(box, "maxY");
        double maxZ = number(box, "maxZ");
        if (!Double.isFinite(minX) || !Double.isFinite(minY) || !Double.isFinite(minZ)
                || !Double.isFinite(maxX) || !Double.isFinite(maxY) || !Double.isFinite(maxZ)) {
            return false;
        }
        return maxX > x && minX < x + 1.0
                && maxY > y && minY < y + 1.0
                && maxZ > z && minZ < z + 1.0;
    }

    private static double number(Object box, String field) {
        Object value = Reflect.getField(box, field);
        return value instanceof Number number ? number.doubleValue() : Double.NaN;
    }

    private static Placement findPlacement(Object world, int x, int y, int z) {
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
            if (Worlds.solid(world, nx + 0.5, ny + 0.5, nz + 0.5)) {
                return new Placement(nx, ny, nz, faces[index]);
            }
        }
        return null;
    }
}
