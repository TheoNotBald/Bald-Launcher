package bl.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

final class LogoutTrackerTest {

    private static final long GRACE = 2_500L;
    private static final Object WORLD = new Object();

    private static final UUID ALEX = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final UUID STEVE = UUID.fromString("66666666-7777-8888-9999-aaaaaaaaaaaa");

    @Test
    void recordsTheLastTrackedSpotWhenTheTabEntryDisappears() {
        LogoutTracker tracker = new LogoutTracker();
        tracker.seen(ALEX, "Alex", 10.0, 64.0, -20.0, 0.6, 1.8, WORLD, 1_000L);

        assertTrue(tracker.poll(Map.of(ALEX, "Alex"), true, WORLD, 1_100L, GRACE).isEmpty());

        // The list entry vanishing while the entity is fresh proves nothing yet.
        assertTrue(tracker.poll(Map.of(), true, WORLD, 1_500L, GRACE).isEmpty());

        List<LogoutTracker.Spot> spots = tracker.poll(Map.of(), true, WORLD, 3_600L, GRACE);
        assertEquals(1, spots.size());
        assertEquals("Alex", spots.get(0).name());
        assertEquals(10.0f, spots.get(0).x());
        assertEquals(64.0f, spots.get(0).y());
        assertEquals(-20.0f, spots.get(0).z());
        assertEquals(0.6f, spots.get(0).width());
        assertEquals(1.8f, spots.get(0).height());
        assertEquals(0, tracker.trackedCount());
    }

    @Test
    void walkingOutOfRangeIsNotADisconnect() {
        LogoutTracker tracker = new LogoutTracker();
        tracker.seen(ALEX, "Alex", 0.0, 64.0, 0.0, 0.6, 1.8, WORLD, 1_000L);

        // Still listed, but no longer tracked for longer than the grace window.
        tracker.poll(Map.of(ALEX, "Alex"), true, WORLD, 4_000L, GRACE);
        assertEquals(0, tracker.trackedCount());

        // A later logout cannot be pinned to a stale position.
        assertTrue(tracker.poll(Map.of(), true, WORLD, 5_000L, GRACE).isEmpty());
    }

    @Test
    void aListResyncWithTheEntityStillVisibleIsNotALogout() {
        LogoutTracker tracker = new LogoutTracker();
        tracker.seen(ALEX, "Alex", 5.0, 64.0, 5.0, 0.6, 1.8, WORLD, 1_000L);

        // Gone from the list, but still seen every frame, so never a spot.
        assertTrue(tracker.poll(Map.of(), true, WORLD, 1_200L, GRACE).isEmpty());
        tracker.seen(ALEX, "Alex", 5.0, 64.0, 5.0, 0.6, 1.8, WORLD, 3_400L);
        assertTrue(tracker.poll(Map.of(), true, WORLD, 4_000L, GRACE).isEmpty());

        // Once the entity is gone for the grace window, the last spot counts.
        List<LogoutTracker.Spot> spots = tracker.poll(Map.of(), true, WORLD, 6_100L, GRACE);
        assertEquals(1, spots.size());
        assertEquals(5.0f, spots.get(0).x());
    }

    @Test
    void aSpotCanBeHeldBackUntilItIsConfirmed() {
        LogoutTracker tracker = new LogoutTracker();
        tracker.seen(ALEX, "Alex", 7.0, 64.0, 7.0, 0.6, 1.8, WORLD, 1_000L);

        List<LogoutTracker.Spot> discovered = tracker.poll(Map.of(), true, WORLD, 3_600L, GRACE);
        assertEquals(1, discovered.size());
        assertEquals(1, tracker.spots(WORLD, 3_600L, 10_000L).size());

        tracker.discard(discovered.get(0));
        assertTrue(tracker.spots(WORLD, 3_600L, 10_000L).isEmpty());

        tracker.restore(discovered.get(0));
        assertEquals(1, tracker.spots(WORLD, 3_600L, 10_000L).size());
    }

    @Test
    void neverRecordsWithoutATrustedTabList() {
        LogoutTracker tracker = new LogoutTracker();
        tracker.seen(ALEX, "Alex", 0.0, 64.0, 0.0, 0.6, 1.8, WORLD, 1_000L);
        assertTrue(tracker.poll(Map.of(), false, WORLD, 1_100L, GRACE).isEmpty());
    }

    @Test
    void spotsExpireAndStayInTheirWorld() {
        LogoutTracker tracker = new LogoutTracker();
        tracker.seen(ALEX, "Alex", 0.0, 64.0, 0.0, 0.6, 1.8, WORLD, 1_000L);
        tracker.poll(Map.of(), true, WORLD, 3_600L, GRACE);

        assertEquals(1, tracker.spots(WORLD, 4_000L, 10_000L).size());
        assertTrue(tracker.spots(WORLD, 20_000L, 10_000L).isEmpty());
        assertTrue(tracker.spots(new Object(), 4_000L, 10_000L).isEmpty());
    }

    @Test
    void tracksSeveralPlayersIndependently() {
        LogoutTracker tracker = new LogoutTracker();
        tracker.seen(ALEX, "Alex", 1.0, 2.0, 3.0, 0.6, 1.8, WORLD, 1_000L);
        tracker.seen(STEVE, "Steve", 4.0, 5.0, 6.0, 0.6, 1.8, WORLD, 1_000L);

        tracker.poll(Map.of(STEVE, "Steve"), true, WORLD, 1_100L, GRACE);
        List<LogoutTracker.Spot> spots = tracker.poll(Map.of(), true, WORLD, 4_000L, GRACE);
        assertTrue(spots.stream().anyMatch(spot -> spot.name().equals("Steve")));
        assertEquals(0, tracker.trackedCount());
    }
}
