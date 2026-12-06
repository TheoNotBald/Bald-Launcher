package bl.module.combat;

import java.util.List;
import java.util.Random;

import bl.mc.Interactions;
import bl.mc.Reflect;
import bl.mc.Worlds;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;

/**
 * Automates the shield-stun double click.
 *
 * <p>Hitting a raised shield with an axe disables it; the follow-up hit in the
 * same window is the vanilla "stun" that adds vertical knockback. This module
 * keeps an axe selected for that follow-up and can drop a cobweb under the
 * target once the launch is over.</p>
 */
public final class AutoStun extends Module {

    public static AutoStun INSTANCE;

    private final Setting onlyBlocking = setting(Setting.bool("Only blocking targets", true));
    private final Setting onlyPlayers = setting(Setting.bool("Only players", true));
    private final Setting autoAxe = setting(Setting.bool("Auto swap to axe", true));
    private final Setting secondHitDelay = setting(Setting.integer("Second hit delay", 1, 0, 4));
    private final Setting chance = setting(Setting.integer("Chance", 100, 1, 100));
    private final Setting restoreDelay = setting(Setting.integer("Restore slot delay", 6, 0, 20));
    private final Setting placeWeb = setting(Setting.bool("Place web after stun", false));
    private final Setting webDelay = setting(Setting.integer("Web delay", 1, 0, 20,
            () -> placeWeb.getBool()));

    private final Random random = new Random();

    private Object pendingTarget;
    private Object pendingPlayer;
    private int pendingTicks = -1;
    private boolean awaitingFirstHit;
    private int restoreTicks = -1;
    private int webTicks = -1;
    private int webX;
    private int webY;
    private int webZ;
    private int originalSlot = -1;
    private Object webTarget;

    public AutoStun() {
        super("AutoStun", Category.COMBAT);
        INSTANCE = this;
    }

    public void beforeAttack(Object player, Object target) {
        if (!enabled || player == null || target == null || pendingTarget != null) {
            return;
        }
        if (onlyPlayers.getBool() && !Worlds.isPlayer(target)) {
            return;
        }
        if (onlyBlocking.getBool() && !Interactions.isBlocking(target)) {
            return;
        }
        if (chance.getInt() < 100 && random.nextInt(100) >= chance.getInt()) {
            return;
        }
        int axe = Interactions.findHotbarSuffix(player, "_axe");
        if (axe < 0) {
            return;
        }
        if (!autoAxe.getBool()) {
            String held = Interactions.heldItemId(player);
            if (held == null || !held.endsWith("_axe")) {
                return;
            }
        }
        int current = Interactions.selectedSlot(player);
        if (autoAxe.getBool() && current != axe) {
            if (!Interactions.selectSlot(player, axe)) {
                return;
            }
            originalSlot = current;
        }
        pendingTarget = target;
        pendingPlayer = player;
        pendingTicks = secondHitDelay.getInt();
        awaitingFirstHit = true;
        if (placeWeb.getBool()) {
            webTarget = target;
        }
    }

    /** With a zero delay the follow-up is sent in the same tick as the first hit. */
    public void afterAttack(Object player) {
        if (pendingTarget == null) {
            return;
        }
        awaitingFirstHit = false;
        if (pendingTicks == 0) {
            performSecondHit();
        }
    }

    @Override
    protected void onTick() {
        if (pendingTarget != null && !awaitingFirstHit && --pendingTicks <= 0) {
            performSecondHit();
        }
        if (restoreTicks >= 0 && --restoreTicks < 0) {
            restoreSlot();
        }
        if (webTicks > 0 && --webTicks == 0) {
            placeWebUnderTarget();
        }
    }

    private void performSecondHit() {
        Object player = pendingPlayer == null ? Reflect.player() : pendingPlayer;
        Object target = pendingTarget;
        pendingTarget = null;
        pendingPlayer = null;
        pendingTicks = -1;
        awaitingFirstHit = false;
        if (player == null || target == null || !Worlds.alive(target)) {
            restoreTicks = 0;
            return;
        }
        Interactions.attack(player, target, Interactions.gameMode());
        Worlds.swingMainHand(player);
        restoreTicks = restoreDelay.getInt();
        if (placeWeb.getBool()) {
            webTicks = Math.max(1, webDelay.getInt());
        }
    }

    @Override
    protected void onDisable() {
        restoreSlot();
        pendingTarget = null;
        pendingPlayer = null;
        pendingTicks = -1;
        awaitingFirstHit = false;
        webTicks = -1;
        webTarget = null;
    }

    private void placeWebUnderTarget() {
        Object player = Reflect.player();
        Object world = Reflect.world();
        if (player == null || world == null) {
            return;
        }
        Object target = webTarget;
        if (target != null && Worlds.alive(target)) {
            webX = (int) Math.floor(Worlds.coordinate(target, "getX", "x"));
            webY = (int) Math.floor(Worlds.coordinate(target, "getY", "y"));
            webZ = (int) Math.floor(Worlds.coordinate(target, "getZ", "z"));
        }
        webTarget = null;
        if (!Interactions.isAir(world, webX, webY, webZ)
                || !Worlds.solid(world, webX + 0.5, webY - 0.5, webZ + 0.5)) {
            return;
        }
        int slot = Interactions.findHotbar(player, "minecraft:cobweb");
        if (slot < 0) {
            return;
        }
        int previous = Interactions.selectedSlot(player);
        float yaw = Reflect.yaw();
        float pitch = Reflect.pitch();
        Interactions.selectSlot(player, slot);
        Interactions.lookAt(player, webX + 0.5, webY + 0.5, webZ + 0.5);
        Interactions.syncLook(player);
        Interactions.useOnBlock(player, Interactions.gameMode(), webX, webY - 1, webZ, "UP");
        Interactions.selectSlot(player, previous);
        Reflect.applyRotation(yaw, pitch);
        Interactions.syncLook(player);
    }

    private void restoreSlot() {
        int slot = originalSlot;
        originalSlot = -1;
        restoreTicks = -1;
        Object player = Reflect.player();
        if (slot >= 0 && player != null) {
            Interactions.selectSlot(player, slot);
        }
    }
}
