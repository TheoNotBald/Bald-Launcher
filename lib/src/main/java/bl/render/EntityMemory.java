package bl.render;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Remembers the last position an entity was actually drawn at, so a target that
 * leaves the server's tracking range can be shown as a clearly stale marker
 * instead of silently disappearing.
 *
 * <p>Nothing here predicts or simulates movement. A marker is the last box the
 * client was sent, and it is dropped as soon as the entity is tracked again or
 * the marker ages out. Rendering code keeps stale markers visually distinct
 * from live boxes.</p>
 */
public final class EntityMemory {

    public static final class Marker {
        private final int id;
        private final float[] box;
        private final String label;
        private final long seenAtMillis;

        Marker(int id, float[] box, String label, long seenAtMillis) {
            this.id = id;
            this.box = box;
            this.label = label;
            this.seenAtMillis = seenAtMillis;
        }

        public int id() {
            return id;
        }

        /** Defensive copy: callers must not mutate the remembered box. */
        public float[] box() {
            return box.clone();
        }

        public String label() {
            return label;
        }

        public long ageMillis(long now) {
            return Math.max(0L, now - seenAtMillis);
        }
    }

    private final Map<Integer, Marker> markers = new HashMap<>();

    /** Records the box an entity was just drawn at. */
    public void remember(int id, float[] box, String label, long now) {
        if (box == null || box.length < 6) {
            return;
        }
        markers.put(id, new Marker(id, box.clone(), label, now));
    }

    /**
     * Drops markers for entities that are tracked again (their live box is the
     * truth now) and markers older than the configured lifetime.
     */
    public void retain(Set<Integer> present, long now, long ttlMillis) {
        Iterator<Map.Entry<Integer, Marker>> iterator = markers.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<Integer, Marker> entry = iterator.next();
            if (present.contains(entry.getKey())
                    || entry.getValue().ageMillis(now) > ttlMillis) {
                iterator.remove();
            }
        }
    }

    /** Markers that are not currently tracked, oldest first. */
    public List<Marker> stale(Set<Integer> present, long now, long ttlMillis) {
        retain(present, now, ttlMillis);
        List<Marker> result = new ArrayList<>(markers.values());
        result.sort(Comparator.comparingLong(marker -> marker.seenAtMillis));
        return result;
    }

    public int size() {
        return markers.size();
    }

    public void clear() {
        markers.clear();
    }
}
