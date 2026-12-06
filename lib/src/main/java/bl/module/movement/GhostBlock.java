package bl.module.movement;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import bl.Bl;
import bl.event.events.SendPacketEvent;
import bl.mc.Interactions;
import bl.mc.Reflect;
import bl.mc.Types;
import bl.mc.Worlds;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;

/**
 * Turns a manual block placement into a client-side ghost block.
 *
 * <p>The vanilla client predicts the placement before sending the packet, so
 * the block is already in the local chunk when the outgoing packet arrives.
 * The packet is cancelled, one block is put back into the held stack and the
 * predicted block is removed after the configured hold time. The server never
 * sees the placement, which makes the block disappear for everyone else while
 * the client keeps it long enough to land on.</p>
 */
public final class GhostBlock extends Module {

    private record Ghost(long expiresAt, Object pos, Object block) {
    }

    private final Setting holdTime = setting(Setting.integer("Hold time (ms)", 300, 50, 2000));
    private final Setting onlyAirborne = setting(Setting.bool("Only while airborne", true));
    private final Setting onlyManual = setting(Setting.bool("Only manual place", true));

    private final List<Ghost> ghosts = new ArrayList<>();
    private Object trackedWorld;
    private static Object airState;

    public GhostBlock() {
        super("GhostBlock", Category.MOVEMENT);
        Bl.bus().subscribe(this, SendPacketEvent.class, this::onSendPacket);
    }

    @Override
    protected void onTick() {
        Object currentWorld = Reflect.world();
        if (currentWorld != trackedWorld) {
            // The old world is gone; only the new world may contain ghosts.
            ghosts.clear();
            trackedWorld = currentWorld;
        }
        if (ghosts.isEmpty()) {
            return;
        }
        Object world = currentWorld;
        Object player = Reflect.player();
        long now = System.currentTimeMillis();
        for (Iterator<Ghost> iterator = ghosts.iterator(); iterator.hasNext();) {
            Ghost ghost = iterator.next();
            if (now < ghost.expiresAt()) {
                continue;
            }
            iterator.remove();
            removeGhost(ghost, world, player);
        }
    }

    @Override
    protected void onDisable() {
        Object world = Reflect.world();
        Object player = Reflect.player();
        for (Ghost ghost : ghosts) {
            removeGhost(ghost, world, player);
        }
        ghosts.clear();
    }

    private void onSendPacket(SendPacketEvent event) {
        if (!enabled || event.cancelled) {
            return;
        }
        Object minecraft = Reflect.instance();
        Object player = Reflect.player();
        Object world = Reflect.world();
        if (minecraft == null || player == null || world == null) {
            return;
        }
        if (onlyManual.getBool() && !manualUse(minecraft)) {
            return;
        }
        if (onlyAirborne.getBool() && Worlds.onGround(player)) {
            return;
        }
        Object packet = event.packet;
        if (!Types.isInstanceOf(packet,
                "net/minecraft/network/packet/c2s/play/PlayerInteractBlockC2SPacket")) {
            return;
        }
        Object hand = Reflect.call(packet, "getHand");
        if (hand == null || !hand.toString().endsWith("MAIN_HAND")) {
            return;
        }
        Object hit = Reflect.call(packet, "getBlockHitResult");
        Object clicked = hit == null ? null : Reflect.call(hit, "getBlockPos");
        Object side = hit == null ? null : Reflect.call(hit, "getSide");
        if (clicked == null || !(side instanceof Enum<?> direction)) {
            return;
        }
        int x = integer(Reflect.call(clicked, "getX"));
        int y = integer(Reflect.call(clicked, "getY"));
        int z = integer(Reflect.call(clicked, "getZ"));
        int[] offset = directionOffset(direction.name());
        x += offset[0];
        y += offset[1];
        z += offset[2];
        Object pos = Interactions.blockPos(x, y, z);
        if (pos == null) {
            return;
        }

        Object state = Worlds.blockState(world, x + 0.5, y + 0.5, z + 0.5);
        Object placedBlock = state == null ? null : Reflect.call(state, "getBlock");
        Object stack = Interactions.hotbarStack(player, Interactions.selectedSlot(player));
        Object item = stack == null ? null : Reflect.call(stack, "getItem");
        // Beds, doors and tall plants place more than one block. Restricting
        // this to a plain BlockItem keeps the ghost a single block.
        Class<?> blockItem = Types.find("net/minecraft/item/BlockItem");
        if (blockItem == null || item == null || item.getClass() != blockItem) {
            return;
        }
        Object itemBlock = Reflect.call(item, "getBlock");
        if (placedBlock == null || itemBlock == null || placedBlock != itemBlock) {
            return;
        }
        if (!Boolean.TRUE.equals(Reflect.call(player, "isCreative"))) {
            Object count = Reflect.call(stack, "getCount");
            if (!(count instanceof Number number)) {
                return;
            }
            int restored = number.intValue() + 1;
            Object maximum = Reflect.call(stack, "getMaxCount");
            if (maximum instanceof Number limit && restored > limit.intValue()) {
                return;
            }
            // The prediction consumed one item. If it cannot be put back,
            // forward the packet instead of duplicating or losing the block.
            if (!Reflect.invoke(stack, "setCount", restored)) {
                return;
            }
        }
        trackedWorld = world;
        ghosts.add(new Ghost(System.currentTimeMillis() + holdTime.getInt(), pos, placedBlock));
        if (ghosts.size() > 32) {
            removeGhost(ghosts.remove(0), world, player);
        }
        event.cancel();
    }

    private static void removeGhost(Ghost ghost, Object world, Object player) {
        if (world == null) {
            return;
        }
        Object state = Reflect.call(world, "getBlockState", ghost.pos());
        Object block = state == null ? null : Reflect.call(state, "getBlock");
        if (block == null || block != ghost.block()) {
            return;
        }
        Object air = airState();
        if (air == null) {
            return;
        }
        if (!Reflect.invoke(world, "setBlockState", ghost.pos(), air, 3)) {
            Reflect.invoke(world, "setBlockState", ghost.pos(), air);
        }
        // The predicted placement lives in the pending-update map. addPendingUpdate
        // keeps the state already stored for an existing position, so update it
        // to air first; otherwise a later sequence acknowledgement would put the
        // ghost block back.
        Object pending = Reflect.call(world, "getPendingUpdateManager");
        if (pending != null && player != null) {
            Reflect.invoke(pending, "hasPendingUpdate", ghost.pos(), air);
            Reflect.invoke(pending, "addPendingUpdate", ghost.pos(), air, player);
        }
    }

    private static Object airState() {
        if (airState != null) {
            return airState;
        }
        Class<?> blocks = Types.find("net/minecraft/world/level/block/Blocks");
        if (blocks == null) {
            blocks = Types.find("net/minecraft/block/Blocks");
        }
        Object air = blocks == null ? null : Reflect.call(blocks, "AIR");
        Object state = air == null ? null : Reflect.call(air, "defaultBlockState");
        airState = state;
        return state;
    }

    private static boolean manualUse(Object minecraft) {
        Object options = Reflect.getField(minecraft, "options");
        Object useKey = options == null ? null
                : Reflect.getFieldAny(options, "useKey", "keyUse");
        return useKey != null && Boolean.TRUE.equals(Reflect.call(useKey, "isPressed"));
    }

    private static int integer(Object value) {
        return value instanceof Number number ? number.intValue() : 0;
    }

    private static int[] directionOffset(String name) {
        return switch (name) {
            case "DOWN" -> new int[] { 0, -1, 0 };
            case "UP" -> new int[] { 0, 1, 0 };
            case "NORTH" -> new int[] { 0, 0, -1 };
            case "SOUTH" -> new int[] { 0, 0, 1 };
            case "WEST" -> new int[] { -1, 0, 0 };
            case "EAST" -> new int[] { 1, 0, 0 };
            default -> new int[] { 0, 0, 0 };
        };
    }
}
