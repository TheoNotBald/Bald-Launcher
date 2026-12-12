package bl.module.misc;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import bl.mc.Packets;
import bl.mc.Reflect;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;

/**
 * Holds each incoming keep-alive response for the configured time. The server
 * measures ping from the gap between its keep-alive and the reply, so the tab
 * list and every ping readout rise by that amount.
 *
 * <p>The reply runs on a small daemon timer, not the client tick. A loading
 * screen or a stalled tick used to hold the reply past the server's next
 * keep-alive, and the server then dropped the player for an out-of-order
 * response. Replies are flushed on disable and capped below the server's
 * 30-second disconnect timeout.</p>
 */
public final class PingSpoof extends Module {

    public static PingSpoof INSTANCE;

    private final Setting delay = setting(Setting.integer("Delay", 1000, 0, 10000));
    /** At most one reply is held. A newer keep-alive replaces an older one. */
    private Pending pending;
    private long lastArrivalMillis;
    private long intervalMillis;
    private long loggedDelay = -1L;
    private ScheduledExecutorService timer;

    private record Pending(Object listener, long id) {
    }

    public PingSpoof() {
        super("PingSpoof", Category.MISC);
        INSTANCE = this;
    }

    @Override
    protected synchronized void onEnable() {
        lastArrivalMillis = 0L;
        intervalMillis = 0L;
        loggedDelay = -1L;
        if (timer == null) {
            timer = Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "Bald PingSpoof");
                thread.setDaemon(true);
                return thread;
            });
        }
    }

    public synchronized boolean onKeepAlive(Object listener, Object packet) {
        if (!enabled || delay.getInt() <= 0 || listener == null || packet == null) {
            return false;
        }
        Object id = Reflect.call(packet, "getId");
        if (!(id instanceof Number)) {
            id = Reflect.getField(packet, "id");
        }
        if (!(id instanceof Number number)) {
            return false;
        }
        // Measure how often this server sends keep-alives. A reply that lands
        // after the next keep-alive is out of order and real servers disconnect
        // for that, so the delay is kept below one interval.
        long now = System.currentTimeMillis();
        if (lastArrivalMillis != 0L) {
            long gap = now - lastArrivalMillis;
            if (gap >= 200L && gap <= 120_000L) {
                intervalMillis = gap;
            }
        }
        lastArrivalMillis = now;
        long wait = effectiveDelay();
        if (wait != loggedDelay) {
            loggedDelay = wait;
            bl.AgentLog.info("[Bald Agent] PingSpoof delay " + wait + "ms"
                    + (intervalMillis > 0L ? " (server interval " + intervalMillis + "ms)" : ""));
        }
        Pending entry = new Pending(listener, number.longValue());
        // Drop any older reply instead of sending it late. The server only
        // accepts the newest keep-alive id.
        pending = entry;
        ScheduledExecutorService service = timer;
        if (service == null) {
            // Enabled but the timer is missing: reply now instead of losing it.
            pending = null;
            reply(entry.listener(), entry.id());
            return true;
        }
        service.schedule(() -> {
            synchronized (PingSpoof.this) {
                if (pending != entry) {
                    return;
                }
                pending = null;
            }
            reply(entry.listener(), entry.id());
        }, wait, TimeUnit.MILLISECONDS);
        return true;
    }

    /** The configured delay, capped below one keep-alive interval. */
    private long effectiveDelay() {
        long configured = Math.max(0L, delay.getInt());
        if (intervalMillis <= 0L) {
            return configured;
        }
        // Keep the reply inside the current interval with room for jitter.
        long safe = Math.max(100L, intervalMillis * 45L / 100L);
        return Math.min(configured, safe);
    }

    @Override
    protected void onTick() {
    }

    @Override
    protected synchronized void onDisable() {
        flush();
        if (timer != null) {
            timer.shutdownNow();
            timer = null;
        }
    }

    private void flush() {
        Pending entry = pending;
        pending = null;
        if (entry != null) {
            reply(entry.listener(), entry.id());
        }
    }

    private static void reply(Object listener, long id) {
        Object packet = Packets.keepAlive(id);
        if (packet == null) {
            return;
        }
        // The listener inherits sendPacket from ClientCommonNetworkHandler;
        // "send" only exists on versions that still declare it there.
        if (!Reflect.invoke(listener, "sendPacket", packet)
                && !Reflect.invoke(listener, "send", packet)) {
            Packets.send(packet);
        }
    }
}
