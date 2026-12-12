package bl.rotation;

import bl.mc.Reflect;

/**
 * Per-frame aiming through {@code Entity.changeLookDirection}. Modules call
 * {@link #toward} from the game-render frame so the camera follows the same
 * path mouse input uses instead of jumping once per tick.
 */
public final class SmoothAim {

    /**
     * Largest turn in one rendered frame. A dropped frame or a very high Turn
     * speed would otherwise turn a single frame into a screen-sized jump; the
     * cap keeps every correction a continuous mouse-like slide.
     */
    private static final float MAX_STEP_DEGREES = 12.0f;

    private long lastNanos;

    /**
     * @param speed maximum turn rate in degrees per second
     * @param response fraction of the remaining angle to cover per frame,
     *                 capped by {@code speed} (1.0 is a full-speed turn)
     */
    public void toward(float targetYaw, float targetPitch, float speed, float response, long now) {
        Object player = Reflect.player();
        if (player == null) {
            lastNanos = now;
            return;
        }
        float dt = lastNanos == 0L ? 1.0f / 60.0f
                : (now - lastNanos) / 1_000_000_000.0f;
        lastNanos = now;
        if (!(dt > 0.0f)) {
            dt = 1.0f / 60.0f;
        }
        dt = Math.min(dt, 0.1f);

        float maxStep = Math.max(0.05f, Math.min(speed * dt, MAX_STEP_DEGREES));
        float yawError = wrap(targetYaw - Reflect.yaw());
        float pitchError = clampPitch(targetPitch) - Reflect.pitch();
        float yawStep = clamp(yawError * response, -maxStep, maxStep);
        float pitchStep = clamp(pitchError * response, -maxStep, maxStep);
        if (Math.abs(yawStep) < 0.001f && Math.abs(pitchStep) < 0.001f) {
            return;
        }
        Reflect.applyMouseDelta(yawStep, pitchStep);
    }

    public void reset() {
        lastNanos = 0L;
    }

    public static float wrap(float angle) {
        float wrapped = angle % 360.0f;
        if (wrapped >= 180.0f) {
            wrapped -= 360.0f;
        }
        if (wrapped < -180.0f) {
            wrapped += 360.0f;
        }
        return wrapped;
    }

    private static float clampPitch(float pitch) {
        return Math.max(-90.0f, Math.min(90.0f, pitch));
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }
}
