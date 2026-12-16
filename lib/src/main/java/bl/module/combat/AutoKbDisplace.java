package bl.module.combat;

import java.util.List;
import java.util.Random;

import bl.Bl;
import bl.event.events.FrameEvent;
import bl.event.events.SendPositionEvent;
import bl.mc.Interactions;
import bl.mc.Packets;
import bl.mc.Reflect;
import bl.mc.Types;
import bl.mc.Worlds;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;
import bl.module.player.AntiHunger;

/**
 * Turns attack knockback to the side with a real sprint-hit flick.
 *
 * <p>The hit is sent the way a player does it by hand. The camera turns to the
 * side for a tick, the normal movement packet carries that angle to the server,
 * then the camera snaps back onto the target and the attack goes out before
 * that tick's movement packet. The server computes the extra knockback from the
 * side angle, while its hitbox ray for the attack uses the target-facing angle
 * from the movement packet that follows. The module sends no look packet of its
 * own, so there is one rotation change per tick and the attack stays in the
 * normal action-before-movement order.</p>
 *
 * <p>Packet mode snaps the camera; Real mode slides it out over frames. In
 * those two modes the Sprint hit setting starts a sprint and flushes the sprint
 * command immediately before the attack, so the server sees a sprint hit and
 * applies the extra knockback.</p>
 *
 * <p>Super Real mode is the hand-made version. The camera moves only through
 * the same mouse path as a real mouse: the side angle is on the camera before
 * the click tick ends, so the normal movement packet carries it to the server.
 * The hit then goes out on the next tick, through the game's normal attack,
 * with the mouse exactly on the live target. One tick is the fastest a real
 * mouse move can do: the server cannot see the side angle before the movement
 * packet that follows the click. The module starts the sprint on the click
 * tick, a full tick before the attack, so the server has the sprint first. If
 * the player is already sprinting, it sends STOP_SPRINTING then START_SPRINTING,
 * because a sprint hit clears the server's sprint while the client keeps its
 * own flag (MC-69459), and a lone START looks like a duplicate command. After
 * a hit while sprinting, it sends the same pair again so the next hit is a
 * sprint hit without any extra tick. The mouse returns to the target's body, a
 * little under the chin; a tall mob is aimed at the same height as a player,
 * not at its own eye height.</p>
 */
public final class AutoKbDisplace extends Module {

    public static AutoKbDisplace INSTANCE;

    private static final String PACKET = "Packet";
    private static final String REAL = "Real";
    private static final String SUPER_REAL = "Super Real";

    private enum Phase {
        IDLE,
        WAIT,
        REAL_OUT,
        REAL_WAIT,
        ATTACK,
        SR_HIT
    }

    private final Setting mode = setting(Setting.enumeration("Mode", PACKET,
            List.of(PACKET, REAL, SUPER_REAL)));
    private final Setting direction = setting(Setting.enumeration("Direction", "Left",
            List.of("Left", "Right", "Random", "Strafe")));
    private final Setting angle = setting(Setting.decimal("Angle", 90.0, 10.0, 180.0));
    private final Setting humanError = setting(Setting.decimal("Human error", 3.0, 0.0, 5.0,
            this::isRealMode));
    private final Setting turnSpeed = setting(Setting.integer("Turn speed", 1200, 60, 7200));
    private final Setting sprintHit = setting(Setting.bool("Sprint hit", true));
    private final Setting onlySprinting = setting(Setting.bool("Only while sprinting", false,
            () -> !sprintHit.getBool()));

    private final Random random = new Random();

    private Phase phase = Phase.IDLE;
    private Object pendingTarget;
    private float aimYaw;
    private float aimPitch;
    private float attackYaw;
    private float attackPitch;
    private float sideYaw;
    private float animationFromYaw;
    private float animationFromPitch;
    private float animationToYaw;
    private float animationDurationMs;
    private long animationStartNanos;
    private float pathNoise;
    private float pitchNoise;
    private boolean bypass;
    private int waitTicks;
    /** Safety counter so a lost target cannot leave the module stuck. */
    private int phaseTicks;
    /** True when the module is holding the player's sprint key down. */
    private boolean sprintKeyForced;
    /** True when the module is holding the player's forward key down. */
    private boolean forwardKeyForced;
    /** Ticks spent waiting for the side-angle movement packet before the hit. */
    private int sideWaitTicks;
    /** Extra ticks the side angle stays on the camera before the hit. */
    private int sideHoldTicks;
    /** True when the click-tick sprint command was built and sent. */
    private boolean sprintCommandSent;

    private static final int FLICK_OUT = 1;
    private static final int FLICK_BACK = 2;
    /** Visual-only turn after a real sprint hit: 0 off, 1 out, 2 back. */
    private int flickStage;
    private float flickFromYaw;
    private float flickToYaw;
    private float flickFromPitch;
    private float flickToPitch;
    private long flickStartNanos;
    private float flickDurationMs;
    /** Sprint state before the click, so a forced sprint can be undone. */
    private Boolean sprintBefore;


    // Super Real flick: a mouse-only slide, with no look packet in this mode.
    private float sidePitch;
    /** True once a movement packet has carried the side angle to the server. */
    private boolean sideSent;
    /** True when the last direct sprint start command was built and sent. */
    private boolean lastSprintCommand;
    /** True after a Super Real click until its deferred attack sends its own swing. */
    private boolean suppressClickSwing;
    /** Tick on which a dropped click's leftover swing packet must be dropped. */
    private int dropSuppressTick = -1;
    /** Client tick counter for one-tick packet drops. */
    private int clientTicks;

    public AutoKbDisplace() {
        super("AutoKbDisplace", Category.COMBAT);
        INSTANCE = this;
        Bl.bus().subscribe(this, FrameEvent.class, event -> {
            if (enabled) {
                frame(event.nanos);
            }
        });
        // The click tick's movement packet carries the side angle. The hit
        // waits for this event so it never goes out before the server has it.
        // The camera check keeps a movement call that sends nothing from
        // counting as a side-angle packet.
        Bl.bus().subscribe(this, SendPositionEvent.class, event -> {
            if (phase == Phase.SR_HIT && sprintHit.getBool() && sprintCommandSent) {
                // The game checks sprint again just before it sends movement.
                // Pressing W into the target can stop the client sprint for
                // that tick and send STOP right after the click-tick START.
                // Hold the sprint state through this movement packet instead.
                Object player = Reflect.player();
                if (player != null) {
                    Reflect.invoke(player, "setSprinting", true);
                    Reflect.setFieldAny(player, true, "lastSprinting", "wasSprinting");
                }
            }
            if (phase == Phase.SR_HIT
                    && Math.abs(wrapDegrees(sideYaw - Reflect.yaw())) <= 1.0f) {
                sideSent = true;
            }
        });
    }

    /**
     * @return true when this module has taken ownership of the click. The hit
     *         is sent after the side angle has reached the server.
     */
    public boolean beforeAttack(Object player, Object target) {
        if (bypass || !enabled || player == null || target == null) {
            return false;
        }
        if (phase != Phase.IDLE) {
            // The owed hit still goes out; point it at the newest click.
            pendingTarget = target;
            return true;
        }
        if (SUPER_REAL.equals(mode.getEnum())) {
            // Super Real holds W and starts the sprint on the click tick, so
            // the client's own packets carry the sprint to the server before
            // the attack goes out on the next tick.
            if (!attackReady(player)) {
                // A half-charged hit resets the cooldown and makes the next
                // hit wait. Drop this click instead; the cooldown keeps
                // filling and the next click lands at full charge. Vanilla
                // still swings after this cancelled click, so drop that swing
                // packet too: on the server a swing resets the attack charge.
                dropSuppressTick = clientTicks;
                bl.AgentLog.info("[Bald Agent] KB displace click dropped: cooldown");
                return true;
            }
            if (!sprintHit.getBool() && onlySprinting.getBool() && !isSprinting(player)) {
                // Sprint hits only, and the player is not sprinting: let the
                // normal click through instead of displacing it.
                return false;
            }
            float srOffset = offset(player);
            if (Float.isNaN(srOffset)) {
                return false;
            }
            aimYaw = Reflect.yaw();
            aimPitch = Reflect.pitch();
            float[] srAngles = targetAngles(player, target);
            attackYaw = srAngles[0];
            attackPitch = srAngles[1];
            sideYaw = normalize(attackYaw + srOffset + humanJitter());
            pendingTarget = target;
            // The click is cancelled here, but the game still sends its own
            // hand-swing packet after the hook returns. On the server a swing
            // resets the attack charge, so drop every swing until the deferred
            // attack sends its attack packet and its own swing.
            suppressClickSwing = true;
            // W keeps the player moving into the hit. The sprint command goes
            // out on the click tick, a full tick before the attack, so the
            // server has the sprint first. A command that shares the attack
            // tick breaks packet order on strict servers.
            pressForwardKey();
            startClickSprint(player);
            beginSuperReal();
            return true;
        }
        // Only while sprinting applies to the player's own sprint. When Sprint
        // hit is on the module starts the sprint itself, so this gate must not
        // stop it while the player stands still.
        if (!sprintHit.getBool() && onlySprinting.getBool() && !isSprinting(player)) {
            return false;
        }
        float offset = offset(player);
        if (Float.isNaN(offset)) {
            return false;
        }
        aimYaw = Reflect.yaw();
        aimPitch = Reflect.pitch();
        float[] attackAngles = targetAngles(player, target);
        attackYaw = attackAngles[0];
        attackPitch = attackAngles[1];
        if (isSprinting(player)) {
            // The player is already sprinting, so their own click is a real
            // sprint hit. Do not delay it: send the side look first so the
            // server uses the side angle for the knockback, then let the
            // vanilla attack go out immediately. The camera slide is visual
            // only and runs over the next frames, so it does not stop you.
            sideYaw = normalize(attackYaw + offset);
            sendLook(player, sideYaw, aimPitch);
            beginVisualFlick();
            return false;
        }
        if (sprintHit.getBool()) {
            sprintBefore = isSprinting(player);
            // Start the sprint now, before the hit, so the server already has
            // the sprint state when the attack arrives. If the player is
            // already sprinting, send nothing: the hit uses their own sprint.
            if (!sprintBefore) {
                // Use the player's own sprint keybinding, whatever key it is
                // bound to (Caps Lock included), so the client starts the
                // sprint through its normal input instead of a fake packet.
                pressSprintKey();
            }
        }

        if (PACKET.equals(mode.getEnum())) {
            // The flick. This tick's movement packet carries the side angle;
            // the hit waits two ticks so the server has it before the attack.
            sideYaw = normalize(attackYaw + offset);
            Reflect.applyRotation(sideYaw, aimPitch);
            pendingTarget = target;
            waitTicks = 0;
            phase = Phase.WAIT;
            return true;
        }

        float error = (random.nextFloat() * 2.0f - 1.0f) * (float) humanError.getDouble();
        // Offset from the line to the target, not from wherever the camera was:
        // the server's knockback is computed from this yaw, so the deflection is
        // always sideways relative to the target even when the click came from
        // an aura or a triggerbot that was not already aiming at it.
        sideYaw = normalize(attackYaw + offset + error);
        beginRealOut();
        pendingTarget = target;
        return true;
    }

    /** True while the module owns the camera, so other aim modules do not fight it. */
    public boolean isTurning() {
        return phase != Phase.IDLE;
    }

    @Override
    protected void onTick() {
        clientTicks++;
        if (phase != Phase.IDLE && ++phaseTicks > 100) {
            // About five seconds with no hit. A dead target or a charge that
            // never fills must not keep eating every later click.
            bl.AgentLog.info("[Bald Agent] KB displace flick timeout: phase=" + phase);
            restore();
            return;
        }
        switch (phase) {
            case WAIT -> {
                // Wait until a movement packet has carried the side yaw.
                if (++waitTicks >= 2) {
                    attackNow(true);
                }
            }
            case SR_HIT -> {
                // The side angle must be on the server before the hit. The
                // movement packet at the end of the click tick carries it, so
                // this is normally true on the very next tick: one tick, or
                // about 50 ms, after the click.
                if (!sideSent) {
                    if (sideWaitTicks++ < 3) {
                        return;
                    }
                    // No movement packet carried the side angle, so a hit now
                    // would have no side knockback. Drop it instead.
                    bl.AgentLog.info("[Bald Agent] KB displace click dropped: no side packet");
                    restore();
                    return;
                }
                if (sideHoldTicks > 0) {
                    // The side flick stays a moment longer, at the speed the
                    // Turn speed setting asks for, then the mouse comes back
                    // to the body for the hit.
                    sideHoldTicks--;
                    return;
                }
                Object livePlayer = Reflect.player();
                float[] live = pendingTarget == null
                        ? new float[] { attackYaw, attackPitch }
                        : targetAngles(livePlayer, pendingTarget);
                if (!aimMouseExactly(live[0], live[1])) {
                    // A lost mouse path must not turn into a lost click. The
                    // attack still goes out at the current angle.
                    bl.AgentLog.info("[Bald Agent] KB displace aim short: want="
                            + live[0] + " got=" + Reflect.yaw());
                }
                attackYaw = live[0];
                attackPitch = live[1];
                if (livePlayer == null || !attackReady(livePlayer)) {
                    // Another attack used the bar between the click and this
                    // tick. A weak hit would not get the sprint knockback.
                    bl.AgentLog.info("[Bald Agent] KB displace click dropped: bar at hit");
                    finish();
                    return;
                }
                // The server already has the sprint from the click tick. If
                // the client lost its own flag, restore only the local state:
                // a sprint command in the attack tick is invalid packet order.
                if (sprintHit.getBool() && !isSprinting(livePlayer)) {
                    pressSprintKey();
                    Reflect.invoke(livePlayer, "setSprinting", true);
                    if (sprintCommandSent) {
                        Reflect.setFieldAny(livePlayer, true, "lastSprinting", "wasSprinting");
                    }
                }
                attackNow(false);
            }
            case REAL_OUT -> {
                // A broken or paused render loop must not swallow the hit.
                if (animationStartNanos != 0L && System.nanoTime() - animationStartNanos
                        > (long) (animationDurationMs * 1_000_000.0) + 250_000_000L) {
                    applyMouseTo(sideYaw, aimPitch);
                    if (Math.abs(wrapDegrees(sideYaw - Reflect.yaw())) > 0.3f) {
                        // A slow frame left the slide short. The movement
                        // packet of this tick must carry the full side angle.
                        Reflect.applyRotation(sideYaw, aimPitch);
                    }
                    phase = Phase.REAL_WAIT;
                }
            }
            case REAL_WAIT -> {
                // The slide is done. This tick's movement packet carries the
                // exact side angle; hit on the next tick.
                applyMouseTo(sideYaw, aimPitch);
                if (Math.abs(wrapDegrees(sideYaw - Reflect.yaw())) > 0.3f) {
                    Reflect.applyRotation(sideYaw, aimPitch);
                }
                phase = Phase.ATTACK;
            }
            case ATTACK -> attackNow(true);
            default -> {
            }
        }
    }

    @Override
    protected void onDisable() {
        pendingTarget = null;
        dropSuppressTick = -1;
        restore();
    }

    /**
     * Entry point for the outgoing-packet hook. A cancelled Super Real click
     * must not send its leftover hand swing, because the server resets the
     * attack charge on a swing and the deferred hit would lose its sprint
     * bonus. The deferred hit's own swing is allowed once the swing is re-enabled.
     */
    public boolean shouldSuppressSwing(Object packet) {
        if (!enabled || packet == null) {
            return false;
        }
        if (!suppressClickSwing && dropSuppressTick != clientTicks) {
            return false;
        }
        return Types.isInstanceOf(packet, "net/minecraft/network/packet/c2s/play/HandSwingC2SPacket");
    }

    private void frame(long now) {
        if (phase == Phase.REAL_OUT) {
            frameRealOut(now);
        }
        frameVisualFlick(now);
    }

    private boolean isRealMode() {
        String current = mode.getEnum();
        return REAL.equals(current) || SUPER_REAL.equals(current);
    }

    /**
     * Super Real flick setup. The side angle is put on the camera in the same
     * call as the click: it has to be there before the tick's movement packet,
     * so the server has it when the hit goes out on the next tick. A real
     * mouse cannot do it faster than that.
     */
    private void beginSuperReal() {
        sidePitch = clampPitch(aimPitch + (random.nextFloat() * 2.0f - 1.0f) * 0.3f);
        // The old overshoot and tremor are gone: they needed extra frames, and
        // those frames are the delay the click cannot afford. The random jitter
        // already in sideYaw keeps each flick a little different.
        aimMouseExactly(sideYaw, sidePitch);
        sideSent = false;
        sideWaitTicks = 0;
        // Turn speed sets how long the side angle stays on the camera in Super
        // Real. 7200 is the fastest, with no extra ticks; lower values hold
        // the flick for up to two ticks before the mouse returns to the body.
        sideHoldTicks = Math.max(0, (7200 - turnSpeed.getInt()) / 2400);
        phaseTicks = 0;
        phase = Phase.SR_HIT;
        bl.AgentLog.info("[Bald Agent] KB displace flick: side=" + sideYaw
                + " angle=" + angle.getDouble() + " hold=" + sideHoldTicks
                + " instant=true");
    }

    /** A different small aim error on every click, in degrees. */
    private float humanJitter() {
        float spread = Math.max(0.35f, (float) humanError.getDouble() * 0.55f);
        return (random.nextFloat() * 2.0f - 1.0f) * spread;
    }

    /** Starts the smooth camera turn that follows a real sprint hit. */
    private void beginVisualFlick() {
        flickFromYaw = Reflect.yaw();
        flickFromPitch = Reflect.pitch();
        flickToYaw = sideYaw;
        flickToPitch = clampPitch(aimPitch);
        flickDurationMs = flickDuration(flickFromYaw, flickToYaw);
        flickStartNanos = System.nanoTime();
        flickStage = FLICK_OUT;
    }

    /** Out and back, using the Turn speed slider, but always short and smooth. */
    private float flickDuration(float fromYaw, float toYaw) {
        float degrees = Math.abs(wrapDegrees(toYaw - fromYaw));
        double speed = Math.max(60.0, turnSpeed.getInt());
        double duration = degrees / speed * 1000.0;
        return (float) Math.max(30.0, Math.min(250.0, duration));
    }

    private void frameVisualFlick(long now) {
        if (flickStage == 0) {
            return;
        }
        float progress = Math.min(1.0f,
                (now - flickStartNanos) / 1_000_000.0f / Math.max(1.0f, flickDurationMs));
        float eased = smoothStep(progress);
        if (flickStage == FLICK_OUT) {
            applyMouseTo(lerpAngle(flickFromYaw, flickToYaw, eased),
                    flickFromPitch + (flickToPitch - flickFromPitch) * eased);
            if (progress >= 1.0f) {
                applyMouseTo(flickToYaw, flickToPitch);
                flickFromYaw = flickToYaw;
                flickFromPitch = flickToPitch;
                flickToYaw = aimYaw;
                flickToPitch = aimPitch;
                // The way back is slower so it reads as a turn, not a snap.
                flickDurationMs *= 1.35f;
                flickStartNanos = now;
                flickStage = FLICK_BACK;
            }
            return;
        }
        applyMouseTo(lerpAngle(flickFromYaw, flickToYaw, eased),
                flickFromPitch + (flickToPitch - flickFromPitch) * eased);
        if (progress >= 1.0f) {
            applyMouseTo(aimYaw, aimPitch);
            flickStage = 0;
        }
    }

    private void frameRealOut(long now) {
        float progress = progress(now);
        if (progress >= 1.0f) {
            // The per-frame mouse cap can need a few extra frames on a very
            // high Turn speed. Only hand over once the camera is really there.
            applyMouseTo(sideYaw, aimPitch);
            if (Math.abs(wrapDegrees(sideYaw - Reflect.yaw())) <= 0.3f) {
                phase = Phase.REAL_WAIT;
            }
            return;
        }
        float eased = smoothStep(progress);
        float fade = (float) Math.sin(Math.PI * progress);
        float yaw = lerpAngle(animationFromYaw, animationToYaw, eased) + pathNoise * fade;
        float pitch = aimPitch + pitchNoise * fade;
        applyMouseTo(yaw, pitch);
    }

    private void beginRealOut() {
        animationFromYaw = aimYaw;
        animationFromPitch = aimPitch;
        animationToYaw = sideYaw;
        animationStartNanos = System.nanoTime();
        animationDurationMs = realDuration(aimYaw, sideYaw);
        pathNoise = (random.nextFloat() * 2.0f - 1.0f) * 1.2f;
        pitchNoise = (random.nextFloat() * 2.0f - 1.0f) * 0.45f;
        phase = Phase.REAL_OUT;
    }

    /**
     * Real mode's duration comes from the Turn speed slider in degrees per
     * second. Randomized timing keeps two flicks from having identical lengths.
     */
    private float realDuration(float fromYaw, float toYaw) {
        float degrees = Math.abs(wrapDegrees(toYaw - fromYaw));
        double speed = Math.max(30.0, turnSpeed.getInt());
        double duration = degrees / speed * 1000.0;
        duration *= 0.85 + random.nextDouble() * 0.30;
        // At the top of the slider a 90-degree flick is about 12 ms. Keep a
        // small floor so the frame loop still has a value instead of 0 ms.
        return (float) Math.max(10.0, duration);
    }

    private float progress(long now) {
        if (animationDurationMs <= 0.0f) {
            return 1.0f;
        }
        float elapsedMs = (now - animationStartNanos) / 1_000_000.0f;
        if (!(elapsedMs > 0.0f)) {
            return 0.0f;
        }
        return Math.min(1.0f, elapsedMs / animationDurationMs);
    }

    /**
     * Drives the camera one frame toward the requested look. This goes through
     * the same method mouse input uses, so sensitivity, pitch clamping and the
     * previous-render rotation all stay in sync with a real mouse slide.
     */
    private void applyMouseTo(float yaw, float pitch) {
        float targetYaw = normalize(yaw);
        float targetPitch = clampPitch(pitch);
        float yawDelta = wrapDegrees(targetYaw - Reflect.yaw());
        float pitchDelta = targetPitch - Reflect.pitch();
        if (Math.abs(yawDelta) < 0.001f && Math.abs(pitchDelta) < 0.001f) {
            return;
        }
        // A stutter or a paused render loop must not turn the flick into one
        // screen-sized snap. 25 degrees on a 60 fps frame is already a fast
        // human mouse move (1500 deg/s).
        float maxStep = 25.0f;
        yawDelta = Math.max(-maxStep, Math.min(maxStep, yawDelta));
        pitchDelta = Math.max(-maxStep, Math.min(maxStep, pitchDelta));
        Reflect.applyMouseDelta(yawDelta, pitchDelta);
    }

    /**
     * Moves the mouse onto an exact angle using only the game's mouse path.
     * Each pass is capped like a fast mouse slide, so a long return takes a few
     * passes inside the same tick.
     */
    private boolean aimMouseExactly(float yaw, float pitch) {
        float targetYaw = normalize(yaw);
        float targetPitch = clampPitch(pitch);
        // A low mouse sensitivity scales every step down, so a fixed small
        // pass count can stop short of the angle. These passes all happen in
        // one tick and are invisible to the server.
        for (int pass = 0; pass < 64; pass++) {
            float yawDelta = wrapDegrees(targetYaw - Reflect.yaw());
            float pitchDelta = targetPitch - Reflect.pitch();
            if (Math.abs(yawDelta) <= 0.02f && Math.abs(pitchDelta) <= 0.02f) {
                return true;
            }
            applyMouseTo(targetYaw, targetPitch);
        }
        return Math.abs(wrapDegrees(targetYaw - Reflect.yaw())) <= 0.15f
                && Math.abs(targetPitch - Reflect.pitch()) <= 0.15f;
    }

    /**
     * Clicks the owed hit through the game's normal attack. Super Real puts the
     * mouse exactly on the target first, so the click lands; Packet and Real
     * modes snap onto the target as before.
     */
    private void attackNow(boolean snapBack) {
        Object player = Reflect.player();
        if (player == null || pendingTarget == null || !enabled) {
            finish();
            return;
        }
        if (snapBack) {
            // Packet and Real modes wait for a full attack bar. Their Sprint
            // hit setting starts a sprint when the player is not sprinting.
            if (!attackReady(player)) {
                return;
            }
            if (sprintHit.getBool()) {
                if (!isSprinting(player)) {
                    startSprint(player);
                }
                bl.AgentLog.info("[Bald Agent] KB displace hit: sprint=" + isSprinting(player)
                        + " side=" + sideYaw);
            }
        } else {
            // Super Real sends the game's normal attack. The sprint started on
            // the click tick, so the server had its own sprint command before
            // this attack packet.
            bl.AgentLog.info("[Bald Agent] KB displace click: sprint=" + isSprinting(player)
                    + " lastSprinting=" + Reflect.getFieldAny(player, "lastSprinting", "wasSprinting")
                    + " cmd=" + lastSprintCommand
                    + " item=" + Interactions.heldItemId(player)
                    + sprintState(player)
                    + " side=" + sideYaw + " aim=" + attackYaw + "/" + attackPitch);
        }
        executeDeferredAttack(snapBack);
        finish();
    }

    /** Sends a rotation-only movement packet so the server has the side angle. */
    private static void sendLook(Object player, float yaw, float pitch) {
        Object packet = Packets.look(yaw, pitch, Worlds.onGround(player),
                Boolean.TRUE.equals(Reflect.getField(player, "horizontalCollision")));
        Packets.send(packet);
    }

    /**
     * Starts the sprint on the click tick, the way a player does before a hit.
     * An already-sprinting player gets STOP then START, because the last
     * sprint hit cleared the server's sprint while the client kept its own
     * flag. The game's own last-sent flag is kept in sync, so the movement
     * packet at the end of the tick does not send a duplicate command.
     */
    private void startClickSprint(Object player) {
        if (!sprintHit.getBool()) {
            return;
        }
        sprintBefore = isSprinting(player);
        pressSprintKey();
        Reflect.invoke(player, "setSprinting", true);
        // A sprint hit clears the server's sprint while the client keeps its
        // own flag (MC-69459). The next START then looks like a duplicate to
        // strict servers and anticheats, and is dropped. Resetting with STOP
        // then START makes the server and its checks accept the sprint again.
        // The client's last-sent flag is updated too, so the game does not
        // send a second copy at the end of this tick.
        boolean sent;
        if (Boolean.TRUE.equals(sprintBefore)) {
            boolean stopped = sendSprintCommand(player, false);
            boolean started = sendSprintCommand(player, true);
            sent = stopped && started;
        } else {
            sent = sendSprintCommand(player, true);
            if (!sent) {
                // Fallback for a changed runtime: let the game send its own
                // START, as if the flag had just changed.
                Reflect.setFieldAny(player, false, "lastSprinting", "wasSprinting");
                sent = Reflect.invoke(player, "sendSprintingPacket") && isSprinting(player);
            }
        }
        sprintCommandSent = sent;
        lastSprintCommand = sent;
        bl.AgentLog.info("[Bald Agent] KB displace click sprint: sent=" + sent
                + " before=" + sprintBefore
                + " keyHeld=" + isSprintKeyHeld()
                + " sprinting=" + isSprinting(player));
    }

    /** Sends one sprint command and keeps the client's last-sent state in sync. */
    private static boolean sendSprintCommand(Object player, boolean start) {
        if (AntiHunger.hidesSprint() && start) {
            // AntiHunger drops sprint starts. Let each deliberate one pass.
            AntiHunger.allowSprintPacket();
        }
        boolean sent = Packets.sprint(start);
        if (sent) {
            Reflect.setFieldAny(player, start, "lastSprinting", "wasSprinting");
        }
        return sent;
    }

    /**
     * Starts a sprint through the player's own sprint keybinding. The game then
     * sends START_SPRINTING itself, exactly as if the player had held the key.
     */
    private void startSprint(Object player) {
        boolean wasSprinting = isSprinting(player);
        pressSprintKey();
        Reflect.invoke(player, "setSprinting", true);
        if (AntiHunger.hidesSprint()) {
            // AntiHunger drops outgoing sprint commands. Let this one through
            // before the game sends it, or the server never learns the sprint.
            AntiHunger.allowSprintPacket();
        }
        // The game sends START_SPRINTING from here, but only when it thinks
        // the server has a different state. The hit sends one more command
        // itself, right before the attack.
        boolean sent = Reflect.invoke(player, "sendSprintingPacket");
        if (!sent) {
            // The player method may be missing on a partial patch. Send the
            // sprint command directly so the server still sees a sprint hit.
            sent = Packets.sprint(true);
        }
        if (!wasSprinting) {
            bl.AgentLog.info("[Bald Agent] KB displace sprint start: sent=" + sent
                    + " keyHeld=" + isSprintKeyHeld());
        }
    }

    /** Everything the game checks before it lets the player keep sprinting. */
    private static String sprintState(Object player) {
        Object input = Reflect.getField(player, "input");
        Object foodData = Reflect.call(player, "getFoodData");
        Object foodLevel = Reflect.call(foodData, "getFoodLevel");
        return " food=" + (foodLevel instanceof Number number ? number.intValue() : -1)
                + " w=" + Reflect.call(input, "hasForwardImpulse")
                + " sprintKey=" + isSprintKeyHeld()
                + " ground=" + Worlds.onGround(player)
                + " fly=" + Reflect.call(player, "isFallFlying")
                + " swim=" + Reflect.call(player, "isSwimming")
                + " ride=" + Reflect.call(player, "isPassenger")
                + " use=" + Reflect.call(player, "isUsingItem")
                + serverState();
    }

    /** In singleplayer, reads the server player's own sprint and attack charge. */
    private static String serverState() {
        Object serverPlayer = serverPlayer();
        if (serverPlayer == null) {
            return " server=multi";
        }
        return " serverSprint=" + Reflect.call(serverPlayer, "isSprinting")
                + " serverScale=" + Reflect.call(serverPlayer, "getAttackStrengthScale", 0.5f);
    }

    /** The integrated server player in singleplayer, or null on a server. */
    private static Object serverPlayer() {
        Object minecraft = Reflect.instance();
        Object server = Reflect.call(minecraft, "getSingleplayerServer");
        if (server == null) {
            return null;
        }
        Object playerList = Reflect.call(server, "getPlayerList");
        Object players = Reflect.call(playerList, "getPlayers");
        if (players instanceof java.util.List<?> list && !list.isEmpty()) {
            return list.get(0);
        }
        return null;
    }

    /** The sprint keybinding from the game options, matching the player's key. */
    private static Object sprintBinding() {
        Object minecraft = Reflect.instance();
        Object options = minecraft == null ? null : Reflect.getField(minecraft, "options");
        return options == null ? null : Reflect.getFieldAny(options, "sprintKey", "keySprint");
    }

    private static boolean isSprintKeyHeld() {
        return Boolean.TRUE.equals(Reflect.call(sprintBinding(), "isPressed"));
    }

    /** The forward keybinding from the game options, matching the player's key. */
    private static Object forwardBinding() {
        Object minecraft = Reflect.instance();
        Object options = minecraft == null ? null : Reflect.getField(minecraft, "options");
        return options == null ? null : Reflect.getFieldAny(options, "keyUp", "forwardKey");
    }

    private static boolean isForwardKeyHeld() {
        return Boolean.TRUE.equals(Reflect.call(forwardBinding(), "isPressed"));
    }

    /** Holds the sprint key down until the hit is done. */
    private void pressSprintKey() {
        if (isSprintKeyHeld()) {
            return;
        }
        Object key = sprintBinding();
        if (key == null) {
            return;
        }
        // The game reads the isDown field. Set that field first; the named
        // method is only a fallback.
        if (Reflect.setField(key, "isDown", true) || Reflect.invoke(key, "setPressed", true)) {
            sprintKeyForced = true;
        }
    }

    private void releaseSprintKey() {
        if (!sprintKeyForced) {
            return;
        }
        sprintKeyForced = false;
        Object key = sprintBinding();
        if (key != null) {
            Reflect.setField(key, "isDown", false);
            Reflect.invoke(key, "setPressed", false);
        }
    }

    /** Holds W down until the hit is done, so the client keeps sprinting. */
    private void pressForwardKey() {
        if (isForwardKeyHeld()) {
            return;
        }
        Object key = forwardBinding();
        if (key == null) {
            return;
        }
        if (Reflect.setField(key, "isDown", true) || Reflect.invoke(key, "setPressed", true)) {
            forwardKeyForced = true;
        }
    }

    private void releaseForwardKey() {
        if (!forwardKeyForced) {
            return;
        }
        forwardKeyForced = false;
        Object key = forwardBinding();
        if (key != null) {
            Reflect.setField(key, "isDown", false);
            Reflect.invoke(key, "setPressed", false);
        }
    }

    private boolean executeDeferredAttack(boolean snapBack) {
        Object player = Reflect.player();
        Object target = pendingTarget;
        if (player == null || target == null || !enabled) {
            return false;
        }
        // Recompute the face angle at the moment the hit actually goes out;
        // the target may have moved during the turn animation.
        float[] attackAngles = targetAngles(player, target);
        attackYaw = attackAngles[0];
        attackPitch = attackAngles[1];
        if (snapBack) {
            // Packet and Real modes snap onto the target before the hit so the
            // movement packet after the attack carries the target angle again.
            Reflect.applyRotation(attackYaw, attackPitch);
        }
        // Mace fall spoofing was skipped when the click was deferred; run it
        // now, after the previous movement packet, immediately before the hit.
        MaceKill maceKill = MaceKill.INSTANCE;
        MaceDMG maceDmg = MaceDMG.INSTANCE;
        boolean killEnabled = maceKill != null && maceKill.enabled;
        boolean damageEnabled = maceDmg != null && maceDmg.enabled;
        if (killEnabled || damageEnabled) {
            int height = 0;
            if (killEnabled) {
                height = Math.max(height, maceKill.spoofHeight(player));
            }
            if (damageEnabled) {
                height = Math.max(height, maceDmg.spoofHeight(player));
            }
            if (height > 0) {
                MaceKill.spoofFall(player, height);
            }
        }
        Object gameMode = Interactions.gameMode();
        if (gameMode == null) {
            return false;
        }
        boolean hit;
        try {
            hit = Interactions.attack(player, target, gameMode);
        } catch (Throwable ignored) {
            hit = false;
        }
        if (!hit) {
            // The renamed original entry point can be missing after a partial
            // patch. Re-enter the normal stub with AutoKb bypassed so the
            // vanilla attack still goes out instead of dropping the click.
            bypass = true;
            try {
                hit = Reflect.invoke(gameMode, "attack", player, target);
            } catch (Throwable ignored) {
                hit = false;
            } finally {
                bypass = false;
            }
        }
        bl.AgentLog.info("[Bald Agent] KB displace attack: target="
                + Worlds.entityTypeId(target) + " hit=" + hit
                + " hp=" + Worlds.health(target));
        if (!hit) {
            // Never send a bare attack packet. Only the player's own attack
            // carries the sprint state the server needs for the extra
            // knockback, so a packet hit would look like a walking hit.
            bl.AgentLog.info("[Bald Agent] KB displace attack failed; click dropped");
            return false;
        }
        // The cancelled click's swing was dropped so the server kept the full
        // attack charge for this hit. Send the one real swing now, after the
        // attack packet, so it resets the charge only after the hit.
        suppressClickSwing = false;
        Worlds.swingMainHand(player);
        // A sprint hit clears the server's sprint while a still-sprinting
        // client keeps its own flag. Reset it right after the hit (and swing)
        // so the next click is a sprint hit too, with no extra tick of delay.
        if (!snapBack && sprintHit.getBool() && sprintCommandSent
                && Boolean.TRUE.equals(sprintBefore) && isSprinting(player)) {
            boolean stopped = sendSprintCommand(player, false);
            boolean started = sendSprintCommand(player, true);
            bl.AgentLog.info("[Bald Agent] KB displace sprint rearm: stopped=" + stopped
                    + " started=" + started + " sprinting=" + isSprinting(player));
        }
        // AutoStun was armed by the click and needs its follow-up hook now that
        // the first hit has actually gone out.
        AutoStun stun = AutoStun.INSTANCE;
        if (stun != null && stun.enabled) {
            stun.afterAttack(player);
        }
        return true;
    }

    private float offset(Object player) {
        String choice = direction.getEnum();
        float value = (float) angle.getDouble();
        if ("Random".equals(choice)) {
            return random.nextBoolean() ? value : -value;
        }
        if ("Strafe".equals(choice)) {
            Object options = Reflect.getField(Reflect.instance(), "options");
            Object left = options == null ? null
                    : Reflect.getFieldAny(options, "leftKey", "keyLeft");
            Object right = options == null ? null
                    : Reflect.getFieldAny(options, "rightKey", "keyRight");
            boolean leftDown = Boolean.TRUE.equals(Reflect.call(left, "isPressed"));
            boolean rightDown = Boolean.TRUE.equals(Reflect.call(right, "isPressed"));
            if (leftDown == rightDown) {
                return Float.NaN;
            }
            return leftDown ? -value : value;
        }
        return "Right".equals(choice) ? value : -value;
    }

    private void finish() {
        phaseTicks = 0;
        if (sprintBefore != null) {
            if (!sprintBefore) {
                // The client was not sprinting before the click. Vanilla will
                // send STOP at the end of this tick because the last-sent flag
                // is still true from the click-tick START.
                Reflect.invoke(Reflect.player(), "setSprinting", false);
            }
            sprintBefore = null;
        }
        sprintCommandSent = false;
        suppressClickSwing = false;
        dropSuppressTick = -1;
        releaseSprintKey();
        releaseForwardKey();
        phase = Phase.IDLE;
        pendingTarget = null;
        sideSent = false;
        sideWaitTicks = 0;
        sideHoldTicks = 0;
        animationStartNanos = 0L;
        animationFromPitch = 0.0f;
        animationDurationMs = 0.0f;
        bypass = false;
    }

    private void restore() {
        if (flickStage != 0) {
            applyMouseTo(aimYaw, aimPitch);
        }
        if (phase != Phase.IDLE) {
            if (SUPER_REAL.equals(mode.getEnum())) {
                // Super Real never writes the camera directly.
                aimMouseExactly(aimYaw, aimPitch);
            } else {
                Reflect.applyRotation(aimYaw, aimPitch);
            }
        }
        flickStage = 0;
        finish();
    }

    private static boolean isSprinting(Object player) {
        return Boolean.TRUE.equals(Reflect.call(player, "isSprinting"));
    }

    /** The attack charge the server needs before it accepts a hit (above 0.9). */
    private static boolean attackReady(Object player) {
        Object value = Reflect.call(player, "getAttackStrengthScale", 0.5f);
        return !(value instanceof Number number) || number.floatValue() > 0.9f;
    }

    private float[] targetAngles(Object player, Object target) {
        if (player == null || target == null) {
            return new float[] { aimYaw, aimPitch };
        }
        double x = Worlds.coordinate(target, "getX", "x");
        // Just under the chin, but never higher than a player's head height:
        // an enderman or another tall mob is hit at the same height as a player.
        double y = Interactions.bodyAimY(target);
        double z = Worlds.coordinate(target, "getZ", "z");
        return Interactions.anglesTo(player, x, y, z);
    }

    private static float smoothStep(float value) {
        return value * value * (3.0f - 2.0f * value);
    }

    private static float lerpAngle(float from, float to, float amount) {
        return from + wrapDegrees(to - from) * amount;
    }

    private static float clampPitch(float pitch) {
        return Math.max(-90.0f, Math.min(90.0f, pitch));
    }

    private static float normalize(float yaw) {
        float wrapped = yaw % 360.0f;
        if (wrapped >= 180.0f) {
            wrapped -= 360.0f;
        }
        if (wrapped < -180.0f) {
            wrapped += 360.0f;
        }
        return wrapped;
    }

    private static float wrapDegrees(float degrees) {
        float wrapped = degrees % 360.0f;
        if (wrapped >= 180.0f) {
            wrapped -= 360.0f;
        }
        if (wrapped < -180.0f) {
            wrapped += 360.0f;
        }
        return wrapped;
    }
}
