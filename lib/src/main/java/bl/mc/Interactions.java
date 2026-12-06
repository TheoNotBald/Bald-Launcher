package bl.mc;

import java.lang.reflect.Constructor;
import java.util.Locale;

import bl.render.IconCatalog;

/**
 * Small reflection layer over the interactions every combat/utility module
 * needs: hotbar selection, block hit construction, use-on-block, attacks and
 * item ids. Keeping it here means a module never has to guess a packet or
 * inventory shape on its own.
 */
public final class Interactions {

    private Interactions() {
    }

    public static Object gameMode() {
        Object minecraft = Reflect.instance();
        return minecraft == null ? null
                : Reflect.fieldOfType(minecraft,
                        "net/minecraft/client/multiplayer/MultiPlayerGameMode");
    }

    public static Object hand() {
        Class<?> hands = Types.find("net/minecraft/world/InteractionHand");
        return hands == null ? null : Reflect.call(hands, "MAIN_HAND");
    }

    public static Object direction(String name) {
        Class<?> type = Types.find("net/minecraft/core/Direction");
        return type == null ? null : Reflect.call(type, name);
    }

    public static Object blockPos(int x, int y, int z) {
        Class<?> type = Types.find("net/minecraft/core/BlockPos");
        if (type == null) {
            return null;
        }
        try {
            Constructor<?> constructor = type.getConstructor(int.class, int.class, int.class);
            constructor.setAccessible(true);
            return constructor.newInstance(x, y, z);
        } catch (ReflectiveOperationException error) {
            return Reflect.call(type, "containing", (double) x, (double) y, (double) z);
        }
    }

    public static Object vector(double x, double y, double z) {
        Class<?> type = Types.find("net/minecraft/world/phys/Vec3");
        if (type == null) {
            return null;
        }
        try {
            Constructor<?> constructor = type.getConstructor(double.class, double.class, double.class);
            constructor.setAccessible(true);
            return constructor.newInstance(x, y, z);
        } catch (ReflectiveOperationException error) {
            return null;
        }
    }

    public static Object blockHit(int x, int y, int z, String face,
            double hitX, double hitY, double hitZ) {
        Class<?> hitType = Types.find("net/minecraft/world/phys/BlockHitResult");
        if (hitType == null) {
            return null;
        }
        Object point = vector(hitX, hitY, hitZ);
        Object direction = direction(face);
        Object pos = blockPos(x, y, z);
        Class<?> pointType = Types.find("net/minecraft/world/phys/Vec3");
        Class<?> directionType = Types.find("net/minecraft/core/Direction");
        Class<?> posType = Types.find("net/minecraft/core/BlockPos");
        if (point == null || direction == null || pos == null
                || pointType == null || directionType == null || posType == null) {
            return null;
        }
        try {
            Constructor<?> constructor = hitType.getConstructor(
                    pointType, directionType, posType, boolean.class);
            constructor.setAccessible(true);
            return constructor.newInstance(point, direction, pos, false);
        } catch (ReflectiveOperationException error) {
            for (Constructor<?> constructor : hitType.getConstructors()) {
                if (constructor.getParameterCount() != 4) {
                    continue;
                }
                try {
                    return constructor.newInstance(point, direction, pos, false);
                } catch (ReflectiveOperationException ignored) {
                    // Try the next four-argument shape.
                }
            }
        }
        return null;
    }

    /** Places/uses the held item on a specific face of a block. */
    public static boolean useOnBlock(Object player, Object gameMode,
            int x, int y, int z, String face) {
        double hitX = x + 0.5;
        double hitY = y + 0.5;
        double hitZ = z + 0.5;
        switch (face) {
            case "UP" -> hitY = y + 1.0;
            case "DOWN" -> hitY = y;
            case "NORTH" -> hitZ = z;
            case "SOUTH" -> hitZ = z + 1.0;
            case "WEST" -> hitX = x;
            case "EAST" -> hitX = x + 1.0;
            default -> {
            }
        }
        Object hit = blockHit(x, y, z, face, hitX, hitY, hitZ);
        Object hand = hand();
        if (hit == null || hand == null || gameMode == null || player == null) {
            return false;
        }
        return Reflect.invoke(gameMode, "useItemOn", player, hand, hit)
                || Reflect.invoke(gameMode, "interactBlock", player, hand, hit);
    }

    public static int selectedSlot(Object player) {
        Object inventory = Reflect.call(player, "getInventory");
        Object value = Reflect.call(inventory, "getSelectedSlot");
        if (!(value instanceof Number)) {
            value = Reflect.getField(inventory, "selectedSlot");
        }
        return value instanceof Number number ? number.intValue() : 0;
    }

    public static Object hotbarStack(Object player, int slot) {
        Object inventory = Reflect.call(player, "getInventory");
        return inventory == null ? null : Reflect.call(inventory, "getStack", slot);
    }

    /**
     * Switches the client hotbar slot and announces it immediately. The server
     * reads the swap from its own packet stream, so a module that attacks in the
     * same tick must send the held-slot packet before the attack packet.
     */
    public static boolean selectSlot(Object player, int slot) {
        if (player == null || slot < 0 || slot > 8) {
            return false;
        }
        Object inventory = Reflect.call(player, "getInventory");
        if (inventory == null) {
            return false;
        }
        boolean changed = Reflect.invoke(inventory, "setSelectedSlot", slot)
                || Reflect.setFieldAny(inventory, slot, "selectedSlot", "selected");
        Packets.send(Packets.heldSlot(slot));
        return changed;
    }

    public static String itemId(Object stack) {
        if (stack == null) {
            return null;
        }
        Object item = Reflect.call(stack, "getItem");
        if (item == null) {
            item = stack;
        }
        return IconCatalog.idOf(IconCatalog.ITEM, item);
    }

    public static String heldItemId(Object player) {
        return itemId(hotbarStack(player, selectedSlot(player)));
    }

    public static int findHotbar(Object player, String... ids) {
        if (player == null || ids == null) {
            return -1;
        }
        for (int slot = 0; slot < 9; slot++) {
            String id = itemId(hotbarStack(player, slot));
            if (id == null) {
                continue;
            }
            for (String wanted : ids) {
                if (id.equals(wanted) || id.endsWith(":" + wanted)) {
                    return slot;
                }
            }
        }
        return -1;
    }

    public static int findHotbarSuffix(Object player, String... suffixes) {
        if (player == null || suffixes == null) {
            return -1;
        }
        for (int slot = 0; slot < 9; slot++) {
            String id = itemId(hotbarStack(player, slot));
            if (id == null) {
                continue;
            }
            for (String suffix : suffixes) {
                if (id.endsWith(suffix)) {
                    return slot;
                }
            }
        }
        return -1;
    }

    public static int firstEmptyHotbar(Object player) {
        if (player == null) {
            return -1;
        }
        for (int slot = 0; slot < 9; slot++) {
            Object stack = hotbarStack(player, slot);
            Object empty = stack == null ? Boolean.TRUE : Reflect.call(stack, "isEmpty");
            if (Boolean.TRUE.equals(empty)) {
                return slot;
            }
        }
        return -1;
    }

    public static boolean isBlocking(Object entity) {
        if (entity == null) {
            return false;
        }
        Object blocking = Reflect.call(entity, "isBlocking");
        return blocking instanceof Boolean value && value;
    }

    public static Object crosshair() {
        Object minecraft = Reflect.instance();
        return minecraft == null ? null
                : Reflect.getFieldAny(minecraft, "crosshairTarget", "hitResult");
    }

    public static boolean isEntityHit(Object hit) {
        if (hit == null) {
            return false;
        }
        String type = String.valueOf(Reflect.call(hit, "getType"));
        return type.endsWith("ENTITY");
    }

    public static Object crosshairEntity() {
        Object hit = crosshair();
        return isEntityHit(hit) ? Reflect.call(hit, "getEntity") : null;
    }

    public static double eyeY(Object entity) {
        Object value = Reflect.call(entity, "getEyeY");
        return value instanceof Number number ? number.doubleValue()
                : Worlds.coordinate(entity, "getY", "y") + 1.62;
    }

    public static float[] anglesTo(Object from, double x, double y, double z) {
        double dx = x - Worlds.coordinate(from, "getX", "x");
        double dy = y - eyeY(from);
        double dz = z - Worlds.coordinate(from, "getZ", "z");
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, horizontal));
        return new float[] { yaw, Math.max(-90.0f, Math.min(90.0f, pitch)) };
    }

    public static void lookAt(Object player, double x, double y, double z) {
        float[] angles = anglesTo(player, x, y, z);
        Reflect.applyRotation(angles[0], angles[1]);
    }

    public static void lookAtBlock(Object player, int x, int y, int z) {
        lookAt(player, x + 0.5, y + 0.5, z + 0.5);
    }

    public static void lookAtEntity(Object player, Object entity) {
        lookAt(player, Worlds.coordinate(entity, "getX", "x"),
                Worlds.coordinate(entity, "getY", "y") + 0.9,
                Worlds.coordinate(entity, "getZ", "z"));
    }

    public static void syncLook(Object player) {
        Packets.send(Packets.fullMove(player));
    }

    public static boolean attack(Object player, Object target, Object gameMode) {
        if (gameMode == null || player == null || target == null) {
            return false;
        }
        if (Reflect.invoke(gameMode, "bald$originalAttack", player, target)) {
            return true;
        }
        // Runtime without the patched entry point: fall back to the normal one.
        return Reflect.invoke(gameMode, "attack", player, target);
    }

    public static String blockId(Object world, int x, int y, int z) {
        Object state = Worlds.blockState(world, x + 0.5, y + 0.5, z + 0.5);
        Object block = state == null ? null : Reflect.call(state, "getBlock");
        return block == null ? null : IconCatalog.idOf(IconCatalog.BLOCK, block);
    }

    public static boolean isAir(Object world, int x, int y, int z) {
        Object state = Worlds.blockState(world, x + 0.5, y + 0.5, z + 0.5);
        return state != null && Boolean.TRUE.equals(Reflect.call(state, "isAir"));
    }

    public static boolean isCobweb(Object world, int x, int y, int z) {
        return Worlds.cobweb(world, x + 0.5, y + 0.5, z + 0.5);
    }

    public static double distance(Object from, double x, double y, double z) {
        double dx = Worlds.coordinate(from, "getX", "x") - x;
        double dy = Worlds.coordinate(from, "getY", "y") - y;
        double dz = Worlds.coordinate(from, "getZ", "z") - z;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    public static double distanceToBlock(Object from, int x, int y, int z) {
        return distance(from, x + 0.5, y + 0.5, z + 0.5);
    }

    public static String dimension(Object world) {
        Object key = world == null ? null : Reflect.call(world, "getRegistryKey");
        Object value = key == null ? null : Reflect.call(key, "getValue");
        if (value == null) {
            value = key;
        }
        return value == null ? "" : value.toString().toLowerCase(Locale.ROOT);
    }
}
