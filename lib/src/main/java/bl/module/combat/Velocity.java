package bl.module.combat;

import java.util.List;
import java.util.Random;

import bl.Bl;
import bl.event.events.ReceiveMotionEvent;
import bl.mc.Worlds;
import bl.mc.Reflect;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;
import bl.packet.PacketUtil;

public final class Velocity extends Module {

    public static Velocity INSTANCE;

    /*
     * Jump reset in 1.21 is the vanilla MC-259487 behaviour, not a server-side
     * knockback modifier. LivingEntity.knockback halves your current horizontal
     * velocity and subtracts its impulse. A sprint jump then adds 0.2 in the
     * facing direction (LivingEntity.jumpFromGround). If the jump runs on the
     * first tick after the velocity is applied, that 0.2 largely cancels the
     * knockback. A non-sprint jump adds no horizontal impulse, which is why the
     * old code could press jump and still take full knockback.
     *
     * Timing: the velocity packet is handled at the end of Minecraft.tick. The
     * module now runs at the head of the next tick, so it sees the new velocity
     * before that tick's player input is read. Pressing jump here is the same
     * tick as the first movement with the knockback.
     *
     * The swing cue compensates for latency: an opponent's swing animation can
     * arrive before the hit, so a jump sent at that moment reaches the server
     * near the attack tick. It is only a chance, because a swing can miss.
     */
    private final Setting mode = setting(Setting.enumeration("Velocity mode", "Jump reset",
            List.of("Jump reset", "Reduce knockback")));
    private final Setting jumpDelay = setting(Setting.integer("Jump delay", 0, 0, 3,
            this::jumpReset));
    private final Setting jitter = setting(Setting.integer("Timing jitter", 1, 0, 3,
            this::jumpReset));
    private final Setting successChance = setting(Setting.integer("Success chance", 90, 1, 100,
            this::jumpReset));
    private final Setting sprintReset = setting(Setting.bool("Sprint for reset", true,
            this::jumpReset));
    private final Setting anticipate = setting(Setting.bool("Anticipate swings", true,
            this::jumpReset));
    private final Setting anticipateRange = setting(Setting.decimal("Anticipate range", 4.5, 2.0, 6.0,
            () -> jumpReset() && anticipate.getBool()));
    private final Setting anticipationChance = setting(Setting.integer("Anticipate chance", 70, 1, 100,
            () -> jumpReset() && anticipate.getBool()));
    private final Setting horizontal = setting(Setting.decimal("Horizontal knockback", 0.7, 0.0, 1.0,
            () -> !jumpReset()));
    private final Setting vertical = setting(Setting.decimal("Vertical knockback", 0.85, 0.0, 1.0,
            () -> !jumpReset()));
    private final Setting variance = setting(Setting.decimal("Knockback variance", 0.08, 0.0, 0.3,
            () -> !jumpReset()));
    private final Setting autoForward = setting(Setting.bool("Auto forward", true));
    private final Setting auraOnly = setting(Setting.bool("Only with KillAura", false));
    private final Setting groundedOnly = setting(Setting.bool("Only while grounded", false));

    private final Random random = new Random();

    private boolean jumpQueued;
    private int jumpDelayTicks;
    private int jumpRetryTicks;
    private boolean jumpKeyInjected;
    private int releaseTicks;
    private boolean forwardKeyInjected;
    private int forwardReleaseTicks;
    private boolean sprintKeyInjected;
    private int sprintReleaseTicks;
    private int jumpCooldownTicks;
    private boolean velocitySeeded;
    private double lastVelocityX;
    private double lastVelocityY;
    private double lastVelocityZ;

    public Velocity() {
        super("Velocity", Category.COMBAT, true);
        INSTANCE = this;
        Bl.bus().subscribe(this, ReceiveMotionEvent.class, event -> {
            if (!enabled || !isAvailable()) {
                return;
            }
            if (auraOnly.getBool() && !killAuraActive()) {
                return;
            }
            Object player = Reflect.player();
            if (player == null) {
                return;
            }
            if (groundedOnly.getBool() && !Worlds.onGround(player)) {
                return;
            }
            Object packetEntityId = Reflect.call(event.packet, "getEntityId");
            if (!(packetEntityId instanceof Number)) {
                packetEntityId = Reflect.call(event.packet, "getId");
            }
            Object playerEntityId = Reflect.call(player, "getId");
            if (!(packetEntityId instanceof Number packetId) || !(playerEntityId instanceof Number playerId)
                    || packetId.intValue() != playerId.intValue()) {
                return;
            }
            if (jumpReset()) {
                if (isFallDamage(event.packet)) {
                    return;
                }
                queueJump(false);
                return;
            }
            double scaleX = vary(horizontal.getDouble(), variance.getDouble(), random.nextDouble());
            double scaleY = vary(vertical.getDouble(), variance.getDouble(), random.nextDouble());
            if (!PacketUtil.scaleMotion(event.packet, scaleX, scaleY)) {
                throw new IllegalStateException("Received motion event did not contain a recognized velocity packet");
            }
        });
    }

    /**
     * Called for incoming packets the agent already observes. Only the swing
     * animation is used here; other packets are ignored.
     */
    public void onIncomingPacket(Object packet) {
        if (!enabled || !jumpReset() || !anticipate.getBool() || packet == null) {
            return;
        }
        if (!packet.getClass().getSimpleName().contains("Animate")) {
            return;
        }
        Object action = Reflect.call(packet, "getAction");
        if (!(action instanceof Number)) {
            action = Reflect.getField(packet, "action");
        }
        if (!isMainHandSwing(action)) {
            // 0 is the main-hand swing. Off-hand and critical animations are
            // not a reliable hit cue.
            return;
        }
        Object id = Reflect.call(packet, "getEntityId");
        if (!(id instanceof Number)) {
            id = Reflect.call(packet, "getId");
        }
        if (!(id instanceof Number)) {
            id = Reflect.getField(packet, "id");
        }
        if (!(id instanceof Number entityId)) {
            return;
        }
        Object player = Reflect.player();
        Object attacker = entityById(entityId.intValue());
        if (player == null || attacker == null || attacker == player) {
            return;
        }
        if (!Worlds.isPlayer(attacker)
                || Worlds.distance(player, attacker) > anticipateRange.getDouble()) {
            return;
        }
        if (!Worlds.onGround(player) || !looksAtMe(attacker, player)) {
            return;
        }
        queueJump(true);
    }

    private boolean killAuraActive() {
        return Bl.modules().stream().anyMatch(module -> module.name.equals("KillAura") && module.enabled);
    }

    private boolean jumpReset() {
        return mode.getEnum().equals("Jump reset");
    }

    private void queueJump(boolean anticipation) {
        if (jumpKeyInjected || jumpQueued || jumpCooldownTicks > 0) {
            return;
        }
        if (!autoForward.getBool() && !movingForward()) {
            return;
        }
        int chance = anticipation ? anticipationChance.getInt() : successChance.getInt();
        if (random.nextInt(100) >= chance) {
            // Do not let the velocity fallback roll again for the same hit.
            jumpCooldownTicks = 4;
            return;
        }
        int delay = jumpDelay.getInt();
        if (jitter.getInt() > 0) {
            delay += random.nextInt(jitter.getInt() + 1);
        }
        jumpQueued = true;
        jumpDelayTicks = delay;
        jumpRetryTicks = 5;
        if (delay == 0 && pressJumpKey()) {
            jumpQueued = false;
            jumpRetryTicks = 0;
        }
    }

    private boolean pressJumpKey() {
        if (jumpKeyInjected) return true;
        Object minecraft = Reflect.instance();
        Object player = Reflect.player();
        if (minecraft == null || player == null || !Worlds.onGround(player)
                || Reflect.fieldOfType(minecraft, "net/minecraft/client/gui/screens/Screen") != null) {
            return false;
        }
        Object jumpKey = jumpKey(minecraft);
        if (jumpKey == null || !ensureForward(minecraft) || !ensureSprint(player)) return false;
        if (Boolean.TRUE.equals(Reflect.call(jumpKey, "isPressed"))) {
            return true;
        }
        if (!Reflect.invoke(jumpKey, "setPressed", true)
                && !Reflect.setField(jumpKey, "isDown", true)) {
            throw new IllegalStateException("Could not press the jump key for a jump reset");
        }
        jumpKeyInjected = true;
        releaseTicks = 1;
        jumpCooldownTicks = 8;
        return true;
    }

    private boolean ensureForward(Object minecraft) {
        if (movingForward(minecraft)) {
            return true;
        }
        if (!autoForward.getBool()) {
            return false;
        }
        Object forwardKey = forwardKey(minecraft);
        if (forwardKey == null) {
            return false;
        }
        if (Boolean.TRUE.equals(Reflect.call(forwardKey, "isPressed"))) {
            return true;
        }
        if (!Reflect.invoke(forwardKey, "setPressed", true)
                && !Reflect.setField(forwardKey, "isDown", true)) {
            throw new IllegalStateException("Could not press the forward key for a jump reset");
        }
        forwardKeyInjected = true;
        forwardReleaseTicks = 2;
        return true;
    }

    /**
     * The 0.2 reset impulse exists only while sprinting, so the key and the
     * sprinting flag are both raised before the jump input is read.
     */
    private boolean ensureSprint(Object player) {
        if (!sprintReset.getBool()) {
            return true;
        }
        Object sprintKey = sprintKey();
        if (sprintKey != null && !Boolean.TRUE.equals(Reflect.call(sprintKey, "isPressed"))) {
            if (!Reflect.invoke(sprintKey, "setPressed", true)
                    && !Reflect.setField(sprintKey, "isDown", true)) {
                throw new IllegalStateException("Could not press the sprint key for a jump reset");
            }
            sprintKeyInjected = true;
            sprintReleaseTicks = 3;
        }
        // Sends the sprint command as well; the client may not sprint yet on
        // the tick of the hit because a hit can clear the key state.
        Reflect.invoke(player, "setSprinting", true);
        return true;
    }

    private void releaseJumpKey() {
        if (!jumpKeyInjected) {
            return;
        }
        jumpKeyInjected = false;
        Object jumpKey = jumpKey();
        if (jumpKey == null) {
            return;
        }
        if (!Reflect.invoke(jumpKey, "setPressed", false)
                && !Reflect.setField(jumpKey, "isDown", false)) {
            throw new IllegalStateException("Could not release the jump key after a jump reset");
        }
    }

    private void releaseForwardKey() {
        if (!forwardKeyInjected) {
            return;
        }
        forwardKeyInjected = false;
        Object forwardKey = forwardKey();
        if (forwardKey == null) {
            return;
        }
        if (!Reflect.invoke(forwardKey, "setPressed", false)
                && !Reflect.setField(forwardKey, "isDown", false)) {
            throw new IllegalStateException("Could not release the forward key after a jump reset");
        }
    }

    private void releaseSprintKey() {
        if (!sprintKeyInjected) {
            return;
        }
        sprintKeyInjected = false;
        Object sprintKey = sprintKey();
        if (sprintKey == null) {
            return;
        }
        if (!Reflect.invoke(sprintKey, "setPressed", false)
                && !Reflect.setField(sprintKey, "isDown", false)) {
            throw new IllegalStateException("Could not release the sprint key after a jump reset");
        }
    }

    private Object jumpKey() {
        Object minecraft = Reflect.instance();
        return minecraft == null ? null : jumpKey(minecraft);
    }

    private Object jumpKey(Object minecraft) {
        Object options = Reflect.getField(minecraft, "options");
        return options == null ? null : Reflect.getFieldAny(options, "keyJump", "jumpKey");
    }

    private Object forwardKey() {
        Object minecraft = Reflect.instance();
        return minecraft == null ? null : forwardKey(minecraft);
    }

    private Object forwardKey(Object minecraft) {
        Object options = Reflect.getField(minecraft, "options");
        return options == null ? null : Reflect.getFieldAny(options, "keyUp", "forwardKey");
    }

    private Object sprintKey() {
        Object minecraft = Reflect.instance();
        Object options = minecraft == null ? null : Reflect.getField(minecraft, "options");
        return options == null ? null : Reflect.getFieldAny(options, "keySprint", "sprintKey");
    }

    private boolean movingForward() {
        Object minecraft = Reflect.instance();
        return minecraft != null && movingForward(minecraft);
    }

    private boolean movingForward(Object minecraft) {
        Object forward = forwardKey(minecraft);
        return Boolean.TRUE.equals(Reflect.call(forward, "isPressed"));
    }

    private Object entityById(int id) {
        Object world = Reflect.world();
        Object entity = world == null ? null : Reflect.call(world, "getEntityById", id);
        if (entity == null && world != null) {
            entity = Reflect.call(world, "getEntity", id);
        }
        if (entity != null) {
            return entity;
        }
        for (Object candidate : Worlds.entitiesView()) {
            Object candidateId = Reflect.call(candidate, "getId");
            if (candidateId instanceof Number number && number.intValue() == id) {
                return candidate;
            }
        }
        return null;
    }

    private static boolean isMainHandSwing(Object action) {
        if (action instanceof Number number) {
            return number.intValue() == 0;
        }
        if (action instanceof Enum<?> constant) {
            return constant.ordinal() == 0 || "SWING_MAIN_HAND".equals(constant.name());
        }
        return false;
    }

    /** True when the attacker's look vector points roughly at the player. */
    private static boolean looksAtMe(Object attacker, Object player) {
        Object look = Reflect.call(attacker, "getLookAngle");
        if (look == null) {
            return true;
        }
        double lx = component(look, "x", Double.NaN);
        double lz = component(look, "z", Double.NaN);
        double dx = Worlds.coordinate(player, "getX", "x")
                - Worlds.coordinate(attacker, "getX", "x");
        double dz = Worlds.coordinate(player, "getZ", "z")
                - Worlds.coordinate(attacker, "getZ", "z");
        double length = Math.sqrt(lx * lx + lz * lz) * Math.sqrt(dx * dx + dz * dz);
        if (!Double.isFinite(length) || length < 1.0E-4) {
            return false;
        }
        return (lx * dx + lz * dz) / length > 0.55;
    }

    private boolean isFallDamage(Object packet) {
        Object movement = Reflect.call(packet, "getVelocity");
        if (movement == null) {
            movement = Reflect.call(packet, "getMovement");
        }
        if (movement == null) {
            return false;
        }
        double x = component(movement, "x", Double.NaN);
        double y = component(movement, "y", Double.NaN);
        double z = component(movement, "z", Double.NaN);
        return x == 0.0 && z == 0.0 && y < 0.0;
    }

    private static double component(Object vector, String axis, double fallback) {
        Object value = Reflect.getField(vector, axis);
        if (!(value instanceof Number)) {
            value = Reflect.call(vector, axis);
        }
        return value instanceof Number number ? number.doubleValue() : fallback;
    }

    @Override
    protected void onTick() {
        if (jumpCooldownTicks > 0) {
            jumpCooldownTicks--;
        }
        if (!jumpReset()) {
            jumpQueued = false;
            jumpRetryTicks = 0;
            releaseJumpKey();
            releaseForwardKey();
            releaseSprintKey();
            return;
        }
        detectKnockback();
        if (jumpKeyInjected) {
            if (releaseTicks > 0) {
                releaseTicks--;
            } else {
                releaseJumpKey();
            }
        }
        if (forwardKeyInjected) {
            if (forwardReleaseTicks > 0) {
                forwardReleaseTicks--;
            } else {
                releaseForwardKey();
            }
        }
        if (sprintKeyInjected) {
            if (sprintReleaseTicks > 0) {
                sprintReleaseTicks--;
            } else {
                releaseSprintKey();
            }
        }
        if (!jumpQueued) {
            return;
        }
        if (jumpDelayTicks > 0) {
            jumpDelayTicks--;
            return;
        }
        if (jumpRetryTicks <= 0) {
            jumpQueued = false;
            return;
        }
        jumpRetryTicks--;
        if (pressJumpKey()) {
            jumpQueued = false;
            jumpRetryTicks = 0;
        }
    }

    /**
     * Runs at the head of the tick, before the player's input is read. The
     * velocity packet was applied at the end of the previous tick, so this is
     * the first chance to jump with the knockback already in the player's
     * velocity.
     */
    private void detectKnockback() {
        Object player = Reflect.player();
        if (player == null) {
            velocitySeeded = false;
            return;
        }
        Object movement = Reflect.call(player, "getVelocity");
        if (movement == null) {
            movement = Reflect.call(player, "getDeltaMovement");
        }
        if (movement == null) return;
        double x = component(movement, "x", Double.NaN);
        double y = component(movement, "y", Double.NaN);
        double z = component(movement, "z", Double.NaN);
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) return;
        if (!velocitySeeded) {
            velocitySeeded = true;
            lastVelocityX = x;
            lastVelocityY = y;
            lastVelocityZ = z;
            return;
        }
        double deltaX = x - lastVelocityX;
        double deltaY = y - lastVelocityY;
        double deltaZ = z - lastVelocityZ;
        lastVelocityX = x;
        lastVelocityY = y;
        lastVelocityZ = z;
        if (jumpQueued || jumpKeyInjected || jumpCooldownTicks > 0) return;
        if (Math.hypot(deltaX, deltaZ) > 0.12
                && Math.hypot(x, z) > 0.24
                && (deltaY > 0.06 || Math.abs(y) > 0.18)) {
            queueJump(false);
        }
    }

    /** Adds a human-sized error to a knockback scale; the result stays 0..1. */
    static double vary(double base, double variance, double roll) {
        double bounded = Math.max(0.0, Math.min(1.0, roll));
        double value = base + (bounded * 2.0 - 1.0) * variance;
        return Math.max(0.0, Math.min(1.0, value));
    }

    @Override
    protected void onDisable() {
        jumpQueued = false;
        jumpDelayTicks = 0;
        jumpRetryTicks = 0;
        jumpCooldownTicks = 0;
        velocitySeeded = false;
        releaseJumpKey();
        releaseForwardKey();
        releaseSprintKey();
    }
}
