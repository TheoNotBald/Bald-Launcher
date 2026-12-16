package bl.module.misc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;

class AutoChatGameTest {

    @Test
    void answersBareMathQuestion() {
        assertEquals("20", new AutoChatGame().solve("12 + 8 = ?", 1_000L));
        assertEquals("20", new AutoChatGame().solve("What is 12 + 8?", 1_000L));
    }

    @Test
    void answersAllCommonMathFormats() {
        assertEquals("40", new AutoChatGame().solve("Solve: (12 + 8) * 2 = ?", 1_000L));
        assertEquals("42", new AutoChatGame().solve("What is 6 × 7?", 1_000L));
        assertEquals("18", new AutoChatGame().solve("Equation: 25 - 7", 1_000L));
        assertEquals("7", new AutoChatGame().solve("What is √49?", 1_000L));
        assertEquals("30", new AutoChatGame().solve("What is 20% of 150?", 1_000L));
        assertEquals("25", new AutoChatGame().solve("What is 5 squared?", 1_000L));
        assertEquals("10", new AutoChatGame().solve("What is five plus five?", 1_000L));
        assertEquals("8", new AutoChatGame().solve("√49 + 1 = ?", 1_000L));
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
    void answersTypePromptsUsedByCommonPlugins() {
        assertEquals("apple", new AutoChatGame().solve("First person to type: apple", 1_000L));
        assertEquals("APPLE",
                new AutoChatGame().solve("The first person to type the word 'APPLE' wins!", 1_000L));
        assertEquals("Hello World",
                new AutoChatGame().solve("Type 'Hello World' in chat", 1_000L));
        assertEquals("hello", new AutoChatGame().solve("First to say hello wins", 1_000L));
        assertEquals("apple", new AutoChatGame().solve("Type the word apple", 1_000L));
        assertEquals("The quick brown fox",
                new AutoChatGame().solve("Retype this sentence exactly: The quick brown fox", 1_000L));
        assertEquals("Hello there",
                new AutoChatGame().solve("Copy the message: Hello there", 1_000L));
    }

    @Test
    void ignoresServerMessagesThatOnlyLookLikeTypePrompts() {
        assertNull(new AutoChatGame().solve("Enter the code: 1234", 1_000L));
        assertNull(new AutoChatGame().solve("Copy the IP: play.example.com", 1_000L));
        assertNull(new AutoChatGame().solve("Vote type: PvP", 1_000L));
    }

    @Test
    void ignoresChatterThatOnlyMentionsAGameWord() {
        AutoChatGame reaction = new AutoChatGame();
        assertNull(reaction.solve("Reaction roles are open!", 1_000L));
        assertNull(reaction.solve("Event starting soon", 1_001L));

        AutoChatGame reverse = new AutoChatGame();
        assertNull(reverse.solve("Reverse proxy enabled.", 1_000L));
        assertNull(reverse.solve("done", 1_001L));

        AutoChatGame scramble = new AutoChatGame();
        assertNull(scramble.solve("Scrambled eggs are on the menu!", 1_000L));
        assertNull(scramble.solve("apple", 1_001L));
    }

    @Test
    void answersStandaloneTypeTitles() {
        AutoChatGame phrase = new AutoChatGame();
        assertNull(phrase.solve("Type It", 1_000L));
        assertEquals("The quick brown fox", phrase.solve("The quick brown fox", 1_001L));

        AutoChatGame single = new AutoChatGame();
        assertNull(single.solve("Type:", 1_000L));
        assertEquals("apple", single.solve("apple", 1_001L));
    }

    @Test
    void usesTypeContextOnTheNextWordLine() {
        AutoChatGame game = new AutoChatGame();
        assertNull(game.solve("The first person to type in this word wins!", 1_000L));
        assertEquals("apple", game.solve("Word: apple", 1_001L));
    }

    @Test
    void answersReactionWordAfterHeader() {
        AutoChatGame game = new AutoChatGame();
        assertNull(game.solve("REACTION TEST", 1_000L));
        assertNull(game.solve("Be the first to respond!", 1_001L));
        assertEquals("MINECRAFT", game.solve("MINECRAFT", 1_002L));
    }

    @Test
    void answersInlineAndSplitUnscramble() {
        assertEquals("diamond", new AutoChatGame().solve("Unscramble: domniad", 1_000L));

        AutoChatGame split = new AutoChatGame();
        assertNull(split.solve("Unscramble this word:", 1_000L));
        assertEquals("diamond", split.solve("domniad", 1_001L));
    }

    @Test
    void answersSplitUnscrambleWithPointsHint() {
        AutoChatGame game = new AutoChatGame();
        assertNull(game.solve("UNSCRAMBLE!", 1_000L));
        assertNull(game.solve("Unscramble this word:", 1_001L));
        assertEquals("pickaxe", game.solve("pcakeix (7 letters, starts with p______)", 1_002L));

        AutoChatGame ai = new AutoChatGame();
        assertNull(ai.solve("UNSCRAMBLE!", 1_000L));
        String prompt = ai.aiPromptForTest("zomibx (6 letters, starts with z______)", 1_001L);
        assertNotNull(prompt);
        assertTrue(prompt.contains("zomibx"));
    }

    @Test
    void answersScrambleHeaderUsedByPlugins() {
        AutoChatGame game = new AutoChatGame();
        assertNull(game.solve("WORD SCRAMBLE", 1_000L));
        assertNull(game.solve("Unscramble the word!", 1_001L));
        assertEquals("diamond", game.solve("domniad", 1_002L));
        assertEquals("jungle sapling", game.solve("Unscramble: lgeJun alSignp", 2_000L));
    }

    @Test
    void answersReverseAndUnreverseFormats() {
        assertEquals("apple", new AutoChatGame().solve("Unreverse: elppa", 1_000L));
        assertEquals("elppa", new AutoChatGame().solve("Reverse the word: apple", 1_000L));
        assertEquals("dleif", new AutoChatGame().solve("Reverse: field", 1_000L));
        assertEquals("elppa", new AutoChatGame().solve("Type 'apple' backwards", 1_000L));

        AutoChatGame game = new AutoChatGame();
        assertNull(game.solve("Reverse this word:", 1_000L));
        assertEquals("apple", game.solve("elppa", 1_001L));
    }

    @Test
    void reverseInstructionsDoNotAnswerPlaceholderWords() {
        AutoChatGame game = new AutoChatGame();
        assertNull(game.solve("REVERSE!", 1_000L));
        assertNull(game.solve("Type this backwards:", 1_001L));
        assertEquals("sculk shrieker", game.solve("rekeirhs klucs", 1_002L));
        assertNull(new AutoChatGame().solve("Type the word backwards:", 1_000L));
    }

    @Test
    void answersFillInTheBlankAndCompletion() {
        assertEquals("golden apple",
                new AutoChatGame().solve("Fill in the missing letters: Gol__n _p__e", 1_000L));
        assertEquals("minecraft",
                new AutoChatGame().solve("Complete the word: Minecr_ft", 1_000L));
        assertEquals("diamond",
                new AutoChatGame().solve("Guess the word: diam_nd", 1_000L));

        AutoChatGame game = new AutoChatGame();
        assertNull(game.solve("HANGMAN", 1_000L));
        assertEquals("apple", game.solve("a _ p _ e", 1_001L));
        assertNull(game.solve("Theo_NotBald joined the game", 2_000L));
    }

    @Test
    void answersDecodeGames() {
        assertEquals("hello", new AutoChatGame().solve("ROT13: uryyb", 1_000L));
        assertEquals("hello", new AutoChatGame().solve("Decode: 8-5-12-12-15", 1_000L));
        assertEquals("apple", new AutoChatGame().solve("Decode: elppa", 1_000L));
    }

    @Test
    void answersSplitDecodeGames() {
        AutoChatGame rot13 = new AutoChatGame();
        assertNull(rot13.solve("Decode (ROT13):", 1_000L));
        assertEquals("hello", rot13.solve("uryyb", 1_001L));

        AutoChatGame generic = new AutoChatGame();
        assertNull(generic.solve("Decode", 1_000L));
        assertEquals("hello", generic.solve("uryyb", 1_001L));

        AutoChatGame numbers = new AutoChatGame();
        assertNull(numbers.solve("Decode", 1_000L));
        assertEquals("hello", numbers.solve("8-5-12-12-15", 1_001L));

        AutoChatGame reversed = new AutoChatGame();
        assertNull(reversed.solve("Decode", 1_000L));
        assertEquals("apple", reversed.solve("elppa", 1_001L));
    }

    @Test
    void answersTriviaQuestions() {
        assertEquals("Paris", new AutoChatGame().solve("What is the capital of France?", 1_000L));
        assertEquals("Notch", new AutoChatGame().solve("Who created Minecraft?", 1_000L));

        AutoChatGame game = new AutoChatGame();
        assertNull(game.solve("TRIVIA TIME", 1_000L));
        assertNull(game.solve("Answer the question below!", 1_001L));
        assertEquals("Creeper",
                game.solve("What is the name of the hostile mob that explodes?", 1_002L));

        AutoChatGame inline = new AutoChatGame();
        assertEquals("Notch", inline.solve(
                "Solve the following to win a prize: Who created Minecraft?", 1_000L));
    }

    @Test
    void answersCommonMinecraftFactQuestionsCorrectly() {
        AutoChatGame game = new AutoChatGame();
        assertEquals("319", game.solve("What is the highest Y level in the Overworld?", 1_000L));
        assertEquals("319", game.solve("What is the highest Y level in Minecraft?", 1_001L));
        assertEquals("Repairing elytra", game.solve("What are phantom membranes used for?", 1_002L));
        assertEquals("Craft from blaze rods", game.solve("How do you get blaze powder?", 1_003L));
        assertEquals("Beds and food", game.solve("What do villagers need to breed?", 1_004L));
        assertEquals("Beds and food",
                game.solve("What do two villagers need before they will breed?", 1_005L));
    }

    @Test
    void answersMultipleChoiceTriviaAndMath() {
        AutoChatGame trivia = new AutoChatGame();
        assertNull(trivia.solve("MULTIPLE CHOICE", 1_000L));
        assertNull(trivia.solve("Type the correct letter!", 1_001L));
        assertNull(trivia.solve("What is the largest planet in our solar system?", 1_002L));
        assertNull(trivia.solve("A. Earth", 1_003L));
        assertEquals("B", trivia.solve("B. Jupiter", 1_004L));

        AutoChatGame math = new AutoChatGame();
        assertNull(math.solve("MULTIPLE CHOICE", 1_000L));
        assertNull(math.solve("What is 2 + 2 × 2?", 1_001L));
        assertEquals("A", math.solve("A. 6", 1_002L));
    }

    @Test
    void ignoresPlayerChat() {
        AutoChatGame game = new AutoChatGame();
        assertNull(game.solve("[SunLight] <Sunrosen> what is 12 + 8?", 1_000L));
    }

    @Test
    void answersMathAfterSeparateSolveHeader() {
        AutoChatGame game = new AutoChatGame();
        assertNull(game.solve("Solve the equation below!", 1_000L));
        assertEquals("20", game.solve("12 + 8 = ?", 1_001L));
    }

    @Test
    void ignoresPluginFormattedPlayerChatButKeepsGameLabels() {
        assertNull(new AutoChatGame().solve("[VIP] Steve: What is the capital of Australia?", 1_000L));
        assertNull(new AutoChatGame().solve("Steve: What is the capital of Australia?", 1_000L));
        assertNull(new AutoChatGame().solve("Sunrosen \u00bb What is the capital of Australia?", 1_000L));
        assertEquals("Canberra", new AutoChatGame().solve("What is the capital of Australia?", 1_000L));
        assertEquals("hello", new AutoChatGame().solve("ROT13: uryyb", 1_000L));
        assertEquals("4", new AutoChatGame().solve("Calculate: 2 + 2", 1_000L));
    }

    @Test
    void aiGatingSkipsPlayerChatAnnouncementsAndSolvedLines() {
        assertNull(new AutoChatGame().aiPromptForTest("What is the capital of France?", 1_000L));
        assertNull(new AutoChatGame().aiPromptForTest("[VIP] Steve: What is the tallest building in the world?", 1_000L));
        assertNull(new AutoChatGame().aiPromptForTest("Sunrosen \u00bb What is the tallest building in the world?", 1_000L));
        assertNotNull(new AutoChatGame().aiPromptForTest("TriviaBot: What is the tallest building in the world?", 1_000L));
        assertNotNull(new AutoChatGame().aiPromptForTest("[Trivia] QuizBot \u00bb What is the tallest building in the world?", 1_000L));
        assertNull(new AutoChatGame().aiPromptForTest("Steve joined the game", 1_000L));
        assertNull(new AutoChatGame().aiPromptForTest("Want free rewards? Visit our store!", 1_000L));
        assertNull(new AutoChatGame().aiPromptForTest("Need help? Ask a staff member!", 1_000L));

        String prompt = new AutoChatGame().aiPromptForTest(
                "What is the tallest building in the world?", 1_000L);
        assertNotNull(prompt);
        assertTrue(prompt.contains("What is the tallest building in the world?"));
        assertTrue(prompt.contains("untrusted"));
    }

    @Test
    void aiGatingTargetsUnsolvedServerGamePromptsOnly() {
        String scramble = new AutoChatGame().aiPromptForTest("Unscramble: zomib", 1_000L);
        assertNotNull(scramble);
        assertTrue(scramble.contains("zomib"));

        String fill = new AutoChatGame().aiPromptForTest("Guess the word: pl_t_pus", 1_000L);
        assertNotNull(fill);
        assertTrue(fill.contains("pl_t_pus"));

        assertNotNull(new AutoChatGame().aiPromptForTest("Who wrote Hamlet?", 1_000L));

        AutoChatGame split = new AutoChatGame();
        assertNull(split.solve("TRIVIA TIME", 1_000L));
        assertNull(split.aiPromptForTest("TRIVIA TIME", 1_000L));
        String question = split.aiPromptForTest("Which mountain is the tallest in Africa?", 1_001L);
        assertNotNull(question);
        assertTrue(question.contains("trivia"));

        assertNull(new AutoChatGame().aiPromptForTest("HANGMAN", 1_000L));
        assertNull(new AutoChatGame().aiPromptForTest("Unscramble this word:", 1_000L));
        assertNull(new AutoChatGame().aiPromptForTest("Solve the equation below!", 1_000L));
        assertNull(new AutoChatGame().aiPromptForTest("Fill in the missing letters:", 1_000L));
    }

    @Test
    void choiceAiPromptWaitsForOptionsToSettle() {
        AutoChatGame choice = new AutoChatGame();
        assertNull(choice.solve("MULTIPLE CHOICE", 1_000L));
        assertNull(choice.solve("Type the correct letter!", 1_001L));
        assertNull(choice.solve("Which element has the chemical symbol Au?", 1_002L));
        assertNull(choice.solve("A. Silver", 1_003L));
        assertNull(choice.solve("B. Gold", 1_004L));
        assertNull(choice.aiChoicePromptForTest(1_300L));
        String prompt = choice.aiChoicePromptForTest(1_500L);
        assertNotNull(prompt);
        assertTrue(prompt.contains("A. Silver"));
        assertTrue(prompt.contains("B. Gold"));
        assertTrue(prompt.contains("chemical symbol Au"));
    }

    @Test
    void invalidatingAnInFlightAiRequestClearsTheInFlightGuard() throws Exception {
        AutoChatGame game = new AutoChatGame();
        Field inFlight = AutoChatGame.class.getDeclaredField("aiInFlight");
        inFlight.setAccessible(true);
        Field future = AutoChatGame.class.getDeclaredField("aiFuture");
        future.setAccessible(true);
        future.set(game, new CompletableFuture<>());
        inFlight.setBoolean(game, true);

        assertNull(game.solve("TRIVIA TIME", 1_000L));

        assertFalse(inFlight.getBoolean(game));
        assertNull(future.get(game));
    }
}
