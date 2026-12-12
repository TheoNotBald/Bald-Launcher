package bl.module.combat;

import bl.mc.Interactions;
import bl.mc.Reflect;
import bl.mc.Types;
import bl.mc.Worlds;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;

/**
 * Attacks end crystals the moment they are in reach.
 *
 * <p>It does not touch the local right-click delay anymore. That delay is the
 * block-placement cooldown; clearing it every tick made normal block placement
 * look like fast place while crystal aura was on. Crystal placement itself goes
 * through the game-mode use call and never needs that delay cleared.</p>
 */
public final class CrystalOptimizer extends Module {

    private static final String CRYSTAL = "net/minecraft/entity/decoration/EndCrystalEntity";

    private final Setting range = setting(Setting.decimal("Range", 4.5, 2.0, 6.0));
    private final Setting cps = setting(Setting.integer("CPS", 20, 1, 20));
    private final Setting rotate = setting(Setting.bool("Rotate", true));

    private long nextAttack;

    public CrystalOptimizer() {
        super("CrystalOptimizer", Category.COMBAT);
    }

    @Override
    protected void onEnable() {
        nextAttack = 0L;
    }

    @Override
    protected void onTick() {
        Object minecraft = Reflect.instance();
        Object player = Reflect.player();
        Object gameMode = Interactions.gameMode();
        if (minecraft == null || player == null || gameMode == null) {
            return;
        }
        if (Reflect.fieldOfType(minecraft, "net/minecraft/client/gui/screens/Screen") != null) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now < nextAttack) {
            return;
        }
        Object best = null;
        double bestDistance = Double.MAX_VALUE;
        for (Object entity : Worlds.entitiesView()) {
            if (!Types.isInstanceOf(entity, CRYSTAL)) {
                continue;
            }
            double distance = Worlds.distance(player, entity);
            if (distance <= range.getDouble() && distance < bestDistance) {
                bestDistance = distance;
                best = entity;
            }
        }
        if (best == null) {
            return;
        }
        if (rotate.getBool()) {
            Interactions.lookAtEntity(player, best);
            Interactions.syncLook(player);
        }
        Interactions.attack(player, best, gameMode);
        Worlds.swingMainHand(player);
        nextAttack = now + Math.max(50L, 1000L / Math.max(1, cps.getInt()));
    }
}
