package bl.module.player;

import bl.mc.Packets;
import bl.mc.Reflect;
import bl.mc.Types;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;

/**
 * Accelerates consumables with the legacy FastUse technique: while the client
 * is using a food item, send several full movement packets, then release the
 * item. Old servers tick item use per received movement packet; modern servers
 * and anticheats may ignore or flag the extra packets.
 */
public final class FastEat extends Module {

    private final Setting speed = setting(Setting.integer("Speed", 20, 1, 35));
    private final Setting ticks = setting(Setting.integer("Ticks before release", 5, 0, 20));
    private int useTicks;

    public FastEat() {
        super("FastEat", Category.PLAYER, true);
    }

    @Override
    protected void onTick() {
        Object player = Reflect.player();
        if (player == null) {
            useTicks = 0;
            return;
        }
        if (!Boolean.TRUE.equals(Reflect.call(player, "isUsingItem"))) {
            useTicks = 0;
            return;
        }
        Object stack = Reflect.call(player, "getActiveItem");
        if (stack == null) {
            stack = Reflect.call(player, "getMainHandStack");
        }
        if (!isFood(stack)) {
            useTicks = 0;
            return;
        }
        if (useTicks++ < ticks.getInt()) {
            return;
        }
        useTicks = 0;
        for (int index = 0; index < speed.getInt(); index++) {
            Object packet = Packets.fullMove(player);
            if (packet != null) {
                Packets.send(packet);
            }
        }
        if (!Reflect.invoke(player, "releaseUsingItem")) {
            Reflect.invoke(player, "stopUsingItem");
        }
    }

    @Override
    protected void onDisable() {
        useTicks = 0;
    }

    private static boolean isFood(Object stack) {
        Class<?> components = Types.find("net/minecraft/core/component/DataComponents");
        Object food = components == null ? null : Reflect.call(components, "FOOD");
        if (stack == null || food == null) {
            return false;
        }
        return Reflect.call(stack, "get", food) != null;
    }
}
