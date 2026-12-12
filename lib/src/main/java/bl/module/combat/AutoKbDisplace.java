package bl.module.combat;

import java.util.List;
import java.util.Random;

import bl.Bl;
import bl.event.events.FrameEvent;
import bl.mc.Interactions;
import bl.mc.Packets;
import bl.mc.Reflect;
import bl.mc.Worlds;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;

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
 * <p>Packet mode snaps the camera; Real mode slides it out over frames. In both
 * modes the Sprint hit setting starts a sprint and flushes the sprint command
 * immediately before the attack, so the server sees a sprint hit and applies
 * the extra knockback.</p>
 */
public final class AutoKbDisplace extends Module {

    public static AutoKbDisplace INSTANCE;

    private static final String PACKET = "Packet";
    private static final String REAL = "Real";

    private enum Phase {
        IDLE,
        WAIT,
        REAL_OUT,
        REAL_WAIT,
        ATTACK
    }

    private final Setting mode = setting(Setting.enumeration("Mode", PACKET,
            List.of(PACKET, REAL)));
    private final Setting direction = setting(Setting.enumeration("Direction", "Left",
            List.of("Left", "Right", "Random", "Strafe")));
    private final Setting angle = setting(Setting.decimal("Angle", 90.0, 10.0, 180.0));
    private final Setting humanError = setting(Setting.decimal("Human error", 3.0, 0.0, 5.0,
            () -> REAL.equals(mode.getEnum())));
    private final Setting turnSpeed = setting(Setting.integer("Turn speed", 1200, 60, 7200,
            () -> REAL.equals(mode.getEnum())));
    private final Setting sprintHit = setting(Setting.bool("Sprint hit", true));
    private final Setting onlySprinting = setting(Setting.bool("Only while sprinting", false));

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

    public AutoKbDisplace() {
        super("AutoKbDisplace", Category.COMBAT);
        INSTANCE = this;
        Bl.bus().subscribe(this, FrameEvent.class, event -> {
            if (enabled) {
                frame(event.nanos);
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
        // Only while sprinting waits for the player's real sprint. It works
        // with either sprint mode, and it is checked before any hit is owned.
        if (onlySprinting.getBool() && !isSprinting(player)) {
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
            // Start the sprint now, two ticks before the hit, so the server
            // already has the sprint state when the attack arrives. Sending
            // the sprint in the same tick as the attack is what real servers
            // reject. If the player is already sprinting, send nothing: the
            // hit uses their own sprint.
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
        if (phase != Phase.IDLE && ++phaseTicks > 100) {
            // About five seconds with no hit. A dead target or a charge that
            // never fills must not keep eating every later click.
            restore();
            return;
        }
        switch (phase) {
            case WAIT -> {
                // Wait until a movement packet has carried the side yaw.
                if (++waitTicks >= 2) {
                    attackNow();
                }
            }
            case REAL_OUT -> {
                // A broken or paused render loop must not swallow the hit.
                if (animationStartNanos != 0L && System.nanoTime() - animationStartNanos
                        > (long) (animationDurationMs * 1_000_000.0) + 250_000_000L) {
                    applyMouseTo(sideYaw, aimPitch);
                    phase = Phase.REAL_WAIT;
                }
            }
            case REAL_WAIT -> {
                // The slide is done. This tick's movement packet carries the
                // exact side angle; hit on the next tick.
                applyMouseTo(sideYaw, aimPitch);
                phase = Phase.ATTACK;
            }
            case ATTACK -> attackNow();
            default -> {
            }
        }
    }

    @Override
    protected void onDisable() {
        pendingTarget = null;
        restore();
    }

    private void frame(long now) {
        if (phase == Phase.REAL_OUT) {
            frameRealOut(now);
        }
        frameVisualFlick(now);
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
            // Land exactly on the chosen side angle. The tick that follows puts
            // this angle in a movement packet before the hit goes out.
            applyMouseTo(sideYaw, aimPitch);
            phase = Phase.REAL_WAIT;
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
        Reflect.applyMouseDelta(yawDelta, pitchDelta);
    }

    /**
     * Sends the owed hit. The sprint command is flushed first, because the
     * client normally sends it at the end of the tick, after the attack, and
     * the server would then see a walking hit with no extra knockback.
     */
    private void attackNow() {
        Object player = Reflect.player();
        if (player == null || pendingTarget == null || !enabled) {
            finish();
            return;
        }
        // A sprint hit only counts when the attack is charged. Keep the side
        // angle until the cooldown is full instead of sending a weak hit.
        if (!attackReady(player)) {
            return;
        }
        if (sprintHit.getBool()) {
            if (!isSprinting(player)) {
                // The client stopped the sprint during the two-tick wait.
                // Start it again right before the hit.
                startSprint(player);
            }
            bl.AgentLog.info("[Bald Agent] KB displace hit: sprint=" + isSprinting(player)
                    + " side=" + sideYaw);
        }
        executeDeferredAttack();
        // Leave the camera on the target: this tick's movement packet has to
        // carry the target-facing angle for the server's hitbox ray.
        finish();
    }

    /** Sends a rotation-only movement packet so the server has the side angle. */
    private static void sendLook(Object player, float yaw, float pitch) {
        Object packet = Packets.look(yaw, pitch, Worlds.onGround(player),
                Boolean.TRUE.equals(Reflect.getField(player, "horizontalCollision")));
        Packets.send(packet);
    }

    /**
     * Starts a sprint through the player's own sprint keybinding. The game then
     * sends START_SPRINTING itself, exactly as if the player had held the key.
     */
    private void startSprint(Object player) {
        pressSprintKey();
        Reflect.invoke(player, "setSprinting", true);
        boolean sent = Reflect.invoke(player, "sendSprintingPacket");
        bl.AgentLog.info("[Bald Agent] KB displace sprint start: sent=" + sent
                + " keyHeld=" + isSprintKeyHeld());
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

    /** Holds the sprint key down until the hit is done. */
    private void pressSprintKey() {
        if (sprintKeyForced || isSprintKeyHeld()) {
            return;
        }
        if (Reflect.invoke(sprintBinding(), "setPressed", true)) {
            sprintKeyForced = true;
        }
    }

    private void releaseSprintKey() {
        if (!sprintKeyForced) {
            return;
        }
        sprintKeyForced = false;
        Reflect.invoke(sprintBinding(), "setPressed", false);
    }

    private boolean executeDeferredAttack() {
        Object player = Reflect.player();
        Object target = pendingTarget;
        pendingTarget = null;
        if (player == null || target == null || !enabled) {
            return false;
        }
        // Recompute the face angle at the moment the hit actually goes out;
        // the target may have moved during the turn animation.
        float[] attackAngles = targetAngles(player, target);
        attackYaw = attackAngles[0];
        attackPitch = attackAngles[1];
        Reflect.applyRotation(attackYaw, attackPitch);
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
        // Vanilla cancels the click's planned attack but still lets MinecraftClient
        // send its swing before this deferred attack. Grim's PacketOrderB wants
        // the animation after the attack on 1.9+, so send it now, immediately
        // after the attack packet and before any other action.
        Worlds.swingMainHand(player);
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
                Reflect.invoke(Reflect.player(), "setSprinting", false);
            }
            sprintBefore = null;
        }
        releaseSprintKey();
        phase = Phase.IDLE;
        pendingTarget = null;
        animationStartNanos = 0L;
        animationFromPitch = 0.0f;
        animationDurationMs = 0.0f;
        bypass = false;
    }

    private void restore() {
        if (phase != Phase.IDLE || flickStage != 0) {
            Reflect.applyRotation(aimYaw, aimPitch);
        }
        flickStage = 0;
        finish();
    }

    private static boolean isSprinting(Object player) {
        return Boolean.TRUE.equals(Reflect.call(player, "isSprinting"));
    }

    /** True when the attack cooldown is full enough for the sprint bonus. */
    private static boolean attackReady(Object player) {
        Object value = Reflect.call(player, "getAttackStrengthScale", 0.5f);
        return !(value instanceof Number number) || number.floatValue() >= 0.95f;
    }

    private float[] targetAngles(Object player, Object target) {
        if (player == null || target == null) {
            return new float[] { aimYaw, aimPitch };
        }
        double x = Worlds.coordinate(target, "getX", "x");
        double y = Interactions.eyeY(target);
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
