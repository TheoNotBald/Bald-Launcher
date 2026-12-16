package bl.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

final class ChatWatcherTest {

    @Test
    void matchesTheNameInAStandardLeaveMessage() {
        assertTrue(ChatWatcher.mentions("Steve left the game", "Steve"));
        assertTrue(ChatWatcher.mentions("Steve has left the game", "Steve"));
        assertTrue(ChatWatcher.mentions("Steve logged out", "Steve"));
    }

    @Test
    void ignoresCaseAndSurroundingPunctuation() {
        assertTrue(ChatWatcher.mentions("[MVP] STEVE left the game", "Steve"));
        assertTrue(ChatWatcher.mentions("steve disconnected", "Steve"));
        assertTrue(ChatWatcher.mentions("Game> Steve left.", "Steve"));
    }

    @Test
    void doesNotMatchLongerNames() {
        assertFalse(ChatWatcher.mentions("Steveo left the game", "Steve"));
        assertFalse(ChatWatcher.mentions("xSteve left the game", "Steve"));
        assertFalse(ChatWatcher.mentions("Steve_2 left the game", "Steve"));
    }

    @Test
    void handlesNamesAdjacentToChatFormatting() {
        assertTrue(ChatWatcher.mentions("Steve: gg", "Steve"));
        assertTrue(ChatWatcher.mentions("<Steve> bye", "Steve"));
    }

    @Test
    void ignoresMissingOrUnrelatedText() {
        assertFalse(ChatWatcher.mentions(null, "Steve"));
        assertFalse(ChatWatcher.mentions("someone left the game", "Steve"));
        assertFalse(ChatWatcher.mentions("Steve left", ""));
    }

    @Test
    void firstPollIsDueWithZeroInitialTimestamp() {
        long now = 1_700_000_000_000L;
        assertTrue(ChatWatcher.pollDue(now, 0L));
        assertFalse(ChatWatcher.pollDue(now, now - 50L));
        assertTrue(ChatWatcher.pollDue(now, now - 200L));
    }

    @Test
    void scansNewestFirstAndStopsAtPreviousMarker() {
        Object newest = "newest";
        Object middle = "middle";
        Object marker = "marker";
        Object oldest = "oldest";
        List<Object> messages = List.of(newest, middle, marker, oldest);

        List<String> fresh = ChatWatcher.scanNewestFirst(messages, marker, 40, Object::toString);

        assertEquals(List.of("newest", "middle"), fresh);
    }

    @Test
    void scanRespectsLimit() {
        List<Object> messages = List.of("d", "c", "b", "a");

        List<String> fresh = ChatWatcher.scanNewestFirst(messages, "a", 2, Object::toString);

        assertEquals(List.of("d", "c"), fresh);
    }
}
