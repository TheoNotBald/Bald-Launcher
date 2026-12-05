package bl.module.movement;

import java.lang.reflect.Constructor;

import bl.mc.Packets;
import bl.mc.Reflect;
import bl.mc.Types;
import bl.mc.Worlds;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;

/**
 * Places a support block under the player while walking. The hit result points
 * at a real adjacent block face and the rotation is snapped to that face before
 * the interaction, which is the shape a legit placement has. Placement is
 * rate-limited to one per delay so a burst of packets never looks like scaffold
 * spam to a movement check.
 */
public final class Scaffold extends Module {

    private record Placement(int blockX, int blockY, int blockZ, String face,
            double hitX, double hitY, double hitZ) {
    }

    private final Setting delay = setting(Setting.integer("Delay", 50, 0, 500));
    private final Setting rotate = setting(Setting.bool("Rotate", true));
    private final Setting swing = setting(Setting.bool("Swing", true));

    private long lastPlace;
    private long restoreAt;
    private float restoreYaw;
    private float restorePitch;

    public Scaffold() {
        super("Scaffold", Category.MOVEMENT, true);
    }

    @Override
    protected void onTick() {
        long now = System.currentTimeMillis();
        restoreRotation(now);
        if (now - lastPlace < Math.max(10, delay.getInt())) {
            return;
        }
        Object player = Reflect.player();
        Object world = Reflect.world();
        Object minecraft = Reflect.instance();
        if (player == null || world == null || minecraft == null) {
            return;
        }
        int x = (int) Math.floor(Worlds.coordinate(player, "getX", "x"));
        int y = (int) Math.floor(Worlds.coordinate(player, "getY", "y")) - 1;
        int z = (int) Math.floor(Worlds.coordinate(player, "getZ", "z"));
        if (Worlds.solid(world, x + 0.5, y + 0.5, z + 0.5)) {
            return;
        }
        Placement placement = findPlacement(world, x, y, z);
        if (placement == null) {
            return;
        }
        int slot = selectBlock(player);
        if (slot < 0) {
            return;
        }
        // The server selects the item from its own hotbar slot, so announce the
        // switch before the interaction. Without this the client would render a
        // placement while the server still held whatever was in the old slot.
        Packets.send(Packets.heldSlot(slot));
        if (rotate.getBool()) {
            face(placement);
            Packets.send(Packets.fullMove(player));
        }
        Object gameMode = Reflect.getField(minecraft, "gameMode");
        Object hit = hitResult(placement);
        Object hand = hand();
        if (gameMode == null || hit == null || hand == null) {
            return;
        }
        // 1.21.11 names this useItemOn; interactBlock is the older Yarn name
        // and is kept as a fallback for versions that still use it.
        if (!Reflect.invoke(gameMode, "useItemOn", player, hand, hit)) {
            Reflect.invoke(gameMode, "interactBlock", player, hand, hit);
        }
        if (swing.getBool()) {
            Worlds.swingMainHand(player);
        }
        lastPlace = now;
        if (rotate.getBool()) {
            // Leave the server-visible rotation in place until the next tick's
            // movement packet carries it, then return to the player's view.
            restoreAt = now + 90;
        }
    }

    @Override
    protected void onDisable() {
        if (restoreAt != 0) {
            Reflect.applyRotation(restoreYaw, restorePitch);
        }
        restoreAt = 0;
    }

    private void restoreRotation(long now) {
        if (restoreAt == 0 || now < restoreAt) {
            return;
        }
        restoreAt = 0;
        Reflect.applyRotation(restoreYaw, restorePitch);
    }

    private void face(Placement placement) {
        Object player = Reflect.player();
        if (player == null) {
            return;
        }
        Object eye = Reflect.call(player, "getEyeY");
        double eyeY = eye instanceof Number number ? number.doubleValue()
                : Worlds.coordinate(player, "getY", "y") + 1.62;
        double dx = placement.hitX() - Worlds.coordinate(player, "getX", "x");
        double dy = placement.hitY() - eyeY;
        double dz = placement.hitZ() - Worlds.coordinate(player, "getZ", "z");
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
        if (restoreAt == 0) {
            restoreYaw = Reflect.yaw();
            restorePitch = Reflect.pitch();
        }
        Reflect.applyRotation(yaw, Math.max(-90.0f, Math.min(90.0f, pitch)));
    }

    private static Placement findPlacement(Object world, int x, int y, int z) {
        int[][] offsets = {
                { 0, -1, 0, 0, 1, 0 },
                { 0, 0, -1, 0, 0, 1 },
                { 0, 0, 1, 0, 0, -1 },
                { 1, 0, 0, -1, 0, 0 },
                { -1, 0, 0, 1, 0, 0 },
                { 0, 1, 0, 0, -1, 0 },
        };
        String[] faces = { "UP", "SOUTH", "NORTH", "WEST", "EAST", "DOWN" };
        for (int index = 0; index < offsets.length; index++) {
            int[] offset = offsets[index];
            int nx = x + offset[0];
            int ny = y + offset[1];
            int nz = z + offset[2];
            if (!Worlds.solid(world, nx + 0.5, ny + 0.5, nz + 0.5)) {
                continue;
            }
            return new Placement(nx, ny, nz, faces[index],
                    nx + 0.5 + offset[3] * 0.5,
                    ny + 0.5 + offset[4] * 0.5,
                    nz + 0.5 + offset[5] * 0.5);
        }
        return null;
    }

    private static int selectBlock(Object player) {
        Object inventory = Reflect.call(player, "getInventory");
        if (inventory == null) {
            return -1;
        }
        Object selectedValue = Reflect.getField(inventory, "selectedSlot");
        int selected = selectedValue instanceof Number number ? number.intValue() : 0;
        for (int slot = 0; slot < 9; slot++) {
            Object stack = Reflect.call(inventory, "getStack", slot);
            Object count = stack == null ? null : Reflect.call(stack, "getCount");
            if (!(count instanceof Number number) || number.intValue() <= 0) {
                continue;
            }
            Object item = Reflect.call(stack, "getItem");
            if (!Types.isInstanceOf(item, "net/minecraft/item/BlockItem")
                    && (item == null || !item.getClass().getSimpleName().contains("BlockItem"))) {
                continue;
            }
            if (slot != selected
                    && !Reflect.setFieldAny(inventory, slot, "selectedSlot", "selected")) {
                Reflect.invoke(inventory, "setSelectedSlot", slot);
            }
            return slot;
        }
        return -1;
    }

    private static Object hitResult(Placement placement) {
        Class<?> vecType = Types.find("net/minecraft/util/math/Vec3d");
        Class<?> directionType = Types.find("net/minecraft/util/math/Direction");
        Class<?> posType = Types.find("net/minecraft/util/math/BlockPos");
        Class<?> hitType = Types.find("net/minecraft/world/phys/BlockHitResult");
        if (hitType == null) {
            hitType = Types.find("net/minecraft/util/math/BlockHitResult");
        }
        if (vecType == null || directionType == null || posType == null || hitType == null) {
            return null;
        }
        try {
            Object vector = vecType.getConstructor(double.class, double.class, double.class)
                    .newInstance(placement.hitX(), placement.hitY(), placement.hitZ());
            Object direction = Reflect.call(directionType, placement.face());
            Object pos = blockPos(posType, placement.blockX(), placement.blockY(),
                    placement.blockZ());
            if (vector == null || direction == null || pos == null) {
                return null;
            }
            Constructor<?> constructor = hitType.getConstructor(vecType, directionType, posType,
                    boolean.class);
            constructor.setAccessible(true);
            return constructor.newInstance(vector, direction, pos, false);
        } catch (ReflectiveOperationException error) {
            bl.Bl.reportFailure("Scaffold block hit", error);
            return null;
        }
    }

    private static Object blockPos(Class<?> type, int x, int y, int z) {
        try {
            Constructor<?> constructor = type.getConstructor(int.class, int.class, int.class);
            constructor.setAccessible(true);
            return constructor.newInstance(x, y, z);
        } catch (ReflectiveOperationException error) {
            return Reflect.call(type, "containing", x, y, z);
        }
    }

    private static Object hand() {
        Class<?> hands = Types.find("net/minecraft/world/InteractionHand");
        return hands == null ? null : Reflect.call(hands, "MAIN_HAND");
    }
}
