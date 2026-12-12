package bl.module.misc;

import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import bl.AgentLog;
import bl.mc.Reflect;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;
import bl.render.ChatWatcher;

/**
 * Watches server chat for the usual chat-game prompts and answers them after a
 * configurable, slightly random reaction time.
 *
 * <p>Server plugins are inconsistent: some put the whole game on one line, some
 * print a header and put the question on the next line, and some only print
 * {@code 12 + 8 = ?} or a scrambled word. A short-lived context is kept when a
 * header is seen, so the following bare word or equation can be answered too.
 * Supported games are arithmetic, type/say, reverse/unreverse and
 * unscramble.</p>
 */
public final class AutoChatGame extends Module {

    private static final Pattern MATH = Pattern.compile(
            "(?<![\\d.])(-?\\d+(?:\\.\\d+)?(?:\\s*[+\\-*/x\\u00d7\\u00f7]\\s*-?\\d+(?:\\.\\d+)?)+)");
    private static final Pattern TYPE_COLON = Pattern.compile(
            "(?i)(?<![a-z])(?:type|say|write|send)\\s*"
                    + "(?:the\\s+word|this\\s+word|in\\s+this\\s+word|in\\s+chat|this\\s+in\\s+chat)?"
                    + "\\s*[:\\-]\\s*[\"']?([A-Za-z0-9_-]{2,32})[\"']?");
    private static final Pattern TYPE_END = Pattern.compile(
            "(?i)(?<![a-z])(?:type|say|write|send)\\s+"
                    + "(?:the\\s+word\\s+|this\\s+word\\s+)?"
                    + "[\"']?([A-Za-z0-9_-]{2,32})[\"']?\\s*[.!]*$");
    private static final Pattern UNSCRAMBLE_COLON = Pattern.compile(
            "(?i)(?<![a-z])unscramble\\s*"
                    + "(?:the\\s+word|this\\s+word|in\\s+this\\s+word)?"
                    + "\\s*[:\\-]\\s*[\"']?([A-Za-z]{3,24})[\"']?");
    private static final Pattern UNSCRAMBLE_END = Pattern.compile(
            "(?i)(?<![a-z])unscramble\\s+(?:the\\s+word\\s+|this\\s+word\\s+)?"
                    + "[\"']?([A-Za-z]{3,24})[\"']?\\s*[.!]*$");
    private static final Pattern REVERSE_COLON = Pattern.compile(
            "(?i)(?<![a-z])(?:(?:un)?reverse|backwards)\\s*"
                    + "(?:the\\s+word|this\\s+word|in\\s+this\\s+word)?"
                    + "\\s*[:\\-]\\s*[\"']?([A-Za-z]{2,24})[\"']?");
    private static final Pattern REVERSE_END = Pattern.compile(
            "(?i)(?<![a-z])(?:(?:un)?reverse|backwards)\\s+"
                    + "(?:the\\s+word\\s+|this\\s+word\\s+)?"
                    + "[\"']?([A-Za-z]{2,24})[\"']?\\s*[.!]*$");

    private static final Set<String> STOP_WORDS = Set.of(
            "a", "an", "the", "this", "that", "in", "to", "for", "of", "and", "or",
            "is", "are", "be", "word", "words", "type", "say", "write", "send",
            "fast", "quick", "first", "chat", "game", "below", "now", "here", "it",
            "answer", "correct", "message", "chatgame", "next", "please");

    /** Common unscramble words, including the usual Minecraft/server vocabulary. */
    private static final String[] WORDS = {
            "apple", "anchor", "arrow", "autumn", "banana", "beacon", "bedrock", "black",
            "blaze", "blue", "book", "bow", "bridge", "bucket", "candle", "castle",
            "cherry", "chest", "chicken", "coal", "coffee", "cookie", "copper", "creeper",
            "crystal", "diamond", "dragon", "dream", "emerald", "ender", "enderman", "farm",
            "feather", "fire", "flower", "friend", "game", "gaming", "ghast", "glass",
            "gold", "golden", "grass", "green", "happy", "heart", "hero", "house",
            "iron", "lava", "lemon", "light", "lucky", "mace", "magic", "melon",
            "mine", "minecraft", "money", "moon", "music", "nether", "night", "orange",
            "paper", "pearl", "pizza", "player", "portal", "potion", "purple", "puzzle",
            "rain", "redstone", "reward", "river", "secret", "server", "shield", "silver",
            "skeleton", "slime", "snow", "spider", "spring", "star", "stone", "summer",
            "sword", "tower", "totem", "tree", "trident", "village", "water", "white",
            "winner", "winter", "wither", "wood", "yellow", "zombie",
            "armor", "helmet", "chestplate", "leggings", "boots", "pickaxe", "shovel",
            "axe", "hoe", "shears", "compass", "clock", "torch", "lantern", "campfire",
            "furnace", "crafting", "table", "anvil", "grindstone", "enchant", "shelf",
            "barrel", "crate", "shulker", "enderchest", "smoker", "stonecutter", "loom",
            "brewing", "cauldron", "hopper", "dropper", "dispenser", "observer", "piston",
            "repeater", "comparator", "lever", "button", "tripwire", "daylight", "sensor",
            "amethyst", "geode", "goat", "horn", "echo", "shard", "warden", "ancient",
            "city", "obsidian", "respawn", "glowstone", "netherite", "scrap", "smithing",
            "template", "lodestone", "conduit", "sponge", "kelp", "seagrass", "coral",
            "bubble", "pickle", "turtle", "egg", "dolphin", "squid", "glow", "axolotl",
            "guardian", "elder", "prismarine", "nautilus", "shell", "ocean", "beach",
            "island", "lake", "pond", "waterfall", "stream", "cave", "mountain", "hill",
            "forest", "jungle", "desert", "savanna", "taiga", "tundra", "swamp",
            "mangrove", "badlands", "meadow", "grove", "peaks", "bamboo", "spruce",
            "birch", "oak", "acacia", "moss", "vine", "fern", "rose", "tulip",
            "daisy", "orchid", "lily", "sunflower", "wheat", "carrot", "potato",
            "beetroot", "pumpkin", "sugar", "cane", "cocoa", "bean", "bread", "cake",
            "pie", "stew", "soup", "beef", "pork", "mutton", "rabbit", "fish", "salmon",
            "cod", "tropical", "pufferfish", "berries", "honey", "bottle", "milk",
            "chorus", "fruit", "mushroom", "suspicious", "comb", "block", "dye", "wool",
            "carpet", "bed", "banner", "sign", "item", "frame", "painting", "stand",
            "lectern", "note", "jukebox", "disc", "record", "bell", "sniffer", "frog",
            "tadpole", "cat", "dog", "wolf", "fox", "bear", "panda", "polar", "lion",
            "tiger", "elephant", "giraffe", "zebra", "horse", "donkey", "mule", "llama",
            "camel", "sheep", "cow", "pig", "whale", "shark", "octopus", "crab",
            "lobster", "seal", "penguin", "owl", "eagle", "hawk", "parrot", "bat",
            "bee", "butterfly", "moth", "ant", "scorpion", "snake", "lizard", "toad",
            "witch", "golem", "villager", "trader", "farmer", "miner", "builder",
            "hunter", "archer", "mage", "healer", "rogue", "guard", "thief", "pirate",
            "ninja", "samurai", "viking", "titan", "demon", "angel", "spirit", "soul",
            "spell", "curse", "charm", "elixir", "rune", "sigil", "altar", "shrine",
            "temple", "road", "gate", "fence", "hut", "barn", "mill", "inn", "shop",
            "bank", "market", "town", "fort", "camp", "tent", "ship", "boat", "raft",
            "sail", "harbor", "coast", "season", "month", "week", "day", "noon", "dusk",
            "dawn", "today", "tomorrow", "yesterday", "hour", "minute", "second", "time",
            "chronos", "boost", "daily", "vault", "key", "rank", "tier", "rift", "stash",
            "energy", "gear", "tutorial", "trade", "resource", "vote", "spawn", "lobby",
            "kit", "pvp", "smp", "hub", "free", "bonus", "point", "score", "level",
            "quest", "event", "party", "friend", "team", "guild", "clan", "boss", "raid",
            "dungeon", "loot", "drop", "chest", "shop", "coin", "token", "gem", "ore",
            "bar", "ingot", "nugget", "dust", "crystal", "shard", "scroll", "map"
    };

    private static final long CONTEXT_MILLIS = 6_000L;

    private enum Game {
        NONE,
        TYPE,
        UNSCRAMBLE,
        REVERSE,
        MATH
    }

    private final Setting solveMath = setting(Setting.bool("Solve maths", true));
    private final Setting typeAnswers = setting(Setting.bool("Type answers", true));
    private final Setting unscramble = setting(Setting.bool("Unscramble", true));
    private final Setting reverse = setting(Setting.bool("Reverse", true));
    private final Setting minReaction = setting(Setting.integer("Minimum reaction (ms)", 200, 0, 5000));
    private final Setting maxReaction = setting(Setting.integer("Maximum reaction (ms)", 450, 0, 5000));
    private final Setting hardExtra = setting(Setting.integer("Hard question extra (ms)", 350, 0, 5000));
    private final Setting maxAnswerLength = setting(Setting.integer("Maximum answer length", 32, 1, 128));
    private final Setting answerCooldown = setting(Setting.integer("Answer cooldown", 40, 0, 200));

    private final ChatWatcher chat = new ChatWatcher();
    private final Random random = new Random();

    private long enabledAt;
    private long nextAnswerAt;
    private long cooldownUntil;
    private long contextUntil;
    private Game context = Game.NONE;
    private String pendingAnswer;

    public AutoChatGame() {
        super("AutoChatGame", Category.MISC);
    }

    @Override
    protected void onEnable() {
        chat.clear();
        enabledAt = System.currentTimeMillis();
        pendingAnswer = null;
        nextAnswerAt = 0L;
        cooldownUntil = 0L;
        contextUntil = 0L;
        context = Game.NONE;
    }

    @Override
    protected void onDisable() {
        pendingAnswer = null;
        nextAnswerAt = 0L;
        contextUntil = 0L;
        context = Game.NONE;
    }

    @Override
    protected void onTick() {
        Object player = Reflect.player();
        if (player == null) {
            return;
        }
        long now = System.currentTimeMillis();
        // The first poll sees the existing history; do not answer an old game.
        if (now - enabledAt < 1200L) {
            chat.drain(now);
            return;
        }
        if (pendingAnswer != null) {
            if (now >= nextAnswerAt) {
                send(pendingAnswer);
                pendingAnswer = null;
                cooldownUntil = now + answerCooldown.getInt() * 50L;
            }
            return;
        }
        if (now < cooldownUntil) {
            return;
        }
        for (String line : chat.drain(now)) {
            String reply = solve(line, now);
            if (reply == null || reply.isBlank()
                    || reply.length() > maxAnswerLength.getInt()) {
                continue;
            }
            int low = Math.min(minReaction.getInt(), maxReaction.getInt());
            int high = Math.max(minReaction.getInt(), maxReaction.getInt());
            long delay = high <= low ? low : low + random.nextInt(high - low + 1);
            if (isHard(line)) {
                delay += hardExtra.getInt();
            }
            pendingAnswer = reply;
            nextAnswerAt = now + delay;
            break;
        }
    }

    /**
     * Turns one chat line into an answer, or updates the short-lived game
     * context when the line is only a header. Package-private for tests.
     */
    String solve(String message, long now) {
        String line = clean(message);
        if (line.isEmpty()) {
            return null;
        }
        if (now > contextUntil) {
            context = Game.NONE;
        }
        String lower = line.toLowerCase(Locale.ROOT);
        Game header = header(lower);
        if (header != Game.NONE) {
            context = header;
            contextUntil = now + CONTEXT_MILLIS;
        }
        String direct = direct(line);
        if (direct != null) {
            context = Game.NONE;
            return direct;
        }
        return contextual(line);
    }

    private Game header(String lower) {
        if (lower.contains("unscramble") || lower.contains("scrambled word")) {
            return Game.UNSCRAMBLE;
        }
        if (lower.contains("unreverse") || lower.contains("backwards")
                || lower.contains("reverse")) {
            return Game.REVERSE;
        }
        if (lower.contains("solve") || lower.contains("equation") || lower.contains("math")) {
            return Game.MATH;
        }
        if (lower.contains("first to type") || lower.contains("first one to type")
                || lower.contains("first person to type")
                || lower.contains("type the word") || lower.contains("type this word")
                || lower.contains("type in this word")
                || lower.contains("say the word") || lower.contains("say this word")
                || lower.contains("write the word") || lower.contains("write this word")
                || lower.contains("guess the word") || lower.contains("chat game")
                || lower.contains("reaction game")) {
            return Game.TYPE;
        }
        return Game.NONE;
    }

    private String direct(String line) {
        if (reverse.getBool()) {
            Matcher matcher = REVERSE_COLON.matcher(line);
            if (matcher.find()) {
                String answer = reverseWord(matcher.group(1));
                if (answer != null) {
                    return answer;
                }
            }
            matcher = REVERSE_END.matcher(line);
            if (matcher.find()) {
                String answer = reverseWord(matcher.group(1));
                if (answer != null) {
                    return answer;
                }
            }
        }
        if (unscramble.getBool()) {
            Matcher matcher = UNSCRAMBLE_COLON.matcher(line);
            if (matcher.find()) {
                String answer = unscrambleAnswer(matcher.group(1));
                if (answer != null) {
                    return answer;
                }
            }
            matcher = UNSCRAMBLE_END.matcher(line);
            if (matcher.find()) {
                String answer = unscrambleAnswer(matcher.group(1));
                if (answer != null) {
                    return answer;
                }
            }
        }
        if (typeAnswers.getBool()) {
            Matcher matcher = TYPE_COLON.matcher(line);
            if (matcher.find()) {
                String answer = typeAnswer(matcher.group(1));
                if (answer != null) {
                    return answer;
                }
            }
            matcher = TYPE_END.matcher(line);
            if (matcher.find()) {
                String answer = typeAnswer(matcher.group(1));
                if (answer != null) {
                    return answer;
                }
            }
        }
        if (solveMath.getBool() && line.indexOf('(') < 0 && line.indexOf(')') < 0) {
            // A regex cannot safely take a sub-expression out of nested
            // parentheses, so leave those questions alone rather than answer
            // only the first part of the equation.
            Matcher matcher = MATH.matcher(line);
            if (matcher.find() && mathQuestion(line, matcher)) {
                Double value = evaluate(matcher.group(1));
                if (value != null && Double.isFinite(value)) {
                    return format(value);
                }
            }
        }
        return null;
    }

    private String contextual(String line) {
        return switch (context) {
            case TYPE -> {
                if (!typeAnswers.getBool()) {
                    yield null;
                }
                String value = afterLabel(line, "word", "answer", "type", "say");
                if (value == null) {
                    value = bareWord(line);
                }
                yield typeAnswer(value);
            }
            case UNSCRAMBLE -> {
                if (!unscramble.getBool()) {
                    yield null;
                }
                String value = afterLabel(line, "scrambled\\s+word", "scrambled", "word");
                if (value == null) {
                    value = bareWord(line);
                }
                yield value == null ? null : unscrambleAnswer(value);
            }
            case REVERSE -> {
                if (!reverse.getBool()) {
                    yield null;
                }
                String value = afterLabel(line, "reversed\\s+word", "reversed", "backwards", "word");
                if (value == null) {
                    value = bareWord(line);
                }
                yield value == null ? null : reverseWord(value);
            }
            case MATH -> {
                if (!solveMath.getBool()) {
                    yield null;
                }
                String value = afterLabel(line, "equation", "math", "question");
                yield value == null ? null : mathFrom(value);
            }
            case NONE -> null;
        };
    }

    /** True when the arithmetic expression is being asked as a question. */
    private boolean mathQuestion(String line, Matcher matcher) {
        if (context == Game.MATH) {
            return true;
        }
        if (line.indexOf('?') >= 0 || line.indexOf('=') >= 0) {
            return true;
        }
        String around = (line.substring(0, matcher.start()) + " "
                + line.substring(matcher.end())).trim();
        around = around.replaceAll("[\\[\\]{}<>|:;•·»«!.,()]", " ").trim();
        return around.isEmpty();
    }

    private static String afterLabel(String line, String... labels) {
        for (String label : labels) {
            Matcher matcher = Pattern.compile(
                    "(?i)(?<![a-z])" + label + "\\s*(?:is|:)\\s*(.+)$").matcher(line);
            if (!matcher.find()) {
                continue;
            }
            String value = matcher.group(1).trim()
                    .replaceAll("^[\"']|[\"']$", "").trim();
            if (!value.isEmpty()) {
                return value;
            }
        }
        return null;
    }

    private static String bareWord(String line) {
        String value = line.trim()
                .replaceAll("^[\"']|[\"']$", "")
                .replaceAll("[.!?,;:]+$", "")
                .trim();
        if (value.matches("[A-Za-z0-9_-]{2,32}")) {
            return value;
        }
        if (value.matches("(?:[A-Za-z]\\s+){2,24}[A-Za-z]")) {
            return value.replaceAll("\\s+", "");
        }
        return null;
    }

    private static String typeAnswer(String value) {
        String token = firstToken(value);
        if (token == null || token.length() < 2) {
            return null;
        }
        return STOP_WORDS.contains(token.toLowerCase(Locale.ROOT)) ? null : token;
    }

    private static String firstToken(String value) {
        if (value == null) {
            return null;
        }
        String token = value.trim().split("\\s+")[0];
        token = token.replaceAll("^[\"']|[\"']$", "")
                .replaceAll("^[^A-Za-z0-9_-]+|[^A-Za-z0-9_-]+$", "");
        return token.isEmpty() ? null : token;
    }

    private static String reverseWord(String value) {
        String token = firstToken(value);
        return token == null ? null : new StringBuilder(token).reverse().toString();
    }

    private String mathFrom(String text) {
        Matcher matcher = MATH.matcher(text);
        if (!matcher.find()) {
            return null;
        }
        Double value = evaluate(matcher.group(1));
        return value == null || !Double.isFinite(value) ? null : format(value);
    }

    private static boolean isHard(String line) {
        int operators = 0;
        for (char character : line.toCharArray()) {
            if (character == '+' || character == '-' || character == '*'
                    || character == '/' || character == 'x' || character == 'X'
                    || character == '\u00d7' || character == '\u00f7') {
                operators++;
            }
        }
        return line.length() > 60 || operators > 1;
    }

    private static String clean(String message) {
        return message.replaceAll("\u00a7.", "").trim();
    }

    private static String unscrambleAnswer(String letters) {
        String cleaned = letters.replaceAll("[^A-Za-z]", "");
        if (cleaned.length() < 3 || cleaned.length() > 24) {
            return null;
        }
        String wanted = sort(cleaned.toLowerCase(Locale.ROOT));
        for (String word : WORDS) {
            if (word.length() == cleaned.length() && sort(word).equals(wanted)) {
                return word;
            }
        }
        return null;
    }

    private static String sort(String value) {
        char[] characters = value.toCharArray();
        java.util.Arrays.sort(characters);
        return new String(characters);
    }

    private static String format(double value) {
        if (Math.abs(value - Math.rint(value)) < 0.000001) {
            return Long.toString(Math.round(value));
        }
        String text = String.format(Locale.ROOT, "%.2f", value);
        while (text.endsWith("0")) {
            text = text.substring(0, text.length() - 1);
        }
        return text.endsWith(".") ? text.substring(0, text.length() - 1) : text;
    }

    private static Double evaluate(String expression) {
        try {
            return new Parser(expression).parse();
        } catch (RuntimeException error) {
            return null;
        }
    }

    private void send(String answer) {
        Object minecraft = Reflect.instance();
        Object network = minecraft == null ? null : Reflect.call(minecraft, "getNetworkHandler");
        if (network == null) {
            return;
        }
        AgentLog.info("[Bald AutoChat] answering \"" + answer + "\"");
        if (!Reflect.invoke(network, "sendChatMessage", answer)) {
            Reflect.invoke(network, "sendChatCommand", answer);
        }
    }

    /** Small recursive-descent parser; no script engine is available in the agent. */
    private static final class Parser {

        private final String text;
        private int index;

        Parser(String text) {
            this.text = text.replace('\u00d7', '*').replace('\u00f7', '/')
                    .replace('x', '*').replace('X', '*');
        }

        double parse() {
            double value = expression();
            skip();
            if (index != text.length()) {
                throw new IllegalArgumentException("Trailing input");
            }
            return value;
        }

        private double expression() {
            double value = term();
            while (true) {
                skip();
                if (take('+')) {
                    value += term();
                } else if (take('-')) {
                    value -= term();
                } else {
                    return value;
                }
            }
        }

        private double term() {
            double value = factor();
            while (true) {
                skip();
                if (take('*')) {
                    value *= factor();
                } else if (take('/')) {
                    value /= factor();
                } else {
                    return value;
                }
            }
        }

        private double factor() {
            skip();
            if (take('-')) {
                return -factor();
            }
            if (take('+')) {
                return factor();
            }
            if (take('(')) {
                double value = expression();
                skip();
                if (!take(')')) {
                    throw new IllegalArgumentException("Missing )");
                }
                return value;
            }
            int start = index;
            while (index < text.length()
                    && (Character.isDigit(text.charAt(index)) || text.charAt(index) == '.')) {
                index++;
            }
            if (start == index) {
                throw new IllegalArgumentException("Expected a number");
            }
            return Double.parseDouble(text.substring(start, index));
        }

        private boolean take(char character) {
            skip();
            if (index < text.length() && text.charAt(index) == character) {
                index++;
                return true;
            }
            return false;
        }

        private void skip() {
            while (index < text.length() && Character.isWhitespace(text.charAt(index))) {
                index++;
            }
        }
    }
}
