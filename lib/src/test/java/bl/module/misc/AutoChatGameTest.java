package bl.module.misc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class AutoChatGameTest {

    @Test
    void answersBareMathQuestion() {
        assertEquals("20", new AutoChatGame().solve("12 + 8 = ?", 1_000L));
        assertEquals("20", new AutoChatGame().solve("What is 12 + 8?", 1_000L));
    }

    @Test
    void ignoresOrdinaryNumbersInChat() {
        assertNull(new AutoChatGame().solve("I have 2 + 3 apples", 1_000L));
    }

    @Test
    void answersInlineTypePromptWithoutSendingTheWordHeader() {
        assertEquals("apple", new AutoChatGame().solve("Say: apple", 1_000L));
        assertEquals("RED", new AutoChatGame().solve("Type: RED", 1_000L));
        assertNull(new AutoChatGame().solve("Type fast!", 1_000L));
    }

    @Test
    void usesTypeContextOnTheNextWordLine() {
        AutoChatGame game = new AutoChatGame();
        assertNull(game.solve("The first person to type in this word wins!", 1_000L));
        assertEquals("apple", game.solve("Word: apple", 1_001L));
    }

    @Test
    void answersInlineAndSplitUnscramble() {
        assertEquals("diamond", new AutoChatGame().solve("Unscramble: domniad", 1_000L));

        AutoChatGame split = new AutoChatGame();
        assertNull(split.solve("Unscramble this word:", 1_000L));
        assertEquals("diamond", split.solve("domniad", 1_001L));
    }

    @Test
    void answersSplitReverse() {
        AutoChatGame game = new AutoChatGame();
        assertNull(game.solve("Reverse this word:", 1_000L));
        assertEquals("apple", game.solve("elppa", 1_001L));
    }

    @Test
    void answersMathAfterSeparateSolveHeader() {
        AutoChatGame game = new AutoChatGame();
        assertNull(game.solve("Solve the equation below!", 1_000L));
        assertEquals("20", game.solve("12 + 8 = ?", 1_001L));
    }
}
