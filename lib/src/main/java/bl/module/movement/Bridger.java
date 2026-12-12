package bl.module.movement;

import bl.mc.Interactions;
import bl.mc.KeyHold;
import bl.mc.Packets;
import bl.mc.Reflect;
import bl.mc.Types;
import bl.mc.Worlds;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;

/**
 * Bridges forward while you walk: it places a block under the next step and
 * can hold sneak when the block ahead has no floor. The block comes from the
 * hotbar, and every placement clicks a real face of a solid neighbour.
 */
public final class Bridger extends Module {

    private record Placement(int clickX, int clickY, int clickZ, String face,
            double hitX, double hitY, double hitZ) {
    }

    private final Setting delay = setting(Setting.integer("Delay", 50, 0, 500));
    private final Setting rotate = setting(Setting.bool("Rotate", true));
    private final Setting swing = setting(Setting.bool("Swing", true));
    private final Setting switchBlocks = setting(Setting.bool("Switch to blocks", true));
    private final Setting onlyMoving = setting(Setting.bool("Only while moving", true));
    private final Setting edgeSneak = setting(Setting.bool("Edge sneak", true));

    private final KeyHold sneak = new KeyHold("keyShift", "sneakKey");

    private long lastPlace;
    private long restoreAt;
    private float restoreYaw;
    private float restorePitch;

    public Bridger() {
        super("Bridger", Category.MOVEMENT, true);
    }

    @Override
    protected void onDisable() {
        if (restoreAt != 0) {
            Reflect.applyRotation(restoreYaw, restorePitch);
        }
        restoreAt = 0;
        sneak.release();
    }

    @Override
    protected void onTick() {
        long now = System.currentTimeMillis();
        restoreRotation(now);
        Object player = Reflect.player();
        Object world = Reflect.world();
        Object gameMode = Interactions.gameMode();
        Object minecraft = Reflect.instance();
        if (player == null || world == null || gameMode == null || minecraft == null) {
            sneak.release();
            return;
        }
        if (Reflect.fieldOfType(minecraft, "net/minecraft/client/gui/screens/Screen") != null) {
            sneak.release();
            return;
        }
        int feetX = (int) Math.floor(Worlds.coordinate(player, "getX", "x"));
        int feetY = (int) Math.floor(Worlds.coordinate(player, "getY", "y"));
        int feetZ = (int) Math.floor(Worlds.coordinate(player, "getZ", "z"));
        double yaw = Math.toRadians(Reflect.yaw());
        double forwardX = -Math.sin(yaw);
        double forwardZ = Math.cos(yaw);
        int aheadX = (int) Math.floor(Worlds.coordinate(player, "getX", "x") + forwardX * 1.2);
        int aheadZ = (int) Math.floor(Worlds.coordinate(player, "getZ", "z") + forwardZ * 1.2);
        boolean aheadFloor = Worlds.solid(world, aheadX + 0.5, feetY - 0.5, aheadZ + 0.5);
        boolean currentFloor = Worlds.solid(world, feetX + 0.5, feetY - 0.5, feetZ + 0.5);
        if (edgeSneak.getBool() && Worlds.onGround(player) && currentFloor && !aheadFloor) {
            sneak.set(true);
        } else {
            sneak.release();
        }
        if (!Worlds.onGround(player) || !currentFloor) {
            return;
        }
        boolean atEdge = !aheadFloor;
        if (onlyMoving.getBool() && !atEdge && !moving(player)) {
            return;
        }
        if (now - lastPlace < Math.max(10, delay.getInt())) {
            return;
        }
        if (!Interactions.isAir(world, aheadX, feetY, aheadZ)) {
            return;
        }
        int targetX = aheadX;
        int targetZ = aheadZ;
        int targetY = feetY - 1;
        if (!Interactions.isAir(world, targetX, targetY, targetZ)
                || !Interactions.isAir(world, targetX, targetY + 1, targetZ)) {
            return;
        }
        if (Interactions.eyeDistanceToBlock(player, targetX, targetY, targetZ) > 4.4) {
            return;
        }
        Placement placement = findPlacement(world, targetX, targetY, targetZ);
        if (placement == null) {
            return;
        }
        int slot = selectBlock(player);
        if (slot < 0) {
            return;
        }
        if (Interactions.selectedSlot(player) != slot) {
            if (!Interactions.selectSlot(player, slot)) {
                return;
            }
        }
        if (rotate.getBool()) {
            face(player, placement);
            Packets.send(Packets.fullMove(player));
        }
        if (!Interactions.useOnBlock(player, gameMode,
                placement.clickX(), placement.clickY(), placement.clickZ(), placement.face())) {
            return;
        }
        if (swing.getBool()) {
            Worlds.swingMainHand(player);
        }
        lastPlace = now;
        if (rotate.getBool()) {
            restoreAt = now + 90;
        }
    }

    private void restoreRotation(long now) {
        if (restoreAt == 0 || now < restoreAt) {
            return;
        }
        restoreAt = 0;
        Reflect.applyRotation(restoreYaw, restorePitch);
    }

    private void face(Object player, Placement placement) {
        double eyeY = Interactions.eyeY(player);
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

    private static boolean moving(Object player) {
        Object velocity = Reflect.call(player, "getVelocity");
        if (velocity == null) {
            velocity = Reflect.call(player, "getDeltaMovement");
        }
        if (velocity == null) {
            return false;
        }
        double x = component(velocity, "x");
        double z = component(velocity, "z");
        return x * x + z * z > 0.0004;
    }

    private static double component(Object vector, String axis) {
        Object value = Reflect.getField(vector, axis);
        if (!(value instanceof Number)) {
            value = Reflect.call(vector, axis);
        }
        return value instanceof Number number ? number.doubleValue() : 0.0;
    }

    /**
     * The clicked block and face. The hit point is the middle of the shared
     * face, so the rotation points where a player would aim.
     */
    private static Placement findPlacement(Object world, int targetX, int targetY, int targetZ) {
        int[][] neighbours = {
                { 0, -1, 0, 0, 1, 0 },
                { 0, 0, -1, 0, 0, 1 },
                { 0, 0, 1, 0, 0, -1 },
                { 1, 0, 0, -1, 0, 0 },
                { -1, 0, 0, 1, 0, 0 },
                { 0, 1, 0, 0, -1, 0 },
        };
        String[] faces = { "UP", "SOUTH", "NORTH", "WEST", "EAST", "DOWN" };
        for (int index = 0; index < neighbours.length; index++) {
            int[] offset = neighbours[index];
            int clickX = targetX + offset[0];
            int clickY = targetY + offset[1];
            int clickZ = targetZ + offset[2];
            if (!Worlds.solid(world, clickX + 0.5, clickY + 0.5, clickZ + 0.5)) {
                continue;
            }
            double hitX = clickX + 0.5 + offset[3] * 0.5;
            double hitY = clickY + 0.5 + offset[4] * 0.5;
            double hitZ = clickZ + 0.5 + offset[5] * 0.5;
            return new Placement(clickX, clickY, clickZ, faces[index], hitX, hitY, hitZ);
        }
        return null;
    }

    private int selectBlock(Object player) {
        int selected = Interactions.selectedSlot(player);
        if (isBlock(Interactions.hotbarStack(player, selected))) {
            return selected;
        }
        if (!switchBlocks.getBool()) {
            return -1;
        }
        for (int slot = 0; slot < 9; slot++) {
            if (isBlock(Interactions.hotbarStack(player, slot))) {
                return slot;
            }
        }
        return -1;
    }

    private static boolean isBlock(Object stack) {
        if (stack == null || Boolean.TRUE.equals(Reflect.call(stack, "isEmpty"))) {
            return false;
        }
        Object item = Reflect.call(stack, "getItem");
        if (item == null) {
            return false;
        }
        return Types.isInstanceOf(item, "net/minecraft/world/item/BlockItem")
                || Types.isInstanceOf(item, "net/minecraft/item/BlockItem")
                || item.getClass().getSimpleName().contains("BlockItem");
    }
}
