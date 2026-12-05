package bl.module.misc;

import java.util.ArrayList;
import java.util.List;

import bl.mc.Packets;
import bl.mc.Reflect;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;

/**
 * Holds each incoming keep-alive response for the configured time. The server
 * measures ping from the gap between its keep-alive and the reply, so the tab
 * list and every ping readout rise by that amount. Replies are flushed on
 * disable and capped below the server's 30-second disconnect timeout.
 */
public final class PingSpoof extends Module {

    public static PingSpoof INSTANCE;

    private final Setting delay = setting(Setting.integer("Delay", 1000, 0, 10000));
    private final List<Pending> pending = new ArrayList<>();

    private record Pending(Object listener, long id, long dueMillis) {
    }

    public PingSpoof() {
        super("PingSpoof", Category.MISC);
        INSTANCE = this;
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
        pending.add(new Pending(listener, number.longValue(),
                System.currentTimeMillis() + delay.getInt()));
        return true;
    }

    @Override
    protected synchronized void onTick() {
        if (pending.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        for (int index = pending.size() - 1; index >= 0; index--) {
            Pending entry = pending.get(index);
            if (entry.dueMillis() <= now) {
                pending.remove(index);
                reply(entry.listener(), entry.id());
            }
        }
    }

    @Override
    protected synchronized void onDisable() {
        flush();
    }

    private void flush() {
        for (Pending entry : pending) {
            reply(entry.listener(), entry.id());
        }
        pending.clear();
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
