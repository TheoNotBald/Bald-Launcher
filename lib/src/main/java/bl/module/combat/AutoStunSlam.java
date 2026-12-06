package bl.module.combat;

import java.util.Random;

import bl.mc.Interactions;
import bl.mc.Reflect;
import bl.mc.Worlds;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;

/**
 * Port of the Auto Stun Slam mod: while falling at a shielding target, hit once
 * with an axe and follow up with the mace after a human-looking delay.
 *
 * <p>The mace stage is skipped when the target is standing in a cobweb, because
 * the smash would waste the mace hit without launching them.</p>
 */
public final class AutoStunSlam extends Module {

    public static AutoStunSlam INSTANCE;

    private final Setting minFall = setting(Setting.decimal("Minimum fall", 1.5, 0.0, 6.0));
    private final Setting maxDistance = setting(Setting.decimal("Maximum distance", 3.0, 1.0, 6.0));
    private final Setting delayMin = setting(Setting.integer("Delay minimum", 6, 0, 40));
    private final Setting delayMax = setting(Setting.integer("Delay maximum", 26, 0, 60));
    private final Setting requireShield = setting(Setting.bool("Require shield", true));
    private final Setting onlyPlayers = setting(Setting.bool("Only players", true));
    private final Setting skipMaceInWeb = setting(Setting.bool("Skip mace in cobweb", true));
    private final Setting restoreSlot = setting(Setting.bool("Restore slot", true));

    private final Random random = new Random();

    private Object target;
    private int stage;
    private int ticks;
    private int originalSlot = -1;
    private double peakY;
    private boolean peakTracked;

    public AutoStunSlam() {
        super("AutoStunSlam", Category.COMBAT);
        INSTANCE = this;
    }

    @Override
    protected void onEnable() {
        reset();
        Object player = Reflect.player();
        peakY = player == null ? 0.0 : Worlds.coordinate(player, "getY", "y");
        peakTracked = false;
    }

    @Override
    protected void onDisable() {
        restoreSlot();
        reset();
    }

    @Override
    protected void onTick() {
        Object player = Reflect.player();
        Object world = Reflect.world();
        Object gameMode = Interactions.gameMode();
        if (player == null || world == null || gameMode == null) {
            if (stage != 0) {
                restoreSlot();
                reset();
            }
            return;
        }
        double y = Worlds.coordinate(player, "getY", "y");
        if (Worlds.onGround(player)) {
            peakY = y;
            peakTracked = false;
        } else {
            if (!peakTracked) {
                peakY = y;
                peakTracked = true;
            }
            peakY = Math.max(peakY, y);
        }

        if (stage == 0) {
            if (Worlds.onGround(player)) {
                return;
            }
            double fall = Math.max(peakY - y, Worlds.fallDistance(player));
            if (fall < minFall.getDouble()) {
                return;
            }
            Object candidate = Interactions.crosshairEntity();
            if (candidate == null || !Worlds.alive(candidate)
                    || Worlds.distance(player, candidate) > maxDistance.getDouble()) {
                return;
            }
            if (onlyPlayers.getBool() && !Worlds.isPlayer(candidate)) {
                return;
            }
            if (requireShield.getBool() && !Interactions.isBlocking(candidate)) {
                return;
            }
            int axe = Interactions.findHotbarSuffix(player, "_axe");
            int mace = Interactions.findHotbar(player, "minecraft:mace");
            if (axe < 0 || mace < 0) {
                return;
            }
            originalSlot = restoreSlot.getBool() ? Interactions.selectedSlot(player) : -1;
            Interactions.selectSlot(player, axe);
            Interactions.attack(player, candidate, gameMode);
            Worlds.swingMainHand(player);
            target = candidate;
            stage = 1;
            ticks = randomDelay();
            return;
        }

        if (target == null || !Worlds.alive(target)
                || Worlds.distance(player, target) > maxDistance.getDouble() + 1.5) {
            restoreSlot();
            reset();
            return;
        }
        if (ticks-- > 0) {
            return;
        }
        if (stage == 1) {
            if (skipMaceInWeb.getBool()
                    && (inCobweb(world, target) || inCobweb(world, player))) {
                // The shield break already landed; a web on either end means
                // the smash would spend the mace without launching.
                restoreSlot();
                reset();
                return;
            }
            int mace = Interactions.findHotbar(player, "minecraft:mace");
            if (mace < 0) {
                restoreSlot();
                reset();
                return;
            }
            Interactions.selectSlot(player, mace);
            Interactions.attack(player, target, gameMode);
            Worlds.swingMainHand(player);
            stage = 2;
            ticks = 2;
            return;
        }
        restoreSlot();
        reset();
    }

    private int randomDelay() {
        int low = Math.min(delayMin.getInt(), delayMax.getInt());
        int high = Math.max(delayMin.getInt(), delayMax.getInt());
        return high <= low ? low : low + random.nextInt(high - low + 1);
    }

    private static boolean inCobweb(Object world, Object entity) {
        int x = (int) Math.floor(Worlds.coordinate(entity, "getX", "x"));
        int y = (int) Math.floor(Worlds.coordinate(entity, "getY", "y"));
        int z = (int) Math.floor(Worlds.coordinate(entity, "getZ", "z"));
        return Interactions.isCobweb(world, x, y, z) || Interactions.isCobweb(world, x, y + 1, z);
    }

    private void restoreSlot() {
        int slot = originalSlot;
        originalSlot = -1;
        Object player = Reflect.player();
        if (slot >= 0 && player != null) {
            Interactions.selectSlot(player, slot);
        }
    }

    private void reset() {
        target = null;
        stage = 0;
        ticks = 0;
    }
}
