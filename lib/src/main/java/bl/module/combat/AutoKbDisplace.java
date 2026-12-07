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
 * Turns the server-side look direction sideways for one attack so the knockback
 * goes where the player wants instead of straight back.
 *
 * <p>Packet mode is the server-side flick: the yaw is applied before the
 * player's tick so the normal movement packet carries it once, then the camera
 * is restored before the deferred attack. That keeps one flying packet per tick
 * for Grim's TickTimer, and the attack/next update face the target for
 * Hitboxes.</p>
 *
 * <p>Real mode is the visible turn. The camera is moved through
 * {@code Entity.changeLookDirection}, the exact method mouse input uses, once
 * per rendered frame. That advances both the live yaw and the last-rendered yaw,
 * so the view slides instead of stepping between tick angles. The slide duration
 * comes from the Turn speed setting, with a little randomized timing and path
 * noise. The attack waits until a movement packet has carried the final side
 * angle, then the camera slides back at the same speed.</p>
 */
public final class AutoKbDisplace extends Module {

    public static AutoKbDisplace INSTANCE;

    private static final String PACKET = "Packet";
    private static final String REAL = "Real";

    private enum Phase {
        IDLE,
        PACKET,
        REAL_OUT,
        REAL_ATTACK_WAIT,
        REAL_ATTACK,
        REAL_BACK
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
    private float animationToYaw;
    private float animationDurationMs;
    private long animationStartNanos;
    private float pathNoise;
    private float pitchNoise;
    private boolean bypass;
    private boolean vanillaAttack;
    private float vanillaAimYaw;
    private float vanillaAimPitch;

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
     * @return true when this module has taken ownership of the click. Packet
     *         mode sends the hit at the start of the next tick; Real mode sends
     *         it after the visible turn reaches the side angle.
     */
    public boolean beforeAttack(Object player, Object target) {
        if (bypass || !enabled || player == null || target == null) {
            return false;
        }
        if (phase != Phase.IDLE) {
            // A click before the owed hit belongs to the same attack. Once the
            // hit has landed and only the return turn remains, let a new click
            // through instead of swallowing it; afterAttack will not snap the
            // returning camera. Let that click through, but remember the
            // target-facing angle so afterAttack can send the rotation the
            // deferred hitbox check needs.
            if (phase == Phase.REAL_BACK) {
                float[] angles = targetAngles(player, target);
                vanillaAimYaw = angles[0];
                vanillaAimPitch = angles[1];
                vanillaAttack = true;
                return false;
            }
            // If the renamed original attack entry point is missing, the
            // normal attack stub can re-enter here while the owed hit is being
            // sent. The pending target is already cleared at that point, so
            // let the fallback through instead of silently swallowing it.
            return pendingTarget != null;
        }
        if (onlySprinting.getBool() && !Boolean.TRUE.equals(Reflect.call(player, "isSprinting"))) {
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

        if (PACKET.equals(mode.getEnum())) {
            // Send the side yaw only through the normal movement packet. The
            // attack waits one tick so the server has it, and the camera is
            // restored before that attack for Grim's hitbox check.
            Reflect.applyRotation(normalize(aimYaw + offset), aimPitch);
            pendingTarget = target;
            phase = Phase.PACKET;
            return true;
        }

        float error = (random.nextFloat() * 2.0f - 1.0f) * (float) humanError.getDouble();
        sideYaw = normalize(aimYaw + offset + error);
        beginRealOut();
        pendingTarget = target;
        return true;
    }

    /**
     * A deferred or visible path always sends its own attack. This hook must not
     * restore the camera: during a Real return that would teleport it away from
     * the in-progress animation.
     */
    public void afterAttack(Object player) {
        if (!vanillaAttack) {
            return;
        }
        vanillaAttack = false;
        // The click landed while the camera was still returning. The server
        // used the side angle for knockback; give its deferred hitbox check
        // the target-facing angle immediately afterwards.
        sendServerAim(player, vanillaAimYaw, vanillaAimPitch);
    }

    /** True while Real mode owns the camera, so other aim modules do not fight it. */
    public boolean isTurning() {
        return phase != Phase.IDLE;
    }

    @Override
    protected void onTick() {
        // A broken or paused render loop must not swallow the hit forever.
        if (phase == Phase.REAL_OUT && animationStartNanos != 0L
                && System.nanoTime() - animationStartNanos
                        > (long) (animationDurationMs * 1_000_000.0) + 250_000_000L) {
            applyMouseTo(sideYaw, aimPitch);
            phase = Phase.REAL_ATTACK_WAIT;
        }
        switch (phase) {
            case PACKET -> {
                // The previous movement packet carried the side yaw. Aim at the
                // target for the attack, send the post-attack face update, then
                // restore the player's original view.
                Reflect.applyRotation(attackYaw, attackPitch);
                executeDeferredAttack();
                Reflect.applyRotation(aimYaw, aimPitch);
                finish();
            }
            case REAL_ATTACK_WAIT -> {
                // The slide finished between ticks, so the last movement
                // packet may not have carried the final angle yet. Give this
                // tick's packet the exact side yaw and hit on the next tick.
                applyMouseTo(sideYaw, aimPitch);
                phase = Phase.REAL_ATTACK;
            }
            case REAL_ATTACK -> {
                // The movement packet at the end of the previous tick carried
                // the final side yaw, so the server will use that angle for
                // knockback. Aim client-side at the target for the hit check,
                // then return to the side angle before this frame is drawn.
                applyMouseTo(attackYaw, attackPitch);
                try {
                    executeDeferredAttack();
                } finally {
                    applyMouseTo(sideYaw, aimPitch);
                    beginRealBack();
                }
            }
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
        switch (phase) {
            case REAL_OUT -> frameRealOut(now);
            case REAL_BACK -> frameRealBack(now);
            default -> {
            }
        }
    }

    private void frameRealOut(long now) {
        float progress = progress(now);
        if (progress >= 1.0f) {
            // Land exactly on the chosen side angle. The tick that follows puts
            // this angle in a movement packet before the hit goes out.
            applyMouseTo(sideYaw, aimPitch);
            phase = Phase.REAL_ATTACK_WAIT;
            return;
        }
        float eased = smoothStep(progress);
        float fade = (float) Math.sin(Math.PI * progress);
        float yaw = lerpAngle(animationFromYaw, animationToYaw, eased) + pathNoise * fade;
        float pitch = aimPitch + pitchNoise * fade;
        applyMouseTo(yaw, pitch);
    }

    private void frameRealBack(long now) {
        float progress = progress(now);
        if (progress >= 1.0f) {
            applyMouseTo(aimYaw, aimPitch);
            finish();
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
        animationToYaw = sideYaw;
        animationStartNanos = System.nanoTime();
        animationDurationMs = realDuration(aimYaw, sideYaw);
        pathNoise = (random.nextFloat() * 2.0f - 1.0f) * 1.2f;
        pitchNoise = (random.nextFloat() * 2.0f - 1.0f) * 0.45f;
        phase = Phase.REAL_OUT;
    }

    private void beginRealBack() {
        animationFromYaw = sideYaw;
        animationToYaw = aimYaw;
        animationStartNanos = System.nanoTime();
        animationDurationMs = realDuration(sideYaw, aimYaw);
        // Deliberately different noise and timing from the outward slide.
        pathNoise = (random.nextFloat() * 2.0f - 1.0f) * 0.9f;
        pitchNoise = (random.nextFloat() * 2.0f - 1.0f) * 0.3f;
        phase = Phase.REAL_BACK;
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
        if (!hit) {
            // Last resort: send the interact/attack packet directly. The
            // server accepts it even when the client attack entry point is not
            // available on this runtime.
            boolean sneaking = Boolean.TRUE.equals(Reflect.call(player, "isSneaking"));
            hit = Packets.attackEntity(target, sneaking);
        }
        if (!hit) {
            return false;
        }
        // Grim evaluates the hitbox on the next movement update, using the
        // rotation it has at that point. The attack used the side angle for
        // knockback, so send the target-facing look now, before the normal
        // tick packet puts the side angle back.
        sendServerAim(player, attackYaw, attackPitch);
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
        phase = Phase.IDLE;
        pendingTarget = null;
        animationStartNanos = 0L;
        animationDurationMs = 0.0f;
        bypass = false;
        vanillaAttack = false;
    }

    private void restore() {
        if (phase != Phase.IDLE) {
            Reflect.applyRotation(aimYaw, aimPitch);
        }
        finish();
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

    /**
     * Sends a rotation-only update without changing the rendered camera. The
     * server uses this for its deferred hitbox ray, while the attack itself
     * has already used the side yaw for knockback.
     */
    private void sendServerAim(Object player, float yaw, float pitch) {
        if (player == null) {
            return;
        }
        Object collision = Reflect.getField(player, "horizontalCollision");
        Packets.send(Packets.look(normalize(yaw), clampPitch(pitch),
                Worlds.onGround(player), collision instanceof Boolean value && value));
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
