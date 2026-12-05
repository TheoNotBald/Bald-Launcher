package bl.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

final class EntityMemoryTest {

    private static final float[] BOX = { 1.0f, 2.0f, 3.0f, 2.0f, 4.0f, 4.0f };

    @Test
    void keepsMarkersOnlyForUntrackedEntities() {
        EntityMemory memory = new EntityMemory();
        memory.remember(7, BOX, "Alex", 1_000L);

        List<EntityMemory.Marker> stale = memory.stale(Set.of(), 2_000L, 10_000L);
        assertEquals(1, stale.size());
        assertEquals(7, stale.get(0).id());
        assertEquals("Alex", stale.get(0).label());
        assertEquals(1_000L, stale.get(0).ageMillis(2_000L));

        assertTrue(memory.stale(Set.of(7), 2_000L, 10_000L).isEmpty());
        assertEquals(0, memory.size());
    }

    @Test
    void expiresOldMarkers() {
        EntityMemory memory = new EntityMemory();
        memory.remember(3, BOX, "Zombie", 0L);
        assertTrue(memory.stale(Set.of(), 11_000L, 10_000L).isEmpty());
        assertEquals(0, memory.size());
    }

    @Test
    void storesACopyOfTheBox() {
        EntityMemory memory = new EntityMemory();
        float[] mutable = BOX.clone();
        memory.remember(1, mutable, "Player", 0L);
        mutable[0] = 99.0f;

        float[] stored = memory.stale(Set.of(), 1L, 10_000L).get(0).box();
        assertEquals(1.0f, stored[0]);
        assertFalse(stored == BOX);
    }

    @Test
    void clearForgetsWorld() {
        EntityMemory memory = new EntityMemory();
        memory.remember(1, BOX, "Player", 0L);
        memory.clear();
        assertTrue(memory.stale(Set.of(), 1L, 10_000L).isEmpty());
    }
}
