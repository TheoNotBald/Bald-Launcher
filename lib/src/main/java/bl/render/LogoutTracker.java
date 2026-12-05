package bl.render;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Pins the exact spot where a tracked player disconnects.
 *
 * <p>The client only learns that a player logged out when their entry leaves
 * the tab list. A player who merely walks out of tracking range keeps their tab
 * entry, so their entity dropping out of the world is not treated as a logout:
 * the entry is forgotten after a short grace period and no spot is recorded.
 * A spot is therefore always the last position the server actually sent for
 * that player, captured while they were still tracked.</p>
 */
public final class LogoutTracker {

    public static final class Spot {
        private final UUID id;
        private final String name;
        private final float x;
        private final float y;
        private final float z;
        private final float width;
        private final float height;
        private final long loggedOutAtMillis;
        private final Object world;

        Spot(UUID id, String name, float x, float y, float z, float width, float height,
                long loggedOutAtMillis, Object world) {
            this.id = id;
            this.name = name;
            this.x = x;
            this.y = y;
            this.z = z;
            this.width = width;
            this.height = height;
            this.loggedOutAtMillis = loggedOutAtMillis;
            this.world = world;
        }

        public UUID id() {
            return id;
        }

        public String name() {
            return name;
        }

        public float x() {
            return x;
        }

        public float y() {
            return y;
        }

        public float z() {
            return z;
        }

        /** Vanilla hitbox width at the last sighting, not an ESP-expanded one. */
        public float width() {
            return width;
        }

        /** Vanilla hitbox height at the last sighting. */
        public float height() {
            return height;
        }

        public long loggedOutAtMillis() {
            return loggedOutAtMillis;
        }

        public Object world() {
            return world;
        }

        public long ageMillis(long now) {
            return Math.max(0L, now - loggedOutAtMillis);
        }
    }

    private static final class Tracked {
        private String name;
        private float x;
        private float y;
        private float z;
        private float width;
        private float height;
        private long seenAtMillis;
        private Object world;
    }

    private final Map<UUID, Tracked> tracked = new HashMap<>();
    private final List<Spot> spots = new ArrayList<>();

    /** Records that a player entity was just observed at a position. */
    public void seen(UUID id, String name, double x, double y, double z,
            double width, double height, Object world, long now) {
        if (id == null) {
            return;
        }
        Tracked entry = tracked.get(id);
        if (entry == null) {
            entry = new Tracked();
            tracked.put(id, entry);
        }
        entry.name = name;
        entry.x = (float) x;
        entry.y = (float) y;
        entry.z = (float) z;
        entry.width = (float) width;
        entry.height = (float) height;
        entry.seenAtMillis = now;
        entry.world = world;
    }

    /**
     * Compares every tracked player against the tab list. Returns the spots
     * discovered on this call, in the order the players were last seen.
     *
     * @param listedKnown false when the tab list is empty or unavailable, in
     *                    which case nothing is ever recorded.
     */
    public List<Spot> poll(Map<UUID, String> listed, boolean listedKnown, Object world,
            long now, long graceMillis) {
        List<Spot> discovered = new ArrayList<>();
        Iterator<Map.Entry<UUID, Tracked>> iterator = tracked.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, Tracked> entry = iterator.next();
            Tracked value = entry.getValue();
            if (value.world != world) {
                iterator.remove();
                continue;
            }
            if (listedKnown && !listed.containsKey(entry.getKey())) {
                // A tab-list removal on its own is not a logout: servers resend
                // the list and vanish plugins toggle entries while the entity is
                // still standing there. Only decide once the entity has also
                // stopped being seen, which freezes seenAtMillis.
                if (now - value.seenAtMillis < graceMillis) {
                    continue;
                }
                Spot spot = new Spot(entry.getKey(),
                        value.name == null || value.name.isEmpty() ? "Player" : value.name,
                        value.x, value.y, value.z, value.width, value.height, now, world);
                spots.add(spot);
                discovered.add(spot);
                iterator.remove();
                continue;
            }
            // Out of tracking range but still online: forget it rather than
            // later reporting a stale position as a disconnect.
            if (now - value.seenAtMillis > graceMillis) {
                iterator.remove();
            }
        }
        return discovered;
    }

    /** Removes a fresh spot again, so it can be held back until it is confirmed. */
    public void discard(Spot spot) {
        if (spot != null) {
            spots.remove(spot);
        }
    }

    /** Puts a held-back spot back once its disconnect has been confirmed. */
    public void restore(Spot spot) {
        if (spot != null && !spots.contains(spot)) {
            spots.add(spot);
        }
    }

    /** Spots in the current world, dropping anything past its lifetime. */
    public List<Spot> spots(Object world, long now, long lifetimeMillis) {
        spots.removeIf(spot -> spot.world() != world
                || spot.ageMillis(now) > lifetimeMillis);
        return new ArrayList<>(spots);
    }

    public int trackedCount() {
        return tracked.size();
    }

    public void clear() {
        tracked.clear();
        spots.clear();
    }
}
