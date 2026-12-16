package bl.module.combat;

import java.util.List;
import java.util.Random;

import bl.AgentLog;
import bl.Bl;
import bl.event.events.FrameEvent;
import bl.mc.Interactions;
import bl.mc.Reflect;
import bl.mc.Worlds;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;
import bl.rotation.SmoothAim;

/**
 * Automates the shield-stun double click.
 *
 * <p>Hitting a raised shield with an axe disables it; the follow-up hit in the
 * same window is the vanilla "stun" that adds vertical knockback. This module
 * keeps an axe selected for that follow-up and can drop a cobweb under the
 * target once the launch is over.</p>
 *
 * <p>Super Real mode does the sequence the way a player does it. The camera
 * turns with the normal mouse path, the clicks go through the game's normal
 * attack and use-item click handlers, and the web is only placed when the
 * crosshair is actually on a clear block face and the web cell is free. It
 * sends no look packets of its own. Aim error, misses, reaction settling and
 * random delays are settings so every part can be changed.</p>
 */
public final class AutoStun extends Module {

    public static AutoStun INSTANCE;

    private static final String NORMAL = "Normal";
    private static final String SUPER_REAL = "Super Real";
    private static final String COBWEB = "minecraft:cobweb";

    private record Support(int x, int y, int z, String face,
            double hitX, double hitY, double hitZ) {
    }

    private enum SrPhase {
        IDLE,
        WAIT_AFTER_FIRST,
        AIM_CLICK,
        WAIT_WEB,
        AIM_WEB,
        RETURN_VIEW
    }

    private final Setting mode = setting(Setting.enumeration("Mode", SUPER_REAL,
            List.of(NORMAL, SUPER_REAL)));
    private final Setting onlyBlocking = setting(Setting.bool("Only blocking targets", true));
    private final Setting onlyPlayers = setting(Setting.bool("Only players", true));
    private final Setting autoAxe = setting(Setting.bool("Auto swap to axe", true));
    private final Setting secondHitDelay = setting(Setting.integer("Second hit delay", 1, 0, 20));
    private final Setting chance = setting(Setting.integer("Chance", 100, 1, 100));
    private final Setting restoreDelay = setting(Setting.integer("Restore slot delay", 6, 0, 40));
    private final Setting placeWeb = setting(Setting.bool("Place web after stun", false));
    private final Setting webDelay = setting(Setting.integer("Web delay", 1, 0, 40,
            () -> placeWeb.getBool()));

    private final Setting range = setting(Setting.decimal("Range", 4.5, 1.0, 8.0,
            this::isSuperReal));
    private final Setting aimSpeed = setting(Setting.integer("Aim speed", 600, 60, 7200,
            this::isSuperReal));
    private final Setting aimResponse = setting(Setting.decimal("Aim response", 0.4, 0.1, 1.0,
            this::isSuperReal));
    private final Setting aimError = setting(Setting.decimal("Aim error", 1.5, 0.0, 10.0,
            this::isSuperReal));
    private final Setting aimTolerance = setting(Setting.decimal("Aim tolerance", 1.2, 0.2, 10.0,
            this::isSuperReal));
    private final Setting aimSettle = setting(Setting.integer("Aim settle", 2, 0, 10,
            this::isSuperReal));
    private final Setting clickMissChance = setting(Setting.integer("Click miss chance", 5, 0, 50,
            this::isSuperReal));
    private final Setting clickMissOffset = setting(Setting.decimal("Click miss offset", 4.0, 0.0, 20.0,
            this::isSuperReal));
    private final Setting secondHitJitter = setting(Setting.integer("Second hit jitter", 2, 0, 10,
            this::isSuperReal));
    private final Setting sequenceTimeout = setting(Setting.integer("Sequence timeout", 600, 40, 1200,
            this::isSuperReal));
    private final Setting webRange = setting(Setting.decimal("Web range", 4.5, 1.5, 6.0,
            () -> placeWeb.getBool()));
    private final Setting webSupportOrder = setting(Setting.enumeration("Web support", "Below first",
            List.of("Below first", "Sides first", "Above first"),
            () -> placeWeb.getBool() && isSuperReal()));
    private final Setting webAimError = setting(Setting.decimal("Web aim error", 1.0, 0.0, 10.0,
            () -> placeWeb.getBool() && isSuperReal()));
    private final Setting webAimJitter = setting(Setting.decimal("Web aim jitter", 0.12, 0.0, 0.3,
            () -> placeWeb.getBool() && isSuperReal()));
    private final Setting webMissChance = setting(Setting.integer("Web miss chance", 5, 0, 50,
            () -> placeWeb.getBool() && isSuperReal()));
    private final Setting webMissOffset = setting(Setting.decimal("Web miss offset", 12.0, 4.0, 45.0,
            () -> placeWeb.getBool() && isSuperReal()));
    private final Setting webJitter = setting(Setting.integer("Web jitter", 2, 0, 10,
            () -> placeWeb.getBool() && isSuperReal()));
    private final Setting webSwitchBack = setting(Setting.bool("Web switch back", true,
            () -> placeWeb.getBool() && isSuperReal()));
    private final Setting returnView = setting(Setting.bool("Return view", true,
            () -> placeWeb.getBool() && isSuperReal()));

    private final Random random = new Random();
    private final SmoothAim srAim = new SmoothAim();

    // Normal mode sequence state.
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

    // Super Real sequence state.
    private SrPhase srPhase = SrPhase.IDLE;
    private Object srTarget;
    private int srClickIndex;
    private int srPhaseTicks;
    private int srDelayTicks;
    private int srSettleTicks;
    private int srRequiredSettle;
    private int srRestoreTicks = -1;
    private float srYawOffset;
    private float srPitchOffset;
    private float srSpeedFactor = 1.0f;
    private boolean srMissClick;
    private float srViewYaw;
    private float srViewPitch;
    private boolean srDelegatingClick;
    private boolean srCobwebSelected;
    private int srOriginalSlot = -1;
    private Support srWebSupport;
    private int srWebX;
    private int srWebY;
    private int srWebZ;
    private double srWebAimX;
    private double srWebAimY;
    private double srWebAimZ;
    private float srWebYawOffset;
    private float srWebPitchOffset;
    private float srWebSpeedFactor = 1.0f;
    private boolean srWebMiss;

    public AutoStun() {
        super("AutoStun", Category.COMBAT);
        INSTANCE = this;
        Bl.bus().subscribe(this, FrameEvent.class, event -> {
            if (enabled && isSuperReal()) {
                srFrame(event.nanos);
            }
        });
    }

    private boolean isSuperReal() {
        return SUPER_REAL.equals(mode.getEnum());
    }

    @Override
    protected boolean runsAfterVanillaTick() {
        return isSuperReal();
    }

    /** True while this module is sending its own Super Real click. */
    public boolean isDelegatingClick() {
        return srDelegatingClick;
    }

    /** True when this click was prepared by AutoStun and must run its own sequence. */
    public boolean isHandlingClick() {
        return isSuperReal() ? srPhase == SrPhase.WAIT_AFTER_FIRST
                : pendingTarget != null && awaitingFirstHit;
    }

    @Override
    protected void onEnable() {
        pendingTarget = null;
        pendingPlayer = null;
        pendingTicks = -1;
        awaitingFirstHit = false;
        restoreTicks = -1;
        webTicks = -1;
        originalSlot = -1;
        webTarget = null;
        clearSr();
    }

    @Override
    protected void onDisable() {
        Object player = Reflect.player();
        if (srPhase != SrPhase.IDLE || srOriginalSlot >= 0 || srRestoreTicks >= 0) {
            abortSr(player, true);
        }
        restoreSlot();
        pendingTarget = null;
        pendingPlayer = null;
        pendingTicks = -1;
        awaitingFirstHit = false;
        webTicks = -1;
        webTarget = null;
    }

    /**
     * Called before an attack goes out. Super Real prepares the stun and lets
     * the first attack go out as usual; afterAttack starts the follow-up.
     *
     * @return true only when a mode fully owns the click and the caller must
     *         not send the original attack (kept for hook compatibility).
     */
    public boolean beforeAttack(Object player, Object target) {
        if (!enabled || player == null || target == null) {
            return false;
        }
        if (onlyPlayers.getBool() && !Worlds.isPlayer(target)) {
            return false;
        }
        if (onlyBlocking.getBool() && !Interactions.isBlocking(target)) {
            return false;
        }
        if (chance.getInt() < 100 && random.nextInt(100) >= chance.getInt()) {
            return false;
        }
        int axe = Interactions.findHotbarSuffix(player, "_axe");
        if (axe < 0) {
            return false;
        }
        if (!autoAxe.getBool()) {
            String held = Interactions.heldItemId(player);
            if (held == null || !held.endsWith("_axe")) {
                return false;
            }
        }
        if (isSuperReal()) {
            if (srDelegatingClick || srPhase != SrPhase.IDLE) {
                return false;
            }
            if (srRestoreTicks >= 0) {
                srRestoreTicks = -1;
                restoreSrSlot(player);
            }
            int current = Interactions.selectedSlot(player);
            if (autoAxe.getBool() && current != axe && !Interactions.selectSlot(player, axe)) {
                return false;
            }
            srOriginalSlot = current;
            srTarget = target;
            srViewYaw = Reflect.yaw();
            srViewPitch = Reflect.pitch();
            srClickIndex = 1;
            srPhaseTicks = 0;
            srSettleTicks = 0;
            srDelayTicks = 0;
            srCobwebSelected = false;
            srWebSupport = null;
            srWebMiss = false;
            // Let the first click go out now, the way a normal mode click
            // does. afterAttack starts the aimed follow-up click once the
            // first hit has really gone out (or AutoKbDisplace's deferred
            // attack calls it).
            srPhase = SrPhase.WAIT_AFTER_FIRST;
            return false;
        }

        if (pendingTarget != null) {
            return false;
        }
        int current = Interactions.selectedSlot(player);
        if (autoAxe.getBool() && current != axe) {
            if (!Interactions.selectSlot(player, axe)) {
                return false;
            }
            originalSlot = current;
        }
        pendingTarget = target;
        pendingPlayer = player;
        pendingTicks = secondHitDelay.getInt();
        awaitingFirstHit = true;
        if (placeWeb.getBool()) {
            webTarget = target;
            webX = (int) Math.floor(Worlds.coordinate(target, "getX", "x"));
            webY = (int) Math.floor(Worlds.coordinate(target, "getY", "y"));
            webZ = (int) Math.floor(Worlds.coordinate(target, "getZ", "z"));
        }
        return false;
    }

    /** Called after the player's or another module's first hit goes out. */
    public void afterAttack(Object player) {
        if (isSuperReal()) {
            if (srDelegatingClick) {
                return;
            }
            if (srPhase == SrPhase.WAIT_AFTER_FIRST) {
                if (player == null || !validClickTarget(player)) {
                    abortSr(player, true);
                    return;
                }
                srViewYaw = Reflect.yaw();
                srViewPitch = Reflect.pitch();
                beginClickAim(player, srTarget, 1);
                srPhase = SrPhase.AIM_CLICK;
            }
            return;
        }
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
        if (!isSuperReal()) {
            tickNormal();
            return;
        }
        tickSuperReal();
    }

    // ------------------------------------------------------------------
    // Normal mode (the original packet-click behaviour)
    // ------------------------------------------------------------------

    private void tickNormal() {
        if (srPhase != SrPhase.IDLE || srOriginalSlot >= 0 || srRestoreTicks >= 0) {
            abortSr(Reflect.player(), true);
        }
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
            if (webTarget != null && Worlds.alive(webTarget)) {
                webX = (int) Math.floor(Worlds.coordinate(webTarget, "getX", "x"));
                webY = (int) Math.floor(Worlds.coordinate(webTarget, "getY", "y"));
                webZ = (int) Math.floor(Worlds.coordinate(webTarget, "getZ", "z"));
            }
            webTicks = Math.max(1, webDelay.getInt());
        }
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
        if (!isReplaceable(world, webX, webY, webZ)
                || !Worlds.solid(world, webX + 0.5, webY - 0.5, webZ + 0.5)
                || interactiveBlock(Interactions.blockId(world, webX, webY - 1, webZ))) {
            return;
        }
        Support support = support(webX, webY - 1, webZ, "UP");
        if (Interactions.eyeDistanceToPoint(player, support.hitX, support.hitY, support.hitZ)
                > webRange.getDouble()
                || !hasBlockSight(world, player, support, webX, webY, webZ)) {
            return;
        }
        int slot = Interactions.findHotbar(player, COBWEB);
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

    // ------------------------------------------------------------------
    // Super Real mode
    // ------------------------------------------------------------------

    private void tickSuperReal() {
        if (pendingTarget != null || originalSlot >= 0 || webTicks > 0) {
            restoreSlot();
            pendingTarget = null;
            pendingPlayer = null;
            awaitingFirstHit = false;
            webTicks = -1;
            webTarget = null;
        }
        if (srPhase == SrPhase.IDLE) {
            if (srRestoreTicks >= 0 && --srRestoreTicks < 0) {
                restoreSrSlot(Reflect.player());
                srRestoreTicks = -1;
            }
            return;
        }
        Object player = Reflect.player();
        Object mc = Reflect.instance();
        Object world = Reflect.world();
        if (player == null || mc == null || world == null) {
            abortSr(player, true);
            return;
        }
        if (Interactions.screenOpen()) {
            return;
        }
        if (++srPhaseTicks > sequenceTimeout.getInt()) {
            AgentLog.info("[Bald Agent] AutoStun sequence timeout: phase=" + srPhase);
            abortSr(player, true);
            return;
        }
        switch (srPhase) {
            case WAIT_AFTER_FIRST -> {
                // AutoKbDisplace's deferred attack calls afterAttack. If it
                // fails or stops without a hit, do not stay stuck waiting.
                AutoKbDisplace kb = AutoKbDisplace.INSTANCE;
                if (srPhaseTicks > Math.min(60, sequenceTimeout.getInt())
                        || kb == null || !kb.enabled
                        || (!kb.isTurning() && srPhaseTicks > 1)) {
                    abortSr(player, true);
                }
            }
            case AIM_CLICK -> tickAimClick(player, mc);
            case WAIT_WEB -> tickWaitWeb(player, world);
            case AIM_WEB -> tickAimWeb(player, world, mc);
            case RETURN_VIEW -> tickReturnView();
            default -> {
            }
        }
    }

    private void tickAimClick(Object player, Object mc) {
        if (!validClickTarget(player)) {
            abortSr(player, true);
            return;
        }
        String held = Interactions.heldItemId(player);
        if (held == null || !held.endsWith("_axe")) {
            abortSr(player, true);
            return;
        }
        float[] base = targetAngles(player, srTarget);
        float wantYaw = base[0] + srYawOffset;
        float wantPitch = clampPitch(base[1] + srPitchOffset);
        if (aimedAt(wantYaw, wantPitch)) {
            srSettleTicks++;
        } else {
            srSettleTicks = 0;
        }
        if (srDelayTicks > 0) {
            srDelayTicks--;
            return;
        }
        if (srSettleTicks < srRequiredSettle) {
            return;
        }
        boolean onTarget = Interactions.crosshairEntity() == srTarget;
        if (!srMissClick && !onTarget && srSettleTicks < srRequiredSettle + 2) {
            // Give the crosshair one or two ticks to catch up after the turn.
            srSettleTicks++;
            return;
        }
        boolean hitClick = !srMissClick && onTarget;
        if (hitClick) {
            boolean invoked;
            srDelegatingClick = true;
            try {
                invoked = normalLeftClick(player, mc);
            } finally {
                srDelegatingClick = false;
            }
            if (!invoked) {
                return;
            }
        } else {
            swingMiss(player);
        }
        AgentLog.info("[Bald Agent] AutoStun click " + (srClickIndex == 0 ? "1" : "2")
                + " hit=" + hitClick + " missRoll=" + srMissClick + " onTarget=" + onTarget);
        advanceAfterClick(player);
    }

    private void advanceAfterClick(Object player) {
        int clicked = srClickIndex;
        if (clicked == 0) {
            if (!validClickTarget(player)) {
                abortSr(player, true);
                return;
            }
            beginClickAim(player, srTarget, 1);
            srPhase = SrPhase.AIM_CLICK;
            return;
        }
        boolean wantWeb = placeWeb.getBool()
                && srTarget != null && Worlds.alive(srTarget)
                && Interactions.findHotbar(player, COBWEB) >= 0;
        if (wantWeb) {
            srPhase = SrPhase.WAIT_WEB;
            srDelayTicks = randomRange(webDelay.getInt(), webJitter.getInt());
            srPhaseTicks = 0;
            srSettleTicks = 0;
        } else {
            srPhase = SrPhase.IDLE;
            srRestoreTicks = Math.max(0, restoreDelay.getInt());
            resetSrTarget();
        }
    }

    private void tickWaitWeb(Object player, Object world) {
        if (srTarget == null || !Worlds.alive(srTarget) || Worlds.isSpectator(srTarget)) {
            abortSr(player, true);
            return;
        }
        if (srDelayTicks > 0) {
            srDelayTicks--;
            return;
        }
        int slot = Interactions.findHotbar(player, COBWEB);
        if (slot < 0) {
            abortSr(player, true);
            return;
        }
        int tx = (int) Math.floor(Worlds.coordinate(srTarget, "getX", "x"));
        int ty = (int) Math.floor(Worlds.coordinate(srTarget, "getY", "y"));
        int tz = (int) Math.floor(Worlds.coordinate(srTarget, "getZ", "z"));
        if (!isReplaceable(world, tx, ty, tz)) {
            AgentLog.info("[Bald Agent] AutoStun web skipped: spot blocked");
            abortSr(player, true);
            return;
        }
        Support support = findWebSupport(world, player, tx, ty, tz);
        if (support == null) {
            AgentLog.info("[Bald Agent] AutoStun web skipped: no clear face");
            abortSr(player, true);
            return;
        }
        int current = Interactions.selectedSlot(player);
        if (current != slot && !Interactions.selectSlot(player, slot)) {
            abortSr(player, true);
            return;
        }
        if (!COBWEB.equals(Interactions.itemId(Interactions.hotbarStack(player, slot)))) {
            abortSr(player, true);
            return;
        }
        srCobwebSelected = true;
        srWebSupport = support;
        srWebX = tx;
        srWebY = ty;
        srWebZ = tz;
        double[] aimPoint = webAimPoint(support);
        srWebAimX = aimPoint[0];
        srWebAimY = aimPoint[1];
        srWebAimZ = aimPoint[2];
        boolean miss = webMissChance.getInt() > 0 && random.nextInt(100) < webMissChance.getInt();
        srWebMiss = miss;
        float[] error = webError(miss);
        srWebYawOffset = error[0];
        srWebPitchOffset = error[1];
        srWebSpeedFactor = 0.85f + random.nextFloat() * 0.35f;
        srRequiredSettle = randomSettleTicks();
        srSettleTicks = 0;
        srAim.reset();
        srPhase = SrPhase.AIM_WEB;
        srPhaseTicks = 0;
    }

    private void tickAimWeb(Object player, Object world, Object mc) {
        String held = Interactions.heldItemId(player);
        if (!COBWEB.equals(held) || srWebSupport == null) {
            abortSr(player, true);
            return;
        }
        float[] base = Interactions.anglesTo(player, srWebAimX, srWebAimY, srWebAimZ);
        float wantYaw = base[0] + srWebYawOffset;
        float wantPitch = clampPitch(base[1] + srWebPitchOffset);
        if (aimedAt(wantYaw, wantPitch)) {
            srSettleTicks++;
        } else {
            srSettleTicks = 0;
        }
        if (srSettleTicks < srRequiredSettle) {
            return;
        }
        if (srWebMiss) {
            AgentLog.info("[Bald Agent] AutoStun web missed (human error)");
            finishWebAttempt(player);
            return;
        }
        Support support = srWebSupport;
        int tx = srWebX;
        int ty = srWebY;
        int tz = srWebZ;
        if (!isReplaceable(world, tx, ty, tz)
                || !Worlds.solid(world, support.x() + 0.5, support.y() + 0.5, support.z() + 0.5)
                || interactiveBlock(Interactions.blockId(world, support.x(), support.y(), support.z()))
                || Interactions.eyeDistanceToPoint(player, support.hitX(), support.hitY(), support.hitZ())
                        > webRange.getDouble()
                || !hasLineOfSight(world, player, support, tx, ty, tz)) {
            AgentLog.info("[Bald Agent] AutoStun web skipped: blocked");
            finishWebAttempt(player);
            return;
        }
        if (!crosshairBlockMatches(support)) {
            if (srSettleTicks < srRequiredSettle + 3) {
                // The crosshair can update one tick after the mouse turn. Wait
                // briefly before treating this as an off-face click.
                srSettleTicks++;
                return;
            }
            AgentLog.info("[Bald Agent] AutoStun web skipped: off face");
            finishWebAttempt(player);
            return;
        }
        Object useDelay = Reflect.getFieldAny(mc, "itemUseCooldown",
                "rightClickDelay", "rightClickDelayTimer");
        if (useDelay instanceof Number number && number.intValue() > 0) {
            return;
        }
        if (!Reflect.invokeAny(mc, "startUseItem", "doItemUse")) {
            AgentLog.info("[Bald Agent] AutoStun web click unavailable");
            finishWebAttempt(player);
            return;
        }
        AgentLog.info("[Bald Agent] AutoStun web click sent at " + tx + " " + ty + " " + tz);
        finishWebAttempt(player);
    }

    private void finishWebAttempt(Object player) {
        if (webSwitchBack.getBool() || !srCobwebSelected) {
            restoreSrSlot(player);
        } else {
            srOriginalSlot = -1;
            srCobwebSelected = false;
        }
        srWebSupport = null;
        if (returnView.getBool()) {
            srPhase = SrPhase.RETURN_VIEW;
            srPhaseTicks = 0;
            srSettleTicks = 0;
            srRequiredSettle = 0;
            srAim.reset();
        } else {
            srPhase = SrPhase.IDLE;
            srRestoreTicks = -1;
            resetSrTarget();
        }
    }

    private void tickReturnView() {
        if (aimedAt(srViewYaw, srViewPitch) || srPhaseTicks > 200) {
            srPhase = SrPhase.IDLE;
            srRestoreTicks = -1;
            resetSrTarget();
        }
    }

    private void beginClickAim(Object player, Object target, int index) {
        srClickIndex = index;
        boolean miss = clickMissChance.getInt() > 0
                && random.nextInt(100) < clickMissChance.getInt();
        srMissClick = miss;
        float[] error = clickError(player, target, miss);
        srYawOffset = error[0];
        srPitchOffset = error[1];
        srSpeedFactor = 0.85f + random.nextFloat() * 0.35f;
        srRequiredSettle = randomSettleTicks();
        srSettleTicks = 0;
        srDelayTicks = index == 0 ? 0
                : Math.max(1, randomRange(secondHitDelay.getInt(), secondHitJitter.getInt()));
        srPhaseTicks = 0;
        srAim.reset();
    }

    private int randomSettleTicks() {
        int max = Math.max(0, aimSettle.getInt());
        return 1 + (max <= 0 ? 0 : random.nextInt(max));
    }

    private int randomRange(int base, int jitter) {
        int safeBase = Math.max(0, base);
        int safeJitter = Math.max(0, jitter);
        return safeBase + (safeJitter <= 0 ? 0 : random.nextInt(safeJitter + 1));
    }

    private float[] clickError(Object player, Object target, boolean miss) {
        double error = aimError.getDouble();
        float yawError = (float) ((random.nextFloat() * 2.0f - 1.0f) * error);
        float pitchError = (float) ((random.nextFloat() * 2.0f - 1.0f) * error * 0.7);
        if (miss) {
            double distance = Math.max(0.5, Math.hypot(
                    Worlds.coordinate(player, "getX", "x") - Worlds.coordinate(target, "getX", "x"),
                    Worlds.coordinate(player, "getZ", "z") - Worlds.coordinate(target, "getZ", "z")));
            double halfWidth = Math.max(0.6, entityWidth(target)) * 0.5;
            double angle = Math.toDegrees(Math.atan2(halfWidth, distance));
            double offset = clickMissOffset.getDouble();
            float side = random.nextBoolean() ? 1.0f : -1.0f;
            yawError = side * (float) (angle + offset + random.nextDouble() * 4.0);
            pitchError = (random.nextBoolean() ? 1.0f : -1.0f)
                    * (float) (angle * 0.5 + offset * 0.5 + random.nextDouble() * 3.0);
        }
        return new float[] { yawError, pitchError };
    }

    private float[] webError(boolean miss) {
        if (miss) {
            double offset = webMissOffset.getDouble();
            float side = random.nextBoolean() ? 1.0f : -1.0f;
            float yawError = side * (float) (offset + random.nextDouble() * offset * 0.5);
            float pitchError = (random.nextBoolean() ? 1.0f : -1.0f)
                    * (float) (offset * 0.5 + random.nextDouble() * offset * 0.3);
            return new float[] { yawError, pitchError };
        }
        double error = webAimError.getDouble();
        float yawError = (float) ((random.nextFloat() * 2.0f - 1.0f) * error);
        float pitchError = (float) ((random.nextFloat() * 2.0f - 1.0f) * error * 0.7);
        return new float[] { yawError, pitchError };
    }

    private void srFrame(long now) {
        if (Interactions.screenOpen()) {
            return;
        }
        Object player = Reflect.player();
        if (player == null) {
            return;
        }
        switch (srPhase) {
            case AIM_CLICK -> {
                if (srTarget == null || !Worlds.alive(srTarget)) {
                    return;
                }
                float[] base = targetAngles(player, srTarget);
                srAim.toward(base[0] + srYawOffset, clampPitch(base[1] + srPitchOffset),
                        (float) (aimSpeed.getInt() * srSpeedFactor),
                        (float) aimResponse.getDouble(), now);
            }
            case AIM_WEB -> {
                if (srWebSupport == null) {
                    return;
                }
                float[] base = Interactions.anglesTo(player, srWebAimX, srWebAimY, srWebAimZ);
                srAim.toward(base[0] + srWebYawOffset, clampPitch(base[1] + srWebPitchOffset),
                        (float) (aimSpeed.getInt() * srWebSpeedFactor),
                        (float) aimResponse.getDouble(), now);
            }
            case RETURN_VIEW -> srAim.toward(srViewYaw, srViewPitch,
                    aimSpeed.getInt(), (float) aimResponse.getDouble(), now);
            default -> {
            }
        }
    }

    private boolean aimedAt(float yaw, float pitch) {
        return Math.abs(SmoothAim.wrap(yaw - Reflect.yaw())) <= aimTolerance.getDouble()
                && Math.abs(pitch - Reflect.pitch()) <= aimTolerance.getDouble();
    }

    private float[] targetAngles(Object player, Object target) {
        double x = Worlds.coordinate(target, "getX", "x");
        double y = Interactions.bodyAimY(target);
        double z = Worlds.coordinate(target, "getZ", "z");
        return Interactions.anglesTo(player, x, y, z);
    }

    private boolean validClickTarget(Object player) {
        return srTarget != null && srTarget != player
                && Worlds.alive(srTarget) && !Worlds.isSpectator(srTarget)
                && Worlds.distance(player, srTarget) <= range.getDouble() + 0.001;
    }

    private boolean normalLeftClick(Object player, Object mc) {
        // startAttack returns false after a normal entity hit in this client;
        // a successful method call is what sends the normal click.
        return Reflect.invokeAny(mc, "startAttack", "doAttack");
    }

    private static void swingMiss(Object player) {
        Worlds.swingMainHand(player);
    }

    private void restoreSrSlot(Object player) {
        int slot = srOriginalSlot;
        srOriginalSlot = -1;
        srCobwebSelected = false;
        if (slot >= 0 && player != null && Interactions.selectedSlot(player) != slot) {
            Interactions.selectSlot(player, slot);
        }
    }

    private void abortSr(Object player, boolean restoreSlot) {
        if (restoreSlot) {
            restoreSrSlot(player);
        } else {
            srOriginalSlot = -1;
            srCobwebSelected = false;
        }
        clearSr();
    }

    private void clearSr() {
        srPhase = SrPhase.IDLE;
        srTarget = null;
        srWebSupport = null;
        srClickIndex = 0;
        srPhaseTicks = 0;
        srDelayTicks = 0;
        srSettleTicks = 0;
        srRequiredSettle = 0;
        srRestoreTicks = -1;
        srYawOffset = 0.0f;
        srPitchOffset = 0.0f;
        srWebYawOffset = 0.0f;
        srWebPitchOffset = 0.0f;
        srMissClick = false;
        srWebMiss = false;
        srSpeedFactor = 1.0f;
        srWebSpeedFactor = 1.0f;
        srDelegatingClick = false;
        srCobwebSelected = false;
        srOriginalSlot = -1;
        srAim.reset();
    }

    /** Clears the target and web fields but keeps the slot restore timer. */
    private void resetSrTarget() {
        srTarget = null;
        srWebSupport = null;
        srClickIndex = 0;
        srPhaseTicks = 0;
        srDelayTicks = 0;
        srSettleTicks = 0;
        srRequiredSettle = 0;
        srMissClick = false;
        srWebMiss = false;
        srCobwebSelected = false;
        srAim.reset();
    }

    // ------------------------------------------------------------------
    // Web placement geometry and validation
    // ------------------------------------------------------------------

    private Support findWebSupport(Object world, Object player, int tx, int ty, int tz) {
        String order = webSupportOrder.getEnum();
        if ("Sides first".equals(order)) {
            Support side = findWebSideSupport(world, player, tx, ty, tz);
            if (side != null) {
                return side;
            }
            Support below = webSupportOption(world, player, tx, ty - 1, tz, "UP", tx, ty, tz);
            return below != null ? below
                    : webSupportOption(world, player, tx, ty + 1, tz, "DOWN", tx, ty, tz);
        }
        if ("Above first".equals(order)) {
            Support above = webSupportOption(world, player, tx, ty + 1, tz, "DOWN", tx, ty, tz);
            if (above != null) {
                return above;
            }
            Support below = webSupportOption(world, player, tx, ty - 1, tz, "UP", tx, ty, tz);
            return below != null ? below : findWebSideSupport(world, player, tx, ty, tz);
        }
        Support below = webSupportOption(world, player, tx, ty - 1, tz, "UP", tx, ty, tz);
        if (below != null) {
            return below;
        }
        Support side = findWebSideSupport(world, player, tx, ty, tz);
        return side != null ? side
                : webSupportOption(world, player, tx, ty + 1, tz, "DOWN", tx, ty, tz);
    }

    private Support findWebSideSupport(Object world, Object player, int tx, int ty, int tz) {
        Support option = webSupportOption(world, player, tx, ty, tz - 1, "SOUTH", tx, ty, tz);
        if (option != null) {
            return option;
        }
        option = webSupportOption(world, player, tx, ty, tz + 1, "NORTH", tx, ty, tz);
        if (option != null) {
            return option;
        }
        option = webSupportOption(world, player, tx - 1, ty, tz, "EAST", tx, ty, tz);
        if (option != null) {
            return option;
        }
        return webSupportOption(world, player, tx + 1, ty, tz, "WEST", tx, ty, tz);
    }

    private Support webSupportOption(Object world, Object player, int sx, int sy, int sz,
            String face, int tx, int ty, int tz) {
        if (!Worlds.solid(world, sx + 0.5, sy + 0.5, sz + 0.5)
                || interactiveBlock(Interactions.blockId(world, sx, sy, sz))) {
            return null;
        }
        double eyeX = Worlds.coordinate(player, "getX", "x");
        double eyeY = Interactions.eyeY(player);
        double eyeZ = Worlds.coordinate(player, "getZ", "z");
        double maxSq = webRange.getDouble() * webRange.getDouble();
        double bestSq = Double.MAX_VALUE;
        Support best = null;
        double[][] points = {
                { 0.5, 0.5 },
                { 0.08, 0.08 },
                { 0.08, 0.92 },
                { 0.92, 0.08 },
                { 0.92, 0.92 },
        };
        for (double[] point : points) {
            Support option = facePoint(sx, sy, sz, face, point[0], point[1]);
            double dx = option.hitX - eyeX;
            double dy = option.hitY - eyeY;
            double dz = option.hitZ - eyeZ;
            double sq = dx * dx + dy * dy + dz * dz;
            if (sq > maxSq || sq >= bestSq) {
                continue;
            }
            if (!hasBlockSight(world, player, option, tx, ty, tz)
                    || entityBlocksRay(player, eyeX, eyeY, eyeZ,
                            option.hitX, option.hitY, option.hitZ)) {
                continue;
            }
            bestSq = sq;
            best = option;
        }
        return best;
    }

    /** A point on a block face; u and v run from 0 to 1 along that face. */
    private static Support facePoint(int x, int y, int z, String face, double u, double v) {
        return switch (face) {
            case "UP" -> new Support(x, y, z, face, x + u, y + 1.0, z + v);
            case "DOWN" -> new Support(x, y, z, face, x + u, y, z + v);
            case "NORTH" -> new Support(x, y, z, face, x + u, y + v, z);
            case "SOUTH" -> new Support(x, y, z, face, x + u, y + v, z + 1.0);
            case "WEST" -> new Support(x, y, z, face, x, y + v, z + u);
            case "EAST" -> new Support(x, y, z, face, x + 1.0, y + v, z + u);
            default -> new Support(x, y, z, face, x + 0.5, y + 0.5, z + 0.5);
        };
    }

    private double[] webAimPoint(Support support) {
        double jitter = webAimJitter.getDouble();
        double jx = (random.nextDouble() * 2.0 - 1.0) * jitter;
        double jy = (random.nextDouble() * 2.0 - 1.0) * jitter;
        return switch (support.face()) {
            case "UP" -> new double[] {
                    clampFace(support.x(), support.hitX + jx),
                    support.y() + 1.0,
                    clampFace(support.z(), support.hitZ + jy) };
            case "DOWN" -> new double[] {
                    clampFace(support.x(), support.hitX + jx),
                    support.y(),
                    clampFace(support.z(), support.hitZ + jy) };
            case "NORTH" -> new double[] {
                    clampFace(support.x(), support.hitX + jx),
                    clampFace(support.y(), support.hitY + jy),
                    support.z() };
            case "SOUTH" -> new double[] {
                    clampFace(support.x(), support.hitX + jx),
                    clampFace(support.y(), support.hitY + jy),
                    support.z() + 1.0 };
            case "WEST" -> new double[] {
                    support.x(),
                    clampFace(support.y(), support.hitY + jy),
                    clampFace(support.z(), support.hitZ + jx) };
            case "EAST" -> new double[] {
                    support.x() + 1.0,
                    clampFace(support.y(), support.hitY + jy),
                    clampFace(support.z(), support.hitZ + jx) };
            default -> new double[] { support.hitX, support.hitY, support.hitZ };
        };
    }

    private static double clampFace(int base, double value) {
        return Math.max(base + 0.05, Math.min(base + 0.95, value));
    }

    private static Support support(int x, int y, int z, String face) {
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
        return new Support(x, y, z, face, hitX, hitY, hitZ);
    }

    private boolean crosshairBlockMatches(Support support) {
        Object hit = Interactions.crosshair();
        if (hit == null || Interactions.isEntityHit(hit)) {
            return false;
        }
        String type = String.valueOf(Reflect.call(hit, "getType"));
        if (!type.endsWith("BLOCK")) {
            return false;
        }
        Object pos = Reflect.call(hit, "getBlockPos");
        Object expectedPos = Interactions.blockPos(support.x(), support.y(), support.z());
        if (pos == null || expectedPos == null || !expectedPos.equals(pos)) {
            return false;
        }
        Object direction = Reflect.call(hit, "getDirection");
        Object expectedDirection = Interactions.direction(support.face());
        return direction != null && expectedDirection != null && expectedDirection.equals(direction);
    }

    /** Samples the ray from the eyes for solid blocks and blocking entities. */
    private static boolean hasLineOfSight(Object world, Object player, Support support,
            int targetX, int targetY, int targetZ) {
        double eyeX = Worlds.coordinate(player, "getX", "x");
        double eyeY = Interactions.eyeY(player);
        double eyeZ = Worlds.coordinate(player, "getZ", "z");
        if (!hasBlockSight(world, player, support, targetX, targetY, targetZ)) {
            return false;
        }
        return !entityBlocksRay(player, eyeX, eyeY, eyeZ,
                support.hitX(), support.hitY(), support.hitZ());
    }

    private static boolean hasBlockSight(Object world, Object player, Support support,
            int targetX, int targetY, int targetZ) {
        double eyeX = Worlds.coordinate(player, "getX", "x");
        double eyeY = Interactions.eyeY(player);
        double eyeZ = Worlds.coordinate(player, "getZ", "z");
        double dx = support.hitX() - eyeX;
        double dy = support.hitY() - eyeY;
        double dz = support.hitZ() - eyeZ;
        double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (!(distance > 0.0) || !Double.isFinite(distance)) {
            return true;
        }
        int steps = Math.max(2, (int) Math.ceil(distance / 0.15));
        for (int i = 1; i < steps; i++) {
            double t = (double) i / steps;
            double px = eyeX + dx * t;
            double py = eyeY + dy * t;
            double pz = eyeZ + dz * t;
            int bx = (int) Math.floor(px);
            int by = (int) Math.floor(py);
            int bz = (int) Math.floor(pz);
            if ((bx == support.x() && by == support.y() && bz == support.z())
                    || (bx == targetX && by == targetY && bz == targetZ)) {
                continue;
            }
            if (Worlds.solid(world, px, py, pz)) {
                return false;
            }
        }
        return true;
    }

    private static boolean entityBlocksRay(Object player,
            double ex, double ey, double ez, double tx, double ty, double tz) {
        double dx = tx - ex;
        double dy = ty - ey;
        double dz = tz - ez;
        double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (!(length > 0.0001) || !Double.isFinite(length)) {
            return false;
        }
        for (Object entity : Worlds.entitiesView()) {
            if (entity == player || !Worlds.alive(entity) || Worlds.isSpectator(entity)) {
                continue;
            }
            Object box = Reflect.call(entity, "getBoundingBox");
            if (box == null) {
                continue;
            }
            double minX = number(box, "minX");
            double minY = number(box, "minY");
            double minZ = number(box, "minZ");
            double maxX = number(box, "maxX");
            double maxY = number(box, "maxY");
            double maxZ = number(box, "maxZ");
            if (!Double.isFinite(minX) || !Double.isFinite(minY) || !Double.isFinite(minZ)
                    || !Double.isFinite(maxX) || !Double.isFinite(maxY) || !Double.isFinite(maxZ)) {
                continue;
            }
            if (rayIntersectsBox(ex, ey, ez, dx, dy, dz,
                    minX + 0.001, minY + 0.001, minZ + 0.001,
                    maxX - 0.001, maxY - 0.001, maxZ - 0.001)) {
                return true;
            }
        }
        return false;
    }

    private static boolean rayIntersectsBox(double ox, double oy, double oz,
            double dx, double dy, double dz,
            double minX, double minY, double minZ,
            double maxX, double maxY, double maxZ) {
        double tMin = 0.0;
        double tMax = 1.0;
        double[] origin = { ox, oy, oz };
        double[] direction = { dx, dy, dz };
        double[] min = { minX, minY, minZ };
        double[] max = { maxX, maxY, maxZ };
        for (int axis = 0; axis < 3; axis++) {
            if (Math.abs(direction[axis]) < 0.000001) {
                if (origin[axis] < min[axis] || origin[axis] > max[axis]) {
                    return false;
                }
                continue;
            }
            double inv = 1.0 / direction[axis];
            double t1 = (min[axis] - origin[axis]) * inv;
            double t2 = (max[axis] - origin[axis]) * inv;
            if (t1 > t2) {
                double swap = t1;
                t1 = t2;
                t2 = swap;
            }
            tMin = Math.max(tMin, t1);
            tMax = Math.min(tMax, t2);
            if (tMin > tMax) {
                return false;
            }
        }
        return tMax >= 0.0 && tMin <= 1.0;
    }

    private static boolean isReplaceable(Object world, int x, int y, int z) {
        if (Interactions.isAir(world, x, y, z)) {
            return true;
        }
        String id = Interactions.blockId(world, x, y, z);
        if (id == null) {
            return false;
        }
        String path = id.contains(":") ? id.substring(id.indexOf(':') + 1) : id;
        return switch (path) {
            case "water", "lava", "grass", "short_grass", "tall_grass", "fern", "large_fern",
                    "dead_bush", "seagrass", "tall_seagrass", "snow", "vine", "glow_lichen",
                    "moss_carpet", "pink_petals", "wildflowers", "leaf_litter", "fire",
                    "soul_fire", "light", "structure_void", "bubble_column" -> true;
            default -> false;
        };
    }

    /** Solid blocks that open a screen or react to a right click. */
    private static boolean interactiveBlock(String id) {
        if (id == null) {
            return false;
        }
        String path = id.contains(":") ? id.substring(id.indexOf(':') + 1) : id;
        if (path.contains("shulker_box") || path.endsWith("_door")
                || path.endsWith("_trapdoor") || path.endsWith("_fence_gate")
                || path.endsWith("_button") || path.endsWith("_bed")
                || path.endsWith("_candle")) {
            return true;
        }
        return switch (path) {
            case "chest", "trapped_chest", "ender_chest", "barrel", "crafting_table",
                    "stonecutter", "cartography_table", "fletching_table",
                    "smithing_table", "loom", "grindstone", "enchanting_table",
                    "brewing_stand", "beacon", "jukebox", "note_block", "repeater",
                    "comparator", "daylight_detector", "lever", "lectern", "composter",
                    "respawn_anchor", "bell", "flower_pot", "cauldron", "cake", "crafter",
                    "anvil", "chipped_anvil", "damaged_anvil" -> true;
            default -> false;
        };
    }

    private static double entityWidth(Object entity) {
        Object value = Reflect.call(entity, "getBbWidth");
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        Object box = Reflect.call(entity, "getBoundingBox");
        double minX = number(box, "minX");
        double maxX = number(box, "maxX");
        double minZ = number(box, "minZ");
        double maxZ = number(box, "maxZ");
        double width = Math.max(maxX - minX, maxZ - minZ);
        return Double.isFinite(width) ? width : 0.6;
    }

    private static double number(Object box, String field) {
        Object value = Reflect.getField(box, field);
        return value instanceof Number number ? number.doubleValue() : Double.NaN;
    }

    private static float clampPitch(float pitch) {
        return Math.max(-90.0f, Math.min(90.0f, pitch));
    }
}
