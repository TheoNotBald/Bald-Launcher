package bl.module.render;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import bl.AgentLog;
import bl.Bl;
import bl.event.events.RenderLevelEvent;
import bl.mc.Reflect;
import bl.mc.Worlds;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;
import bl.render.ChatWatcher;
import bl.render.EspPalette;
import bl.render.EspScene;
import bl.render.LogoutTracker;

/**
 * Marks the exact spot where a player disconnects.
 *
 * <p>A player is only logged when their tab-list entry disappears and they stop
 * being seen, so walking out of render distance never creates a marker and
 * server NPCs (which never have an entry) are ignored. With "Confirm in chat"
 * on, a marker is additionally held back until the same player's name shows up
 * in chat, which is what the server prints for a real disconnect.</p>
 *
 * <p>The marker is the vanilla player hitbox at the last position the server
 * sent, filled with the configured colour at partial opacity and outlined on
 * top.</p>
 */
public final class GhostLog extends Module {

    /** Time allowed for the entity and its tab-list entry to disappear together. */
    private static final long GRACE_MILLIS = 2_500L;
    private static final long REPORT_INTERVAL_MILLIS = 10_000L;
    /** Chat can announce a disconnect just before the tab entry is judged. */
    private static final long CONFIRM_LOOKBACK_MILLIS = 10_000L;
    /** How long a suspected logout may wait for its chat line before it is dropped. */
    private static final long CONFIRM_WAIT_MILLIS = 8_000L;

    private final Setting maxDistance = setting(Setting.decimal("Max distance", 512.0, 32.0, 512.0));
    private final Setting lifetimeMinutes = setting(Setting.integer("Lifetime (minutes)", 10, 1, 60));
    private final Setting confirmInChat = setting(Setting.bool("Confirm in chat", true));
    private final Setting color = setting(Setting.color("Color", EspPalette.LOGOUT));
    private final Setting fillOpacity = setting(Setting.integer("Fill opacity", 35, 0, 100));
    private final Setting throughWalls = setting(Setting.bool("Through walls", true));
    private final Setting beam = setting(Setting.bool("Beam", false));
    private final Setting labels = setting(Setting.bool("Labels", true));

    private final LogoutTracker tracker = new LogoutTracker();
    private final ChatWatcher chat = new ChatWatcher();
    private final Map<String, Pending> pending = new HashMap<>();
    private Object world;
    private long lastReportMillis;

    /** A suspected logout waiting for its name to appear in chat. */
    private record Pending(LogoutTracker.Spot spot, long sinceMillis, long expiresAtMillis) {
    }

    public GhostLog() {
        super("GhostLog", Category.RENDER);
        Bl.bus().subscribe(this, RenderLevelEvent.class, event -> {
            if (enabled && isAvailable()) {
                update();
            }
        });
    }

    @Override
    protected void onTick() {
    }

    private void update() {
        EspScene scene = EspScene.get();
        Object player = Reflect.player();
        if (player == null) {
            return;
        }
        long now = System.currentTimeMillis();
        chat.poll(now);
        Object currentWorld = scene.worldRef();
        if (currentWorld != world) {
            world = currentWorld;
            tracker.clear();
            pending.clear();
            chat.clear();
        }
        // Without a trustworthy tab list a disappearance cannot be told apart
        // from a player who simply walked out of tracking range.
        Map<UUID, String> listed = scene.listedPlayerNames();
        boolean canDetect = scene.listedPlayersKnown();
        if (!confirmInChat.getBool() && !pending.isEmpty()) {
            flushPending();
        }

        double playerX = Worlds.coordinate(player, "getX", "x");
        double playerY = Worlds.coordinate(player, "getY", "y");
        double playerZ = Worlds.coordinate(player, "getZ", "z");

        int nearbyPlayers = 0;
        int trackedPlayers = 0;
        if (canDetect) {
            for (Object entity : scene.entities()) {
                if (entity == player || !Worlds.isPlayer(entity)) {
                    continue;
                }
                nearbyPlayers++;
                UUID id = scene.playerUuid(entity);
                if (id == null) {
                    continue;
                }
                // Only tab-list members can be logged out. Server NPCs are player
                // entities that never get an entry, so tracking one would be
                // reported as a logout the moment it is polled.
                if (!listed.containsKey(id)) {
                    continue;
                }
                trackedPlayers++;
                // The tab-list profile name is authoritative; Entity#getName's
                // mapping row is one of the ones without an intermediary name.
                String name = listed.get(id);
                tracker.seen(id, name == null || name.isEmpty() ? Worlds.displayName(entity) : name,
                        Worlds.coordinate(entity, "getX", "x"),
                        Worlds.coordinate(entity, "getY", "y"),
                        Worlds.coordinate(entity, "getZ", "z"),
                        dimension(entity, "getWidth", 0.6),
                        dimension(entity, "getHeight", 1.8),
                        currentWorld, now);
            }
        } else {
            // Without a trustworthy tab list every disappearance is ambiguous,
            // so count candidates for the status line but track none of them.
            for (Object entity : scene.entities()) {
                if (entity != player && Worlds.isPlayer(entity)) {
                    nearbyPlayers++;
                }
            }
        }

        for (LogoutTracker.Spot spot : tracker.poll(listed, canDetect,
                currentWorld, now, GRACE_MILLIS)) {
            handleDiscovered(spot, now);
        }
        resolvePending(now);
        report(scene, listed.size(), canDetect, nearbyPlayers, trackedPlayers, now);
        drawSpots(scene, playerX, playerY, playerZ, now);
    }

    /**
     * A spot is shown immediately when chat already named the player, which is
     * the usual case: the server prints "Steve left the game" as the entry goes.
     * Otherwise it waits in case the line arrives a moment later.
     */
    private void handleDiscovered(LogoutTracker.Spot spot, long now) {
        long since = spot.loggedOutAtMillis() - CONFIRM_LOOKBACK_MILLIS;
        if (!confirmInChat.getBool() || chat.mentioned(spot.name(), since)) {
            announce(spot);
            return;
        }
        tracker.discard(spot);
        pending.put(spot.name().toLowerCase(Locale.ROOT),
                new Pending(spot, since, now + CONFIRM_WAIT_MILLIS));
    }

    private void resolvePending(long now) {
        if (pending.isEmpty()) {
            return;
        }
        Iterator<Map.Entry<String, Pending>> iterator = pending.entrySet().iterator();
        while (iterator.hasNext()) {
            Pending value = iterator.next().getValue();
            if (chat.mentioned(value.spot().name(), value.sinceMillis())) {
                tracker.restore(value.spot());
                announce(value.spot());
                iterator.remove();
            } else if (now >= value.expiresAtMillis()) {
                iterator.remove();
                AgentLog.info("[Bald GhostLog] " + value.spot().name()
                        + " was not confirmed in chat; dropped");
            }
        }
    }

    /** The toggle was just turned off: whatever is held back is now allowed. */
    private void flushPending() {
        for (Pending value : pending.values()) {
            tracker.restore(value.spot());
            announce(value.spot());
        }
        pending.clear();
    }

    private void announce(LogoutTracker.Spot spot) {
        AgentLog.info("[Bald GhostLog] " + spot.name() + " logged out at "
                + Math.round(spot.x()) + ", " + Math.round(spot.y()) + ", "
                + Math.round(spot.z()));
    }

    /** Vanilla hitbox dimension, never the Hitboxes-module expansion. */
    private static double dimension(Object entity, String accessor, double fallback) {
        Object value = Reflect.call(entity, accessor);
        return value instanceof Number number && number.doubleValue() > 0.0
                ? number.doubleValue()
                : fallback;
    }

    private void report(EspScene scene, int listed, boolean canDetect, int nearbyPlayers,
            int trackedPlayers, long now) {
        if (now - lastReportMillis < REPORT_INTERVAL_MILLIS) {
            return;
        }
        lastReportMillis = now;
        AgentLog.info("[Bald GhostLog] listed=" + listed
                + " known=" + canDetect
                + " nearby=" + nearbyPlayers
                + " tracked=" + trackedPlayers
                + " held=" + tracker.trackedCount()
                + " pending=" + pending.size()
                + " spots=" + tracker.spots(scene.worldRef(), now,
                        lifetimeMinutes.getInt() * 60_000L).size());
    }

    private void drawSpots(EspScene scene, double playerX, double playerY, double playerZ, long now) {
        long lifetime = lifetimeMinutes.getInt() * 60_000L;
        double max = maxDistance.getDouble();
        double maxSquared = max * max;
        boolean walls = throughWalls.getBool();
        int stroke = color.getColor();
        int fill = withOpacity(stroke, fillOpacity.getInt());
        for (LogoutTracker.Spot spot : tracker.spots(scene.worldRef(), now, lifetime)) {
            double dx = spot.x() - playerX;
            double dy = spot.y() - playerY;
            double dz = spot.z() - playerZ;
            if (!(dx * dx + dy * dy + dz * dz <= maxSquared)) {
                continue;
            }
            float half = Math.max(0.05f, spot.width() * 0.5f);
            float[] bounds = {
                    spot.x() - half, spot.y(), spot.z() - half,
                    spot.x() + half, spot.y() + spot.height(), spot.z() + half,
            };
            if (fill != 0) {
                scene.filledBox(bounds, fill, walls);
            }
            scene.blockBox(bounds[0], bounds[1], bounds[2], bounds[3], bounds[4], bounds[5],
                    stroke, walls);
            if (beam.getBool()) {
                scene.line(spot.x(), bounds[4], spot.z(), spot.x(), bounds[4] + 1.2f, spot.z(),
                        stroke, EspPalette.LINE_WIDTH, walls);
            }
            if (labels.getBool()) {
                scene.label(null, 0, spot.x(), bounds[4] + 0.3f, spot.z(),
                        spot.name() + " logged out", EspPalette.LABEL_TEXT,
                        EspPalette.LABEL_BACKGROUND, 1.5f);
            }
        }
    }

    private static int withOpacity(int color, int percent) {
        int alpha = (int) Math.round(((color >>> 24) & 0xFF) * (percent / 100.0));
        if (alpha <= 0) {
            return 0;
        }
        return (alpha << 24) | (color & 0xFFFFFF);
    }
}
