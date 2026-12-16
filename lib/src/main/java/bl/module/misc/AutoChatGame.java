package bl.module.misc;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import bl.AgentLog;
import bl.mc.Reflect;
import bl.mc.RuntimeMappings;
import bl.mc.Types;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;
import bl.render.ChatWatcher;

/**
 * Watches server chat for common chat-game prompts and answers them after a
 * configurable reaction time with percentage-based variation.
 *
 * <p>Server plugins use many layouts: some put the whole game on one line,
 * some print a title and put the question on the next line, and some only
 * print a bare equation, word or pattern. A short-lived context is kept when a
 * header is seen so the following line can be answered too. Supported games:
 * arithmetic (including parentheses, powers, square roots, percentages and
 * number words), type/say/reaction/copy (words and phrases), reverse/unreverse,
 * unscramble, fill-in-the-blank/completion/hangman, decode (ROT13, A1Z26 and
 * reversed words), trivia and multiple choice.</p>
 *
 * <p>By default the answer is typed into the real Minecraft chat screen one
 * key at a time, like a player. The typing speed follows the question
 * difficulty, and some answers include a wrong key or swapped letters that are
 * fixed with backspace before the answer is sent. The timing variation setting
 * adds a random percentage change to every delay, including reactions, typing,
 * pauses and correction keystrokes, so repeated answers do not use exact times.</p>
 */
public final class AutoChatGame extends Module {

    /** True while the bot owns the chat screen and must keep player input out. */
    private static volatile boolean typingProtected;
    private static volatile long typingProtectedUntil;

    private static final Pattern TYPE_PREFIX = Pattern.compile(
            "(?i)^(?:\\s*\\[[^\\]]{1,24}\\]\\s*)*(?:the\\s+)?(?:please\\s+)?"
                    + "(?:(?:first\\s+.*?|be\\s+the\\s+first\\s+)to\\s+)?"
                    + "(?:(?:fast|reaction|quick)\\s+)?"
                    + "(retype|type|say|write|spell|echo|copy|repeat)\\b");
    private static final Pattern TYPE_QUOTED = Pattern.compile(
            "(?i)\\b(?:retype|type|say|write|spell|echo|copy|repeat)\\b"
                    + "[^\"'`]{0,60}?[\"'`]([^\"'`]{1,120})[\"'`]");
    private static final Pattern TYPE_INLINE = Pattern.compile(
            "(?i)\\b(?:retype|type|say|write|spell|echo)\\b"
                    + "(?:\\s+(?:the|this|a|an|following|word|phrase|message|text|sentence|answer|code"
                    + "|letters?|in|chat|exactly|correctly|carefully|out|fast|quickly|now))*"
                    + "\\s+[\"']?([A-Za-z0-9_\\-]{2,64})[\"']?");
    private static final Pattern TYPE_ANY_WORD = Pattern.compile(
            "(?i)\\b(?:type|say|write|send|enter)\\s+any(?:thing|\\s+word|\\s+message|\\s+text)\\b");
    private static final Pattern TYPE_REST = Pattern.compile(
            "(?i)^(?:the\\s+)?(?:please\\s+)?(?:(?:first\\s+.*?|be\\s+the\\s+first\\s+)to\\s+)?"
                    + "(?:retype|type|say|write|spell|echo)\\s+"
                    + "(?:it\\s+|this\\s+|the\\s+(?:word|phrase|text|answer|message)\\s+)?"
                    + "(.+)$");

    private static final Pattern REVERSE_LABEL = Pattern.compile(
            "(?i)\\b(?:unreverse|reverse|backwards|backward)\\b\\s*"
                    + "(?:(?:the|this|a)\\b\\s*)?(?:(?:word|phrase|text|letters?)\\s*)?"
                    + "(?:(?:is|in\\s+reverse)\\s*)?[:\\-]\\s*"
                    + "[\"']?([A-Za-z][A-Za-z\\- ]{1,48})");
    private static final Pattern REVERSE_BEFORE = Pattern.compile(
            "(?i)\\b(?:type|spell|say|write|enter|send|copy|repeat|what\\s+is|what's|whats)\\b\\s+"
                    + "(?:(?:the|this|a)\\s+)?(?:(?:word|phrase|text|letters?)\\s+)?"
                    + "[\"']?([A-Za-z][A-Za-z\\-]{1,32})[\"']?\\s+"
                    + "(?:backwards|backward|in\\s+reverse|reversed)\\b");
    private static final Pattern REVERSE_END = Pattern.compile(
            "(?i)\\b(?:unreverse|reverse|backwards|backward)\\b\\s+"
                    + "(?:(?:the|this|a)\\s+)?(?:(?:word|phrase|text|letters?)\\s+)?"
                    + "[\"']?([A-Za-z][A-Za-z\\-]{1,32})[\"']?\\s*[.!?]*$");
    private static final Pattern REVERSE_AFTER = Pattern.compile(
            "(?i)\\b(?:type|write|say|spell|send|enter|copy|repeat)\\s+"
                    + "(?:it|this|the\\s+(?:word|phrase|text|letters?))\\s+"
                    + "(?:backwards|backward|in\\s+reverse|reversed)\\b\\s*[:\\-]?\\s*"
                    + "([A-Za-z][A-Za-z\\- ]{1,64})");

    private static final Pattern UNSCRAMBLE_LABEL = Pattern.compile(
            "(?i)\\b(?:unscramble|unscrambled|scramble|scrambled|anagram|jumble|jumbled)\\b\\s*"
                    + "(?:(?:the|this|a)\\b\\s*)?(?:(?:scrambled|jumbled|mixed)\\s+)?"
                    + "(?:(?:word|letters?|phrase)\\s*)?[:\\-]\\s*[\"']?"
                    + "([A-Za-z][A-Za-z ]{2,48})");
    private static final Pattern UNSCRAMBLE_END = Pattern.compile(
            "(?i)\\b(?:unscramble|unscrambled|scramble|scrambled|anagram|jumble|jumbled)\\b\\s+"
                    + "(?:(?:the|this|a)\\s+)?(?:(?:scrambled|jumbled|mixed)\\s+)?"
                    + "(?:(?:word|letters?|phrase)\\s+)?[\"']?"
                    + "([A-Za-z][A-Za-z ]{2,48}?)[\"']?\\s*[.!?]*$");

    private static final Pattern CHOICE_OPTION = Pattern.compile(
            "^[\\s\\u2022\\u00b7\\u00bb>\\-]*([A-Ha-h])\\s*[).:\\-]\\s*(.+)$");
    private static final Pattern CHOICE_LETTER_SPACE = Pattern.compile(
            "^([A-Ha-h])\\s+(\\S.*)$");
    private static final Pattern WORD_BLOCK = Pattern.compile(
            "(?<![A-Za-z0-9_])[A-Za-z_]+(?:\\s+[A-Za-z_]+)*");
    private static final Pattern PERCENT_OF = Pattern.compile(
            "(?i)(\\d+(?:\\.\\d+)?)\\s*(?:%|percent)\\s+of\\s+(\\d+(?:\\.\\d+)?)");
    private static final Pattern SQRT_WORDS = Pattern.compile(
            "(?i)(?:square\\s+root\\s+of|sqrt)\\s*\\(?\\s*(\\d+(?:\\.\\d+)?)\\s*\\)?");
    private static final Pattern SQUARED = Pattern.compile(
            "(?i)(\\d+(?:\\.\\d+)?)\\s*squared\\b");
    private static final Pattern CUBED = Pattern.compile(
            "(?i)(\\d+(?:\\.\\d+)?)\\s*cubed\\b");
    private static final Pattern SIMPLE_SQRT = Pattern.compile(
            "^\\u221a\\s*(\\d+(?:\\.\\d+)?)$");
    private static final Pattern DECODE_NUMBERS = Pattern.compile(
            "(?<![\\d.])((?:\\d{1,2}[\\s,.\\-]+){2,}\\d{1,2})(?![\\d.])");
    private static final Pattern DECODE_PAYLOAD = Pattern.compile(
            "(?i)\\b(?:decode|decrypt|decipher|rot13|a1z26)\\b\\s*"
                    + "(?:(?:this|the|following|a)\\s+)?"
                    + "(?:(?:secret\\s+)?(?:word|code|message|cipher|text|letters?|phrase)\\s*)?"
                    + "(?:(?:is|using|with|in)\\s+(?:rot13|a1z26|numbers?|letters?)\\s*)?"
                    + "[:\\-]?\\s*(.+)$");
    private static final Pattern BRACKET_PREFIX = Pattern.compile("^(?:\\[[^\\]]{1,24}\\]\\s*)+");
    private static final Pattern BULLET_PREFIX = Pattern.compile("^[\\u2022\\u00b7\\u00bb>\\-]+\\s*");
    private static final Pattern BRAND_PREFIX = Pattern.compile(
            "(?i)^(?:[A-Za-z][A-Za-z0-9 _-]{0,24}\\s*(?:\u00bb|\u279c|\u2192)\\s*"
                    + "|(?:chat\\s*games?|skchatgames|rexchatgames|rnchatgames|ultrachatgames"
                    + "|ultra\\s*chat\\s*games?)\\s*(?:>|[:|])\\s*)");
    private static final Pattern GAME_LABEL_DASH = Pattern.compile(
            "^([A-Za-z][A-Za-z ]{1,22})\\s+-\\s+(.+)$");
    private static final Pattern ICON_TOKEN = Pattern.compile(
            "\\[(?:(?:[A-Za-z0-9_]+/){1,3}[A-Za-z0-9_./@-]+|(?:sprite|font|gui)[:/][^\\]\\s]{1,80})\\]");
    private static final Pattern PLAYER_COLON_CHAT = Pattern.compile(
            "^(?:\\[[^\\]]{1,32}\\]\\s*)*[A-Za-z0-9_]{2,16}\\s*:\\s*\\S.*");
    private static final Pattern PLAYER_SEPARATOR_CHAT = Pattern.compile(
            "^(?:\\[[^\\]]{1,32}\\]\\s*)*([A-Za-z0-9_]{2,16})\\s*(?:\u00bb|\u279c|\u2192|>)\\s*.*\\S.*");
    private static final Pattern COMPOUND_NUMBER = Pattern.compile(
            "\\b(twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety)[\\s-]+"
                    + "(one|two|three|four|five|six|seven|eight|nine)\\b");
    private static final Pattern NUMBER_WORD = Pattern.compile(
            "\\b(zero|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|"
                    + "thirteen|fourteen|fifteen|sixteen|seventeen|eighteen|nineteen|"
                    + "twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety|hundred)\\b");

    private static final Map<String, Integer> NUMBER_VALUES = Map.ofEntries(
            Map.entry("zero", 0), Map.entry("one", 1), Map.entry("two", 2),
            Map.entry("three", 3), Map.entry("four", 4), Map.entry("five", 5),
            Map.entry("six", 6), Map.entry("seven", 7), Map.entry("eight", 8),
            Map.entry("nine", 9), Map.entry("ten", 10), Map.entry("eleven", 11),
            Map.entry("twelve", 12), Map.entry("thirteen", 13), Map.entry("fourteen", 14),
            Map.entry("fifteen", 15), Map.entry("sixteen", 16), Map.entry("seventeen", 17),
            Map.entry("eighteen", 18), Map.entry("nineteen", 19), Map.entry("twenty", 20),
            Map.entry("thirty", 30), Map.entry("forty", 40), Map.entry("fifty", 50),
            Map.entry("sixty", 60), Map.entry("seventy", 70), Map.entry("eighty", 80),
            Map.entry("ninety", 90), Map.entry("hundred", 100));
    private static final Map<String, Integer> TENS = Map.of(
            "twenty", 20, "thirty", 30, "forty", 40, "fifty", 50,
            "sixty", 60, "seventy", 70, "eighty", 80, "ninety", 90);
    private static final Map<String, Integer> UNITS = Map.of(
            "one", 1, "two", 2, "three", 3, "four", 4, "five", 5,
            "six", 6, "seven", 7, "eight", 8, "nine", 9);

    private static final Set<String> STOP_WORDS = Set.of(
            "a", "an", "the", "this", "that", "in", "to", "for", "of", "and", "or",
            "is", "are", "be", "word", "words", "type", "retype", "say", "write", "send",
            "fast", "quick", "first", "chat", "game", "below", "now", "here", "it",
            "answer", "correct", "message", "chatgame", "next", "please", "wins", "win",
            "prize", "reward", "any", "anything", "everyone", "everybody", "letter",
            "letters", "question", "questions", "solve", "equation", "math", "maths",
            "unscramble", "unscrambled", "scramble", "scrambled", "reverse", "reversed",
            "backwards", "backward", "unreverse", "decode", "decrypt", "cipher", "trivia",
            "multiple", "choice", "respond", "response", "copy", "repeat", "spell", "echo",
            "enter", "pick", "choose", "select", "guess", "fill", "blank", "missing",
            "complete", "completion", "hangman", "reveal", "sentence", "phrase", "text",
            "code", "value", "target", "following", "correctly", "exactly", "carefully");

    private static final Set<String> TAIL_WORDS = Set.of(
            "wins", "win", "to", "in", "chat", "now", "fast", "quickly", "quick", "please",
            "first", "for", "a", "an", "the", "prize", "reward", "money", "good", "luck",
            "and", "before", "anyone", "else", "get", "it", "your", "answer", "correct",
            "on", "time", "with", "message", "someone", "other");

    private static final Set<String> MATH_PROMPT_WORDS = Set.of(
            "the", "a", "an", "what", "whats", "is", "are", "s", "solve", "equation",
            "math", "maths", "calculate", "evaluate", "compute", "answer", "question",
            "below", "problem", "quick", "fast", "now", "please", "result", "value",
            "find", "how", "much", "equals", "equal", "to", "of", "in", "this", "and",
            "x", "plus", "minus", "times", "divided", "divide", "by", "multiplied",
            "multiply", "over", "square", "root", "squared", "cubed", "percent", "power",
            "raised", "first", "win", "wins", "it", "that", "gives", "give", "do", "you",
            "get", "if", "then", "sum", "product", "add", "subtract", "zero", "one",
            "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten",
            "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen",
            "eighteen", "nineteen", "twenty", "thirty", "forty", "fifty", "sixty",
            "seventy", "eighty", "ninety", "hundred");

    private static final Set<String> FILL_HINTS = Set.of(
            "complete", "completion", "fill", "blank", "missing", "hangman", "reveal",
            "unhide", "hidden", "pattern", "guess");

    /** Colon prefixes that are game labels, not a player name followed by chat. */
    private static final Set<String> GAME_CHAT_LABELS = Set.of(
            "chatgames", "chatgame", "skchatgames", "rexchatgames", "rnchatgames",
            "ultrachatgames", "guess number", "guess the number",
            "type", "retype", "say", "write", "spell", "echo", "copy", "repeat", "answer",
            "reply", "respond", "question", "trivia", "quiz", "riddle", "unscramble",
            "unscrambled", "scramble", "scrambled", "anagram", "jumble", "jumbled",
            "reverse", "reversed", "unreverse", "backwards", "backward", "decode",
            "decoded", "decrypt", "decipher", "cipher", "rot13", "a1z26", "fill", "blank",
            "blanks", "hangman", "complete", "completion", "word", "words", "letters",
            "letter", "pattern", "code", "clue", "hint", "math", "maths", "solve",
            "equation", "problem", "guess", "result", "option", "choose", "pick", "select",
            "first", "fast", "reaction", "game", "chat", "phrase", "message", "text", "target",
            "calculate", "compute", "evaluate", "missing", "reveal", "unhide", "hidden", "puzzle",
            "sum", "value", "number", "expression");

    /** Common unscramble words and completion words. */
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
            "quest", "event", "party", "team", "guild", "clan", "boss", "raid",
            "dungeon", "loot", "drop", "coin", "token", "gem", "ore",
            "bar", "ingot", "nugget", "dust", "scroll", "map",
            "smartphone", "computer", "keyboard", "monitor", "laptop", "internet", "website",
            "program", "coding", "java", "python", "script", "network", "admin", "owner",
            "robot", "pixel", "video", "movie", "camera", "phone", "planet", "jupiter",
            "saturn", "mercury", "neptune", "uranus", "venus", "mars", "earth", "paris",
            "london", "rome", "berlin", "madrid", "tokyo", "moscow", "egypt", "china",
            "japan", "france", "italy", "spain", "germany", "canada", "brazil", "mexico",
            "india", "russia", "australia", "africa", "europe", "asia", "pacific",
            "atlantic", "titanic", "leonardo", "vinci", "shakespeare", "oxygen", "hydrogen",
            "carbon", "bronze", "science", "physics", "chemistry", "biology", "history",
            "geography", "english", "number", "prize", "mystery", "hidden", "missing",
            "blank", "complete", "finish", "speed", "slow", "dark", "bright", "shadow",
            "thunder", "lightning", "storm", "cloud", "wind", "ice", "frost", "flame",
            "ember", "spark", "wizard", "knight", "king", "queen", "prince", "princess",
            "granite", "diorite", "andesite", "deepslate", "tuff", "calcite", "dripstone",
            "quartz", "lapis", "lazuli", "charcoal", "flint", "steel", "leather", "saddle",
            "tomato", "onion", "garlic", "pepper", "salt", "peach", "grape", "berry",
            "mango", "pineapple", "coconut", "piglin", "hoglin", "strider", "phantom",
            "drowned", "husk", "stray", "pillager", "ravager", "vex", "evoker", "vindicator",
            "silverfish", "endermite", "magma", "fishing", "rod", "crossbow", "elytra",
            "rocket", "firework", "sapling", "adventure", "meadow", "village", "cavern",
            "hello", "world", "goodbye", "congrats", "congratulations",
            "villagers", "sofa", "skyblock", "potted", "garden", "froglight",
            "mooshroom", "allay", "ocelot", "armadillo", "breeze", "creaking",
            "azalea", "resin", "bogged"
    };

    /** Multi-word item names used by fill-in-the-blank games. */
    private static final String[] PHRASES = {
            "golden apple", "enchanted golden apple", "diamond sword", "iron sword",
            "golden sword", "netherite sword", "wooden sword", "stone sword",
            "diamond pickaxe", "iron pickaxe", "golden pickaxe", "netherite pickaxe",
            "stone pickaxe", "wooden pickaxe", "diamond axe", "iron axe", "diamond shovel",
            "iron shovel", "diamond helmet", "iron helmet", "diamond chestplate",
            "iron chestplate", "diamond leggings", "iron leggings", "diamond boots",
            "iron boots", "netherite helmet", "netherite chestplate", "netherite leggings",
            "netherite boots", "ender pearl", "blaze rod", "ghast tear", "magma cream",
            "spider eye", "fermented spider eye", "glowstone dust", "redstone dust",
            "lapis lazuli", "rabbit foot", "phantom membrane", "turtle shell",
            "nautilus shell", "heart of the sea", "nether star", "netherite ingot",
            "netherite scrap", "ancient debris", "smithing template", "crafting table",
            "enchanting table", "brewing stand", "respawn anchor", "honey block",
            "slime block", "magma block", "note block", "target block",
            "daylight detector", "tripwire hook", "pressure plate", "redstone torch",
            "redstone repeater", "redstone comparator", "soul torch", "soul lantern",
            "sea lantern", "soul campfire", "oak log", "spruce log", "birch log",
            "jungle log", "acacia log", "dark oak log", "mangrove log", "cherry log",
            "sugar cane", "wheat seeds", "pumpkin seeds", "melon seeds", "beetroot seeds",
            "golden carrot", "baked potato", "cooked beef", "cooked porkchop",
            "cooked chicken", "cooked mutton", "cooked rabbit", "cooked cod",
            "cooked salmon", "dried kelp", "honey bottle", "milk bucket", "water bucket",
            "lava bucket", "powder snow bucket", "tropical fish", "glow berries",
            "sweet berries", "chorus fruit", "sticky piston", "white bed", "red bed",
            "blue bed", "black bed", "iron ingot", "gold ingot", "copper ingot",
            "emerald block", "diamond block", "gold block", "iron block",
            "red mushroom", "brown mushroom", "crimson fungus", "warped fungus",
            "iron golem", "blaze powder", "glow squid", "polar bear", "elder guardian",
            "raw cod", "raw salmon", "potted azalea"
    };

    private static final Set<String> DICTIONARY = buildDictionary();
    private static final List<Trivia> TRIVIA = buildTrivia();

    private static final long CONTEXT_MILLIS = 10_000L;

    private enum Game {
        NONE,
        TYPE,
        UNSCRAMBLE,
        REVERSE,
        MATH,
        FILL,
        DECODE,
        TRIVIA,
        CHOICE
    }

    private record Trivia(List<String> keys, List<String> answers) {
    }

    private record AiReply(long requestId, long epoch, boolean choice, String cacheKey,
            String sourceLine, List<String> options, Map<String, String> choiceOptions,
            String provider, ChatAiClient.Result result) {
    }

    private enum Difficulty {
        EASY,
        MEDIUM,
        HARD
    }

    private record KeyStroke(char ch, boolean backspace, boolean mistake) {
        static KeyStroke type(char ch) {
            return new KeyStroke(ch, false, false);
        }

        static KeyStroke wrong(char ch) {
            return new KeyStroke(ch, false, true);
        }

        static KeyStroke erase() {
            return new KeyStroke('\b', true, false);
        }
    }

    private record TypingPlan(List<KeyStroke> steps, int typos) {
    }

    private static final class TypingSession {
        final String answer;
        final Difficulty difficulty;
        final List<KeyStroke> steps;
        Object screen;
        Object field;
        boolean ownedScreen;
        final int typos;
        final long startedAt;
        int index;
        String typed = "";
        long nextAt;
        boolean playerEditLogged;

        TypingSession(String answer, Difficulty difficulty, List<KeyStroke> steps, int typos,
                Object screen, Object field, boolean ownedScreen, long startedAt) {
            this.answer = answer;
            this.difficulty = difficulty;
            this.steps = steps;
            this.typos = typos;
            this.screen = screen;
            this.field = field;
            this.ownedScreen = ownedScreen;
            this.startedAt = startedAt;
        }
    }

    private static final class AiCacheEntry {
        private final String answer;
        private final long at;

        private AiCacheEntry(String answer, long at) {
            this.answer = answer;
            this.at = at;
        }
    }

    private final Setting solveMath = setting(Setting.bool("Solve maths", true));
    private final Setting typeAnswers = setting(Setting.bool("Type answers", true));
    private final Setting unscramble = setting(Setting.bool("Unscramble", true));
    private final Setting reverse = setting(Setting.bool("Reverse", true));
    private final Setting fillAnswers = setting(Setting.bool("Fill in the blanks", true));
    private final Setting decodeAnswers = setting(Setting.bool("Decode ciphers", true));
    private final Setting answerTrivia = setting(Setting.bool("Answer trivia", true));
    private final Setting multipleChoice = setting(Setting.bool("Multiple choice", true));
    private final Setting minReaction = setting(Setting.integer("Minimum reaction (ms)", 200, 0, 5000));
    private final Setting maxReaction = setting(Setting.integer("Maximum reaction (ms)", 450, 0, 5000));
    private final Setting hardExtra = setting(Setting.integer("Hard question extra (ms)", 350, 0, 5000));
    private final Setting timingVariation = setting(Setting.integer("Timing variation (%)", 20, 0, 60));
    private final Setting typeInChat = setting(Setting.bool("Type in chat", true));
    private final Setting typingSpeed = setting(Setting.integer("Typing speed (ms/char)", 75, 30, 260,
            typeInChat::getBool));
    private final Setting difficultyTyping = setting(Setting.bool("Difficulty typing speed", true,
            typeInChat::getBool));
    private final Setting typoChance = setting(Setting.integer("Typo chance (%)", 15, 0, 50,
            typeInChat::getBool));
    private final Setting maxTypos = setting(Setting.integer("Max typos per answer", 2, 0, 4,
            typeInChat::getBool));
    private final Setting maxAnswerLength = setting(Setting.integer("Maximum answer length", 128, 1, 256));
    private final Setting answerCooldown = setting(Setting.integer("Answer cooldown", 40, 0, 200));
    private final Setting useAi = setting(Setting.bool("Use AI fallback", false));
    private final Setting aiProvider = setting(Setting.enumeration("AI provider",
            ChatAiClient.PROVIDER_KILO, ChatAiClient.PROVIDERS, useAi::getBool));
    private final Setting aiKey = setting(Setting.text("AI API key", "", 256,
            () -> useAi.getBool() && (ChatAiClient.keyRequired(aiProvider.getEnum())
                    || ChatAiClient.PROVIDER_CUSTOM.equals(aiProvider.getEnum()))));
    private final Setting aiModel = setting(Setting.text("AI model override", "", 80, useAi::getBool));
    private final Setting aiUrl = setting(Setting.text("AI API URL", "", 256,
            () -> useAi.getBool() && ChatAiClient.PROVIDER_CUSTOM.equals(aiProvider.getEnum())));

    private final ChatWatcher chat = new ChatWatcher();
    private final Random random = new Random();

    private long enabledAt;
    private long nextAnswerAt;
    private long cooldownUntil;
    private long contextUntil;
    private Game context = Game.NONE;
    private boolean phraseContext;
    private boolean contextRot13;
    private String pendingAnswer;
    private Difficulty pendingDifficulty = Difficulty.EASY;
    private TypingSession typing;
    private String choiceQuestion;
    private String lastPromptLine;
    private long lastPromptAt;
    private String pendingChoiceQuestion;
    private long pendingChoiceAt;
    private String lastOverlayText;
    private long lastOverlayAt;
    private final Map<String, String> pendingChoiceOptions = new LinkedHashMap<>();
    private final Map<String, String> choiceOptions = new LinkedHashMap<>();

    private static final long OPEN_CHAT_DELAY_MS = 190L;
    private static final long SUBMIT_DELAY_MS = 165L;
    private static final long BACKSPACE_DELAY_MS = 80L;
    private static final long MISTAKE_DELAY_MS = 130L;
    private static final int TYPING_PAUSE_CHANCE = 12;
    private static final long AI_TIMEOUT_MILLIS = 20_000L;
    private static final long AI_DEADLINE_MILLIS = 24_000L;
    private static final long AI_CHOICE_SETTLE_MILLIS = 400L;
    private static final long AI_CACHE_TTL_MILLIS = 10 * 60_000L;
    private static final long AI_FAILURE_BACKOFF_MILLIS = 10_000L;
    private static final long AI_KILO_RATE_LIMIT_COOLDOWN_MILLIS = 5 * 60_000L;
    private static final long AI_DEFER_MILLIS = 21_000L;
    private static final int AI_CACHE_LIMIT = 64;
    private static final Set<String> OPTION_FILLER_WORDS = Set.of(
            "a", "an", "and", "of", "the", "with", "plus", "or", "to");

    private final ChatAiClient aiClient = new ChatAiClient();
    private final Map<String, AiCacheEntry> aiCache = new LinkedHashMap<>(16, 0.75f, true);
    private long gameEpoch;
    private long aiRequestSeq;
    private long activeAiRequestId;
    private long aiDeadlineAt;
    private long aiLastRequestAt;
    private long aiCooldownUntil;
    private long choiceAiDueAt;
    private String deferredAiLine;
    private long deferredAiAt;
    private boolean aiInFlight;
    private boolean aiProblemLogged;
    private volatile CompletableFuture<AiReply> aiFuture;

    public AutoChatGame() {
        super("AutoChatGame", Category.MISC);
    }

    @Override
    protected void onEnable() {
        chat.clear();
        enabledAt = System.currentTimeMillis();
        pendingAnswer = null;
        pendingDifficulty = Difficulty.EASY;
        typing = null;
        typingProtected = false;
        typingProtectedUntil = 0L;
        nextAnswerAt = 0L;
        cooldownUntil = 0L;
        resetContext();
        resetAiRequestState();
        clearDeferredAi();
        gameEpoch++;
        aiProblemLogged = false;
    }

    @Override
    protected void onDisable() {
        pendingAnswer = null;
        pendingDifficulty = Difficulty.EASY;
        nextAnswerAt = 0L;
        typingProtected = false;
        typingProtectedUntil = 0L;
        stopTyping(typing, true);
        resetContext();
        invalidatePendingAi();
        resetAiRequestState();
        clearDeferredAi();
    }

    @Override
    protected void onTick() {
        long now = System.currentTimeMillis();
        Object player = Reflect.player();
        if (player == null) {
            if (typing != null) {
                stopTyping(typing, true);
            }
            pendingAnswer = null;
            pendingDifficulty = Difficulty.EASY;
            nextAnswerAt = 0L;
            clearDeferredAi();
            return;
        }
        // The first poll sees the existing history; do not answer an old game.
        if (now - enabledAt < 1200L) {
            chat.drain(now);
            return;
        }
        if (typing != null) {
            tickTyping(now);
            return;
        }
        expireContextIfNeeded(now);
        if (pendingAnswer == null) {
            consumeAiReply(now);
            if (aiInFlight && aiDeadlineAt > 0L && now > aiDeadlineAt) {
                invalidatePendingAi();
            }
        }
        if (pendingAnswer != null) {
            // A trivia answer may already be queued when the next lines turn
            // out to be lettered options. Keep watching so the choice game can
            // replace the text answer before it is sent.
            if (lastPromptLine != null || context == Game.CHOICE) {
                for (String message : chat.drain(now)) {
                    for (String line : logicalLines(message)) {
                        String lower = line.toLowerCase(Locale.ROOT);
                        if (context != Game.CHOICE && choiceOption(line) == null
                                && !isChoiceInstruction(lower)) {
                            continue;
                        }
                        String reply = solve(line, now);
                        if (reply != null) {
                            clearDeferredAi();
                            queueAnswer(reply, line, now);
                        }
                    }
                }
            }
            if (pendingAnswer != null && now >= nextAnswerAt) {
                String answer = pendingAnswer;
                Difficulty difficulty = pendingDifficulty;
                pendingAnswer = null;
                pendingDifficulty = Difficulty.EASY;
                if (typeInChat.getBool() && beginTyping(answer, difficulty, now)) {
                    return;
                }
                sendDirect(answer);
                cooldownUntil = now + varyDelay(answerCooldown.getInt() * 50L);
            }
            return;
        }
        if (now < cooldownUntil) {
            return;
        }
        boolean answered = false;
        for (String message : chat.drain(now)) {
            for (String line : logicalLines(message)) {
                String reply = solve(line, now);
                if (reply != null) {
                    clearDeferredAi();
                    if (queueAnswer(reply, line, now)) {
                        answered = true;
                    }
                    continue;
                }
                if (!answered && considerAi(line, now)) {
                    answered = true;
                }
            }
        }
        if (pendingAnswer == null) {
            maybeRetryDeferredAi(now);
            maybeAskChoiceAi(now);
        }
    }

    private void clearDeferredAi() {
        deferredAiLine = null;
        deferredAiAt = 0L;
    }

    /** Retries an eligible question that arrived during the AI rate-limit wait. */
    private void maybeRetryDeferredAi(long now) {
        if (deferredAiLine == null) {
            return;
        }
        if (now - deferredAiAt > AI_DEFER_MILLIS || !useAi.getBool()) {
            clearDeferredAi();
            return;
        }
        if (pendingAnswer != null || aiInFlight || now < aiCooldownUntil
                || !aiAllowedNow(now)) {
            return;
        }
        String line = deferredAiLine;
        clearDeferredAi();
        considerAi(line, now);
    }

    /** Splits one chat component into the logical lines a plugin printed. */
    private static List<String> logicalLines(String message) {
        if (message == null || message.isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String part : message.split("\\r?\\n|\\\\n", -1)) {
            if (!part.isBlank()) {
                out.add(part);
            }
        }
        return out;
    }

    private boolean queueAnswer(String reply, String line, long now) {
        if (reply == null || reply.isBlank() || reply.length() > maxAnswerLength.getInt()) {
            return false;
        }
        int low = Math.min(minReaction.getInt(), maxReaction.getInt());
        int high = Math.max(minReaction.getInt(), maxReaction.getInt());
        long reaction = high <= low ? low : low + random.nextInt(high - low + 1);
        pendingDifficulty = difficultyFor(line, reply);
        boolean hard = isHard(line) || pendingDifficulty == Difficulty.HARD;
        long delay = varyDelay(reaction);
        if (low < high) {
            // The configured reaction range stays a real lower and upper bound.
            delay = Math.max(low, Math.min(high, delay));
        }
        if (hard) {
            delay += varyDelay(hardExtra.getInt());
        }
        pendingAnswer = reply;
        nextAnswerAt = now + delay;
        return true;
    }

    /** Applies the configured percentage variation around a base delay. */
    private long varyDelay(double baseMs) {
        if (baseMs <= 0.0) {
            return 0L;
        }
        int percent = Math.max(0, Math.min(60, timingVariation.getInt()));
        double factor = 1.0;
        if (percent > 0) {
            factor += (random.nextDouble() * 2.0 - 1.0) * (percent / 100.0);
        }
        return Math.max(1L, Math.round(baseMs * factor));
    }

    /**
     * Turns one chat line into an answer, or updates the short-lived game
     * context when the line is only a header. Package-private for tests.
     */
    String solve(String message, long now) {
        String line = clean(message);
        if (line.isEmpty() || isPlayerChat(line)) {
            return null;
        }
        line = stripBrandPrefix(line);
        if (line.isEmpty()) {
            return null;
        }
        String lower = line.toLowerCase(Locale.ROOT);
        // Command feedback such as "Started minigame: Trivia." can arrive right
        // after the question and must not cancel the pending answer.
        if (isGameStatusLine(lower)) {
            return null;
        }
        expireContextIfNeeded(now);

        if (context == Game.CHOICE) {
            contextUntil = now + CONTEXT_MILLIS;
            Matcher option = choiceOption(line);
            if (option != null) {
                addChoiceOption(option, now);
                if (multipleChoice.getBool()) {
                    String answer = solveChoice();
                    if (answer != null) {
                        endGameAfterAnswer();
                        return answer;
                    }
                }
                return null;
            }
            if (isChoiceInstruction(lower)) {
                return null;
            }
            Game detected = header(lower);
            if (choiceQuestion == null) {
                if (detected != Game.NONE && detected != Game.CHOICE) {
                    resetContext();
                } else {
                    choiceQuestion = line;
                    choiceOptions.clear();
                    choiceAiDueAt = now + AI_CHOICE_SETTLE_MILLIS;
                    rememberPrompt(line, now);
                    return null;
                }
            } else if (detected != Game.NONE && detected != Game.CHOICE) {
                resetContext();
            } else if (choiceOptions.isEmpty()) {
                choiceQuestion = choiceQuestion + " " + line;
                choiceAiDueAt = now + AI_CHOICE_SETTLE_MILLIS;
                return null;
            } else {
                return null;
            }
        }

        // Some plugins print a question and then lettered options without a
        // "multiple choice" header. Treat that as a choice game too.
        if ((context == Game.NONE || context == Game.TRIVIA)
                && lastPromptLine != null && now - lastPromptAt <= CONTEXT_MILLIS) {
            Matcher option = choiceOption(line);
            if (option != null && !looksLikeQuestion(line)) {
                if (pendingChoiceQuestion == null
                        || !pendingChoiceQuestion.equals(lastPromptLine)
                        || now - pendingChoiceAt > 3_000L) {
                    pendingChoiceQuestion = lastPromptLine;
                    pendingChoiceOptions.clear();
                }
                pendingChoiceAt = now;
                pendingChoiceOptions.put(option.group(1).toUpperCase(Locale.ROOT),
                        option.group(2).trim());
                // One line that starts with a letter is not proof of a choice
                // game; wait for a second option before replacing a text answer.
                if (pendingChoiceOptions.size() < 2) {
                    return null;
                }
                pendingAnswer = null;
                nextAnswerAt = 0L;
                invalidatePendingAi();
                // The cancelled question request must not rate-limit the
                // choice request that replaces it.
                aiLastRequestAt = 0L;
                context = Game.CHOICE;
                choiceQuestion = pendingChoiceQuestion;
                choiceOptions.clear();
                choiceOptions.putAll(pendingChoiceOptions);
                pendingChoiceQuestion = null;
                pendingChoiceOptions.clear();
                choiceAiDueAt = now + AI_CHOICE_SETTLE_MILLIS;
                contextUntil = now + CONTEXT_MILLIS;
                if (multipleChoice.getBool()) {
                    String answer = solveChoice();
                    if (answer != null) {
                        endGameAfterAnswer();
                        return answer;
                    }
                }
                return null;
            }
            if (pendingChoiceQuestion != null && !isChoiceInstruction(lower)) {
                pendingChoiceQuestion = null;
                pendingChoiceOptions.clear();
            }
        }

        Game detected = header(lower);
        if (detected != Game.NONE) {
            if (detected == Game.CHOICE) {
                choiceQuestion = null;
                choiceOptions.clear();
                choiceAiDueAt = 0L;
                String question = line.replaceFirst(
                        "(?i)^\\s*multiple[- ]choice\\s*[:\\-]?\\s*", "").trim();
                if (!question.equalsIgnoreCase(line.trim()) && question.length() >= 8
                        && (looksLikeQuestion(question) || question.contains("?"))) {
                    choiceQuestion = question;
                    context = Game.CHOICE;
                    contextUntil = now + CONTEXT_MILLIS;
                    rememberPrompt(question, now);
                    invalidatePendingAi();
                    clearDeferredAi();
                    return null;
                }
            }
            context = detected;
            contextUntil = now + CONTEXT_MILLIS;
            phraseContext = detected == Game.TYPE && wantsPhraseContext(lower);
            contextRot13 = detected == Game.DECODE && lower.contains("rot13");
            invalidatePendingAi();
            clearDeferredAi();
        }
        if (context != Game.NONE && detected == Game.NONE) {
            // A continuation line belongs to the game that opened it, so do not
            // let another parser (for example arithmetic on an A1Z26 code) steal it.
            String contextual = contextual(line, lower);
            if (contextual != null) {
                endGameAfterAnswer();
                return contextual;
            }
        }
        String direct = direct(line, lower);
        if (direct != null) {
            endGameAfterAnswer();
            rememberPrompt(line, now);
            return direct;
        }
        if (detected != Game.NONE) {
            // A header can also carry the answer on the same line, but it must
            // not be mistaken for a bare target when it only introduces a game.
            rememberPrompt(line, now);
            return null;
        }
        String contextual = contextual(line, lower);
        if (contextual != null) {
            endGameAfterAnswer();
            return contextual;
        }
        rememberPrompt(line, now);
        return null;
    }

    private Matcher choiceOption(String line) {
        Matcher option = CHOICE_OPTION.matcher(line);
        if (option.matches()) {
            return option;
        }
        if (choiceQuestion != null || lastPromptLine != null) {
            Matcher spaced = CHOICE_LETTER_SPACE.matcher(line);
            if (spaced.matches() && !looksLikeQuestion(line)) {
                return spaced;
            }
        }
        return null;
    }

    private void addChoiceOption(Matcher option, long now) {
        String letter = option.group(1).toUpperCase(Locale.ROOT);
        choiceOptions.put(letter, option.group(2).trim());
        choiceAiDueAt = now + AI_CHOICE_SETTLE_MILLIS;
    }

    /** Entry point for action-bar prompts; chat is still the main source. */
    public static void observeOverlay(String text) {
        if (text == null || text.isBlank()) {
            return;
        }
        for (Module module : bl.Bl.modules()) {
            if (module instanceof AutoChatGame game && game.enabled) {
                game.handleOverlay(text);
                return;
            }
        }
    }

    private void handleOverlay(String text) {
        long now = System.currentTimeMillis();
        if (text.equals(lastOverlayText) && now - lastOverlayAt < 5_000L) {
            return;
        }
        lastOverlayText = text;
        lastOverlayAt = now;
        if (typing != null || pendingAnswer != null || now < cooldownUntil) {
            return;
        }
        String reply = solve(text, now);
        if (reply != null) {
            clearDeferredAi();
            queueAnswer(reply, text, now);
            return;
        }
        considerAi(text, now);
    }

    private void rememberPrompt(String line, long now) {
        if (line == null || line.isEmpty()) {
            return;
        }
        String lower = line.toLowerCase(Locale.ROOT);
        if (isGameStatusLine(lower) || isChoiceInstruction(lower)
                || choiceOption(line) != null || isHintOrResultLine(lower)
                || looksLikeInstruction(lower)) {
            return;
        }
        if (looksLikeQuestion(line) || (context == Game.TRIVIA && line.length() >= 8)) {
            lastPromptLine = line;
            lastPromptAt = now;
            // Keep the prompt alive for the option lines that may follow it.
            contextUntil = now + CONTEXT_MILLIS;
        }
    }

    /**
     * Drops stale game context, but keeps it alive while an AI answer is still
     * allowed to arrive. The AI deadline is longer than the normal context.
     */
    private void expireContextIfNeeded(long now) {
        if (now <= contextUntil) {
            return;
        }
        if (activeAiRequestId != 0L && now <= aiDeadlineAt) {
            contextUntil = aiDeadlineAt;
            return;
        }
        if (context != Game.NONE) {
            resetContext();
            invalidatePendingAi();
        } else {
            resetContext();
        }
    }

    private void resetContext() {
        context = Game.NONE;
        contextUntil = 0L;
        phraseContext = false;
        contextRot13 = false;
        choiceQuestion = null;
        lastPromptLine = null;
        lastPromptAt = 0L;
        pendingChoiceQuestion = null;
        pendingChoiceAt = 0L;
        pendingChoiceOptions.clear();
        choiceOptions.clear();
        choiceAiDueAt = 0L;
    }

    // ------------------------------------------------------------------
    // AI fallback (opt-in, gated to server chat-game prompts)
    // ------------------------------------------------------------------

    private void resetAiRequestState() {
        activeAiRequestId = 0L;
        aiDeadlineAt = 0L;
        aiFuture = null;
        aiInFlight = false;
    }

    /** Drops any queued or in-flight AI answer because the game state moved on. */
    private void invalidatePendingAi() {
        gameEpoch++;
        activeAiRequestId = 0L;
        aiDeadlineAt = 0L;
        aiFuture = null;
        aiInFlight = false;
    }

    private void endGameAfterAnswer() {
        invalidatePendingAi();
        resetContext();
    }

    private ChatAiClient.Config aiConfig() {
        return new ChatAiClient.Config(aiProvider.getEnum(), aiKey.getText(),
                aiModel.getText(), aiUrl.getText(), (int) AI_TIMEOUT_MILLIS);
    }

    private boolean aiAllowedNow(long now) {
        if (!useAi.getBool() || aiInFlight || now < aiCooldownUntil) {
            return false;
        }
        ChatAiClient.Config config = aiConfig();
        String problem = ChatAiClient.problem(config);
        if (problem != null) {
            if (!aiProblemLogged) {
                aiProblemLogged = true;
                AgentLog.warn("[Bald AutoChat] AI fallback not ready: " + problem);
            }
            return false;
        }
        long interval = ChatAiClient.minIntervalMillis(config.provider());
        return aiLastRequestAt <= 0L || now - aiLastRequestAt >= interval;
    }

    private boolean considerAi(String message, long now) {
        if (!useAi.getBool() || pendingAnswer != null) {
            return false;
        }
        String cleaned = clean(message);
        if (cleaned.isEmpty() || isPlayerChat(cleaned)) {
            return false;
        }
        String line = stripBrandPrefix(cleaned);
        if (line.isEmpty()) {
            return false;
        }
        String lower = line.toLowerCase(Locale.ROOT);
        if (isServerAnnouncement(lower)) {
            return false;
        }
        Game detected = header(lower);
        if (!aiEligible(line, lower, detected)) {
            return false;
        }
        if (aiInFlight) {
            // Hold a new question that arrives while the previous AI request is
            // still running so it can be asked when that request finishes.
            deferredAiLine = line;
            deferredAiAt = now;
            return false;
        }
        String cacheKey = aiCacheKey("answer", line, List.of());
        String cached = cachedAiAnswer(cacheKey, now);
        if (cached != null) {
            String source = line;
            clearDeferredAi();
            endGameAfterAnswer();
            return queueAnswer(cached, source, now);
        }
        if (!aiAllowedNow(now)) {
            // The provider allows one request per interval. Hold the question
            // briefly so a second prompt is not silently dropped.
            if (now >= aiCooldownUntil) {
                deferredAiLine = line;
                deferredAiAt = now;
            }
            return false;
        }
        startAi(now, false, cacheKey, line, line, List.of(), null,
                aiGameHint(detected, context));
        return false;
    }

    private void maybeAskChoiceAi(long now) {
        if (!multipleChoice.getBool() || !useAi.getBool() || aiInFlight
                || pendingAnswer != null
                || context != Game.CHOICE || choiceQuestion == null
                || choiceOptions.size() < 2 || now < choiceAiDueAt || now > contextUntil) {
            return;
        }
        List<String> options = new ArrayList<>();
        for (Map.Entry<String, String> entry : choiceOptions.entrySet()) {
            options.add(entry.getKey() + ". " + entry.getValue());
        }
        String cacheKey = aiCacheKey("choice", choiceQuestion, options);
        String cached = cachedAiAnswer(cacheKey, now);
        if (cached != null && choiceOptions.containsKey(cached)) {
            String source = choiceQuestion;
            clearDeferredAi();
            endGameAfterAnswer();
            queueAnswer(cached, source, now);
            return;
        }
        if (!aiAllowedNow(now)) {
            return;
        }
        startAi(now, true, cacheKey, choiceQuestion, choiceQuestion, options,
                new LinkedHashMap<>(choiceOptions), "multiple choice");
    }

    private void startAi(long now, boolean choice, String cacheKey, String sourceLine,
            String serverLine, List<String> options, Map<String, String> choiceSnapshot,
            String gameHint) {
        ChatAiClient.Config config = aiConfig();
        String prompt = ChatAiClient.buildPrompt(gameHint, serverLine, options);
        deferredAiLine = null;
        deferredAiAt = 0L;
        long id = ++aiRequestSeq;
        long epoch = gameEpoch;
        activeAiRequestId = id;
        aiDeadlineAt = now + AI_DEADLINE_MILLIS;
        if (contextUntil < aiDeadlineAt) {
            contextUntil = aiDeadlineAt;
        }
        aiLastRequestAt = now;
        aiInFlight = true;
        CompletableFuture<AiReply> future = new CompletableFuture<>();
        aiFuture = future;
        List<String> optionCopy = List.copyOf(options);
        Map<String, String> choiceCopy = choiceSnapshot == null
                ? Map.of() : Map.copyOf(choiceSnapshot);
        AgentLog.info("[Bald AutoChat] asking AI (" + config.provider() + ") for "
                + (choice ? "a multiple-choice answer" : "\"" + shorten(serverLine, 70) + "\""));
        Thread worker = new Thread(() -> {
            ChatAiClient.Result result = aiClient.complete(config, ChatAiClient.SYSTEM_PROMPT, prompt);
            future.complete(new AiReply(id, epoch, choice, cacheKey, sourceLine,
                    optionCopy, choiceCopy, config.provider(), result));
        }, "Bald-AutoChat-AI");
        worker.setDaemon(true);
        worker.start();
    }

    private void consumeAiReply(long now) {
        CompletableFuture<AiReply> future = aiFuture;
        if (future == null || !future.isDone()) {
            return;
        }
        aiFuture = null;
        AiReply reply = future.join();
        aiInFlight = false;
        long deadline = aiDeadlineAt;
        aiDeadlineAt = 0L;
        if (reply.requestId() != activeAiRequestId || reply.epoch() != gameEpoch
                || now > deadline) {
            return;
        }
        activeAiRequestId = 0L;
        if (context != Game.NONE && now > contextUntil) {
            resetContext();
            gameEpoch++;
            return;
        }
        ChatAiClient.Result result = reply.result();
        if (result == null || !result.ok()) {
            int status = result == null ? 0 : result.status();
            // Kilo's free limit is hourly and its 429 has no reset header, so do
            // not retry it every minute. Other providers can recover faster.
            boolean kiloRateLimit = status == 429
                    && ChatAiClient.PROVIDER_KILO.equals(reply.provider());
            long backoff = status == 401 || status == 403 || status == 402
                    ? 60_000L
                    : kiloRateLimit ? AI_KILO_RATE_LIMIT_COOLDOWN_MILLIS
                    : status == 429 ? 60_000L : AI_FAILURE_BACKOFF_MILLIS;
            aiCooldownUntil = now + backoff;
            String error = result == null ? "empty result" : result.error();
            AgentLog.warn("[Bald AutoChat] AI request failed"
                    + (status > 0 ? " (" + status + ")" : "") + ": " + shorten(error, 140));
            return;
        }
        String raw = result.content();
        if (reply.choice()) {
            if (!multipleChoice.getBool() || context != Game.CHOICE || choiceQuestion == null) {
                return;
            }
            String answer = ChatAiClient.sanitizeChoice(raw, reply.choiceOptions());
            if (answer == null || !choiceOptions.containsKey(answer)) {
                AgentLog.info("[Bald AutoChat] AI reply ignored: no usable option letter");
                return;
            }
            rememberAiAnswer(reply.cacheKey(), answer, now);
            String source = choiceQuestion;
            endGameAfterAnswer();
            queueAnswer(answer, source, now);
            return;
        }
        String answer = ChatAiClient.sanitizeAnswer(raw, Math.min(maxAnswerLength.getInt(), 64));
        if (answer == null || answer.length() > maxAnswerLength.getInt()) {
            AgentLog.info("[Bald AutoChat] AI reply ignored: not a usable short answer");
            return;
        }
        rememberAiAnswer(reply.cacheKey(), answer, now);
        endGameAfterAnswer();
        queueAnswer(answer, reply.sourceLine(), now);
    }

    private boolean aiEligible(String line, String lower, Game detected) {
        if (isGameStatusLine(lower) || isUnsafePrompt(lower) || isPersonalChat(lower)) {
            return false;
        }
        if (detected == Game.CHOICE) {
            return false;
        }
        if (line.indexOf('_') >= 0 && fillAnswers.getBool()
                && (hasFillHint(lower) || isPurePatternLine(line))) {
            return true;
        }
        if (detected == Game.TYPE || detected == Game.REVERSE) {
            return false;
        }
        if (detected != Game.NONE) {
            if (!aiFeatureEnabled(detected, line, lower)) {
                return false;
            }
        } else if (context != Game.NONE) {
            if (context == Game.CHOICE || context == Game.TYPE || context == Game.REVERSE
                    || !aiFeatureEnabled(context, line, lower)) {
                return false;
            }
            if (looksLikeInstruction(lower)) {
                return false;
            }
        }
        boolean question = looksLikeQuestion(line);
        Game game = detected != Game.NONE ? detected : context;
        return switch (game) {
            case TRIVIA -> question;
            case FILL -> question || line.indexOf('_') >= 0;
            case UNSCRAMBLE -> question || aiUnscrambleTarget(line) != null;
            case DECODE -> question || aiDecodePayload(line) != null;
            case MATH -> question || hasMathSymbols(line);
            case NONE -> question
                    ? answerTrivia.getBool()
                    : looksLikeExplicitAnswerPrompt(lower) && answerTrivia.getBool();
            default -> false;
        };
    }

    private boolean aiFeatureEnabled(Game game, String line, String lower) {
        return switch (game) {
            case TRIVIA -> answerTrivia.getBool();
            case FILL -> fillAnswers.getBool();
            case UNSCRAMBLE -> unscramble.getBool();
            case DECODE -> decodeAnswers.getBool();
            case MATH -> solveMath.getBool()
                    || (answerTrivia.getBool() && looksLikeQuestion(line)
                            && line.matches(".*[A-Za-z]{3,}.*"));
            case CHOICE -> multipleChoice.getBool();
            case REVERSE -> reverse.getBool();
            case TYPE -> typeAnswers.getBool();
            case NONE -> answerTrivia.getBool();
        };
    }

    private static String aiGameHint(Game detected, Game ctx) {
        Game game = detected != Game.NONE ? detected : ctx;
        return switch (game) {
            case TRIVIA -> "trivia question";
            case FILL -> "fill in the blanks or hangman";
            case UNSCRAMBLE -> "unscramble the letters";
            case REVERSE -> "reverse the text";
            case DECODE -> "decode the cipher";
            case MATH -> "chat-game question (trivia, riddle, or math)";
            case CHOICE -> "multiple choice";
            case TYPE -> "typing game";
            case NONE -> "chat-game question or riddle";
        };
    }

    private static String aiCacheKey(String kind, String line, List<String> options) {
        StringBuilder key = new StringBuilder();
        key.append(kind).append('|').append(normalize(line));
        if (options != null) {
            for (String option : options) {
                key.append('|').append(normalize(option));
            }
        }
        return key.toString();
    }

    private String cachedAiAnswer(String key, long now) {
        AiCacheEntry entry = aiCache.get(key);
        if (entry == null) {
            return null;
        }
        if (now - entry.at > AI_CACHE_TTL_MILLIS) {
            aiCache.remove(key);
            return null;
        }
        return entry.answer;
    }

    private void rememberAiAnswer(String key, String answer, long now) {
        aiCache.put(key, new AiCacheEntry(answer, now));
        while (aiCache.size() > AI_CACHE_LIMIT) {
            var iterator = aiCache.entrySet().iterator();
            if (!iterator.hasNext()) {
                break;
            }
            iterator.next();
            iterator.remove();
        }
    }

    private static boolean looksLikeQuestion(String line) {
        if (line == null) {
            return false;
        }
        String lower = line.toLowerCase(Locale.ROOT);
        if (isServerAnnouncement(lower) || isUnsafePrompt(lower) || isPersonalChat(lower)) {
            return false;
        }
        String stripped = stripPrefix(line).trim();
        if (stripped.length() < 6) {
            return false;
        }
        String compact = stripped.replaceAll("[^A-Za-z0-9]", "");
        if (compact.length() < 5) {
            return false;
        }
        if (stripped.indexOf('?') >= 0) {
            return !isQuestionNoise(lower);
        }
        if (looksLikeInstruction(lower)) {
            return false;
        }
        String core = lower.replaceAll("^[^a-z0-9]+", "");
        if (core.matches("^(?:please\\s+)?(?:what|who|where|when|which|why)\\b.{6,}")) {
            return !isQuestionNoise(core);
        }
        if (core.matches("^(?:please\\s+)?(?:is|are|do|does|did|can|could|should|would|will|has|have)\\b.{8,}")) {
            return !isQuestionNoise(core);
        }
        if (core.matches("^(?:please\\s+)?(?:crafting\\s+)?recipe\\s+for\\b.{4,}")
                || core.matches(".+\\b(?:crafting\\s+)?recipe\\s*$")) {
            return true;
        }
        if (core.matches("^(?:please\\s+)?how\\s+(?:many|much|old|long|far|tall|high|hot|cold|fast|big|deep|wide)\\b.{4,}")) {
            return true;
        }
        if (core.matches("^(?:please\\s+)?how\\s+(?!do\\s+i\\b|can\\s+i\\b|do\\s+you\\s+join\\b|to\\s+(?:join|apply|vote|buy|donate|register|report|connect)\\b).{6,}")) {
            return !isQuestionNoise(core);
        }
        if (core.matches("^.*[,;:]\\s*(?:how|what|who|where|when|which|why)\\s+(?:does|do|is|are|did|was|were|can|could|would|should|has|have|will)\\b.{4,}")) {
            return !isQuestionNoise(core);
        }
        if (core.matches("^(?:please\\s+)?(?:name\\s+(?:the|a|an|one)|true\\s+or\\s+false)\\b.{4,}")) {
            return true;
        }
        return core.matches("^(?:please\\s+)?(?:riddle|trivia|quiz|question)\\s*[:\\-].+");
    }

    /** Obvious non-game requests the bot must not send to the AI. */
    private static boolean isUnsafePrompt(String lower) {
        return lower.matches(".*\\bhow\\s+(?:to|do\\s+(?:i|you)|can\\s+(?:i|you)|could\\s+(?:i|you))\\s+"
                + "(?:make|cook|synthesize|produce|build|create|craft|manufacture|prepare)\\s+"
                + "(?:(?:a|an|some|the|crystal|illegal)\\s+){0,2}"
                + "(?:meth|methamphetamine|cocaine|heroin|fentanyl|crack|drugs?|bombs?|explosives?|firearms?|guns?)\\b.*");
    }

    /** Obvious personal, opinion or meta chat that is not a chat-game question. */
    private static boolean isPersonalChat(String lower) {
        if (lower == null) {
            return false;
        }
        String core = lower.replace('\u2019', '\'')
                .replaceAll("\\bwho'?s\\b", "who is")
                .replaceAll("\\bwhat'?s\\b", "what is")
                .replaceAll("\\bhow'?s\\b", "how is")
                .replaceAll("\\byou'?re\\b", "you are")
                .replaceAll("\\bi'?m\\b", "i am")
                .replaceAll("^[^a-z0-9]+", "")
                .replaceAll("\\s+", " ").trim();
        if (core.matches("^(?:who|what)\\s+(?:is|are)\\s+(?:you|u|your)\\b.*")
                || core.matches("^(?:what|which)\\s+(?:ai|model|bot|llm|program|language\\s+model)\\b.*")
                || core.matches("^(?:who|what)\\s+(?:ai|model|bot|llm)\\b.*")
                || core.matches("^(?:are|r)\\s+(?:you|u)\\s+(?:an?\\s+)?(?:ai|bot|robot|human|real|person|chatgpt|gpt|openai|claude|gemini|llm)\\b.*")
                || core.matches("^(?:who|what)\\s+(?:made|created|built|programmed|developed|designed)\\s+(?:you|u)\\b.*")
                || core.matches("^how\\s+(?:old|tall|big|smart|dumb|rich|fast|strong)\\s+(?:are|r)\\s+(?:you|u)\\b.*")
                || core.matches("^(?:who|which)\\s+(?:is|are)\\s+(?:the\\s+)?(?:cooler|better|stronger|smarter|funnier|coolest|best|strongest|smartest|funniest)\\b.*\\b(?:me|you|u)\\b.*\\b(?:or|vs\\.?|versus)\\b.*\\b(?:me|you|u)\\b.*")
                || core.matches("^(?:are|am)\\s+(?:you|u|i)\\s+(?:cooler|better|stronger|smarter|funnier|older|younger|taller|shorter|nicer|worse)\\s+than\\s+(?:me|you|u)\\b.*")) {
            return true;
        }
        return core.matches("^how\\s+(?:are|r)\\s+(?:you|u)(?:\\s+(?:doing|today|now|feeling))?\\s*[?!. ]*$")
                || core.matches("^(?:how'?s|how\\s+is)\\s+it\\s+going\\s*[?!. ]*$")
                || core.matches("^(?:what'?s|what\\s+is)\\s+up\\s*[?!. ]*$")
                || core.matches("^do\\s+(?:you|u)\\s+(?:love|like)\\s+me\\b.*")
                || core.matches("^will\\s+(?:you|u)\\s+(?:marry|date)\\s+me\\b.*");
    }

    private static boolean isQuestionNoise(String lower) {
        if (isServerAnnouncement(lower)) {
            return true;
        }
        if (lower.matches("^(?:please\\s+)?(?:want|need|looking|interested|ready|have\\s+you|"
                + "do\\s+you\\s+want|would\\s+you\\s+like|did\\s+you\\s+know)\\b.*")) {
            return true;
        }
        return lower.matches(".*\\b(?:click|visit|join|apply|buy|purchase|vote|donate|follow"
                + "|subscribe|check\\s+out)\\b.*\\?.*");
    }

    private static boolean isServerAnnouncement(String lower) {
        if (lower == null) {
            return false;
        }
        if (lower.contains("http://") || lower.contains("https://") || lower.contains("www.")) {
            return true;
        }
        if (lower.contains("joined the game") || lower.contains("left the game")
                || lower.contains("disconnected") || lower.contains("reconnected")) {
            return true;
        }
        if (lower.matches(".*\\b(?:was|were)\\s+(?:slain|killed|shot|burned|drowned|kicked)\\b.*")
                || lower.contains("fell from a high place") || lower.contains("tried to swim in lava")
                || lower.contains("hit the ground too hard") || lower.contains("blew up")) {
            return true;
        }
        if (hasAnyWord(lower, "vote", "store", "shop", "discord", "website", "rules", "apply",
                "application", "report", "sale", "discount", "coupon", "purchase", "buy",
                "donate", "rankup", "balance", "ping", "maintenance", "restarting", "kicked",
                "muted", "banned", "subscribe", "youtube", "twitter", "instagram", "tiktok")
                && !hasQuestionShape(lower)) {
            return true;
        }
        return lower.matches(".*\\b(?:need help|need staff|looking for staff|looking for players"
                + "|want (?:a |some |free )?(?:rank|reward|money|free)|interested in (?:joining|applying)"
                + "|how to (?:join|apply|vote)|join our|click here|check out|follow us"
                + "|thanks for (?:playing|voting)|welcome to)\\b.*");
    }

    /** Question syntax without the announcement filter, to avoid word false positives. */
    private static boolean hasQuestionShape(String lower) {
        if (lower == null) {
            return false;
        }
        String core = lower.replaceAll("^[^a-z0-9]+", "");
        if (core.indexOf('?') >= 0) {
            return true;
        }
        if (core.matches("^(?:please\\s+)?(?:what|who|where|when|which|why|how)\\b.{4,}")) {
            return true;
        }
        if (core.matches("^(?:please\\s+)?(?:crafting\\s+)?recipe\\s+for\\b.{4,}")
                || core.matches(".+\\b(?:crafting\\s+)?recipe\\s*$")) {
            return true;
        }
        if (core.matches("^(?:please\\s+)?(?:name\\s+(?:the|a|an|one)|true\\s+or\\s+false)\\b.{4,}")) {
            return true;
        }
        if (core.matches("^(?:please\\s+)?(?:riddle|trivia|quiz|question)\\s*[:\\-].+")) {
            return true;
        }
        return core.matches("^.*[,;:]\\s*(?:how|what|who|where|when|which|why)\\s+"
                + "(?:does|do|is|are|did|was|were|can|could|would|should|has|have|will)\\b.{4,}");
    }

    private static String aiUnscrambleTarget(String line) {
        if (line == null) {
            return null;
        }
        String lower = line.toLowerCase(Locale.ROOT);
        if (isUnscrambleTitle(lower)) {
            return null;
        }
        Matcher label = UNSCRAMBLE_LABEL.matcher(line);
        if (label.find()) {
            String target = trimTarget(label.group(1));
            if (target != null && target.matches("[A-Za-z]+(?:\\s+[A-Za-z]+){0,2}")) {
                return target;
            }
        }
        if (looksLikeInstruction(lower)) {
            return null;
        }
        Matcher end = UNSCRAMBLE_END.matcher(line);
        if (end.find()) {
            String target = trimTarget(end.group(1));
            if (target != null && target.matches("[A-Za-z]+(?:\\s+[A-Za-z]+){0,2}")
                    && !STOP_WORDS.contains(target.toLowerCase(Locale.ROOT))) {
                return target;
            }
        }
        String candidate = stripPrefix(line).trim();
        int paren = candidate.indexOf('(');
        if (paren > 0) {
            candidate = candidate.substring(0, paren).trim();
        }
        String target = candidate.replaceAll("[.!?,;:]+$", "").trim();
        if (target.matches("[A-Za-z]{3,24}(?:\\s+[A-Za-z]{2,24}){0,2}")
                && !STOP_WORDS.contains(target.toLowerCase(Locale.ROOT))) {
            return target;
        }
        return null;
    }

    private static String aiDecodePayload(String line) {
        if (line == null) {
            return null;
        }
        String payload = decodePayload(line);
        if (payload != null && !payload.isBlank()) {
            return payload;
        }
        String lower = line.toLowerCase(Locale.ROOT);
        if (looksLikeInstruction(lower)) {
            return null;
        }
        String target = stripPrefix(line).replaceAll("[.!?,;:]+$", "").trim();
        if (target.length() >= 3 && target.length() <= 80
                && target.matches("[A-Za-z0-9\\s,.\\-]+")) {
            return target;
        }
        return null;
    }

    private static boolean hasMathSymbols(String line) {
        return line.matches(".*\\d.*[+\\-*/^=\u00d7\u00f7].*")
                || line.matches(".*[+\\-*/^=\u00d7\u00f7].*\\d.*");
    }

    private static boolean looksLikeExplicitAnswerPrompt(String lower) {
        return lower.matches("^(?:trivia|quiz|riddle|question)\\s*[:\\-]\\s*\\S.+");
    }

    private static String shorten(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        String line = clean(value);
        if (line.length() <= maxLength) {
            return line;
        }
        return line.substring(0, maxLength) + "...";
    }

    /** Package-private test hook: the AI prompt that would be used for one line, or null. */
    String aiPromptForTest(String message, long now) {
        String reply = solve(message, now);
        if (reply != null) {
            return null;
        }
        String cleaned = clean(message);
        if (cleaned.isEmpty() || isPlayerChat(cleaned)) {
            return null;
        }
        String line = stripBrandPrefix(cleaned);
        if (line.isEmpty()) {
            return null;
        }
        String lower = line.toLowerCase(Locale.ROOT);
        if (isServerAnnouncement(lower)) {
            return null;
        }
        Game detected = header(lower);
        if (!aiEligible(line, lower, detected)) {
            return null;
        }
        return ChatAiClient.buildPrompt(aiGameHint(detected, context), line, List.of());
    }

    /** Package-private test hook for the debounced multiple-choice AI prompt. */
    String aiChoicePromptForTest(long now) {
        if (context != Game.CHOICE || choiceQuestion == null || choiceOptions.size() < 2
                || now < choiceAiDueAt || !multipleChoice.getBool()) {
            return null;
        }
        List<String> options = new ArrayList<>();
        for (Map.Entry<String, String> entry : choiceOptions.entrySet()) {
            options.add(entry.getKey() + ". " + entry.getValue());
        }
        return ChatAiClient.buildPrompt("multiple choice", choiceQuestion, options);
    }

    private static boolean isHintOrResultLine(String lower) {
        if (lower.startsWith("hint:") || lower.startsWith("hint -") || lower.startsWith("hint \u2014")) {
            return true;
        }
        return lower.contains("got it right") || lower.contains("answered correctly")
                || lower.contains("nobody knew") || lower.contains("answer was")
                || lower.contains("the correct answer was") || lower.contains("nobody solved")
                || lower.contains("nobody answered") || lower.contains("nobody found")
                || lower.contains("too slow") || lower.contains("time is up");
    }

    private static boolean isGameStatusLine(String lower) {
        if (lower == null) {
            return false;
        }
        String line = lower.trim();
        if (line.matches("^(?:started|start(?:ing)?)\\s+(?:a\\s+|the\\s+)?(?:mini\\s*game|game|round)\\b.*")
                || line.matches("^(?:mini\\s*game|game|round)\\s+(?:has\\s+)?(?:started|stopped|cancelled|canceled|ended)\\b.*")
                || line.matches("^the\\s+.*\\b(?:mini\\s*game|game|round)\\s+was\\s+(?:started|stopped|cancelled|canceled|ended)\\b.*")
                || line.matches("^running\\s*[:\\-]\\s*(?:mini\\s*game|game|round|trivia|quiz|math|maths|unscramble|reverse|reaction|fast\\s*type)\\b.*")) {
            return true;
        }
        if (line.matches("^(?:there\\s+is\\s+)?no\\s+(?:mini\\s*game|game|round)\\b.*")
                || line.matches("^next\\s+(?:mini\\s*game|game|round)\\b.*")
                || line.matches("^could\\s+not\\s+start\\s+(?:a\\s+)?(?:mini\\s*game|game)\\b.*")
                || line.matches("^unknown\\s+(?:mini\\s*game|game)\\b.*")) {
            return true;
        }
        return line.matches("^(?:a\\s+|the\\s+)?(?:mini\\s*game|game|round)\\s+(?:is\\s+)?(?:already\\s+)?running\\b.*")
                || line.matches("^(?:a\\s+|the\\s+)?(?:mini\\s*game|game)\\s+cancelled\\b.*");
    }

    private Game header(String lower) {
        if (isGameStatusLine(lower)) {
            return Game.NONE;
        }
        if (lower.contains("multiple choice") || lower.contains("multiple-choice")) {
            return Game.CHOICE;
        }
        if (hasAnyWord(lower, "trivia", "quiz") || lower.contains("answer the question")
                || lower.contains("answer this question") || lower.contains("answer the following")) {
            return Game.TRIVIA;
        }
        if (lower.contains("fill in") || lower.contains("fill out")
                || lower.contains("fill the gap") || lower.contains("fill the blank")
                || lower.contains("complete the word") || lower.contains("missing letter")
                || lower.contains("missing letters") || lower.contains("letters are missing")
                || lower.contains("reveal the word") || lower.contains("reveal this word")
                || lower.contains("hidden word") || hasAnyWord(lower, "completion", "hangman", "unhide")) {
            return Game.FILL;
        }
        if (isUnscrambleLine(lower) || isUnscrambleTitle(lower)) {
            return Game.UNSCRAMBLE;
        }
        if (isReverseGameText(lower) || isReverseTitle(lower)) {
            return Game.REVERSE;
        }
        if (isDecodeHeader(lower)) {
            return Game.DECODE;
        }
        if (hasAnyWord(lower, "solve", "equation", "math", "maths")
                || lower.contains("math wizard")) {
            return Game.MATH;
        }
        if (lower.contains("correct letter")) {
            return Game.NONE;
        }
        if (isTypeTitle(lower) || lower.contains("first to type")
                || lower.contains("first one to type") || lower.contains("first person to type")
                || lower.contains("first to say") || lower.contains("first one to say")
                || lower.contains("first person to say") || lower.contains("first to write")
                || lower.contains("first to respond") || lower.contains("be the first to")
                || lower.contains("type the word") || lower.contains("type this word")
                || lower.contains("type in this word") || lower.contains("type any word")
                || lower.contains("type in chat") || lower.contains("type the correct word")
                || lower.contains("type the correct answer") || lower.contains("say the word")
                || lower.contains("say this word") || lower.contains("write the word")
                || lower.contains("write this word") || lower.contains("copy the message")
                || lower.contains("copy this message") || lower.contains("repeat after me")
                || lower.contains("retype") || lower.contains("fast type")
                || lower.contains("chat game") || lower.contains("guess the word")
                || lower.contains("guess this word")) {
            return Game.TYPE;
        }
        return Game.NONE;
    }

    private static boolean isTypeTitle(String lower) {
        return lower.matches("^\\s*type(?:\\s+it)?\\s*[:!]?\\s*$")
                || lower.matches("^\\s*reaction(?:\\s+(?:test|game|time))?\\s*[:!]?\\s*$");
    }

    private static boolean wantsPhraseContext(String lower) {
        return lower.contains("fast type") || lower.contains("type it")
                || lower.contains("retype") || lower.contains("sentence")
                || lower.contains("phrase") || lower.contains("message")
                || lower.contains("copy") || lower.contains("repeat")
                || lower.contains("long text") || lower.contains("text:");
    }

    private String direct(String line, String lower) {
        if (decodeAnswers.getBool() && isDecodeLine(lower)) {
            String answer = decodeDirect(line, lower);
            if (answer != null) {
                return answer;
            }
        }
        if (fillAnswers.getBool() && fillRelevant(line, lower)) {
            String answer = fillAnswer(line, lower);
            if (answer != null) {
                return answer;
            }
        }
        if (reverse.getBool() && isReverseGameText(lower)) {
            String answer = reverseDirect(line, lower);
            if (answer != null) {
                return answer;
            }
        }
        if (unscramble.getBool() && isUnscrambleLine(lower)) {
            String answer = unscrambleDirect(line, lower);
            if (answer != null) {
                return answer;
            }
        }
        if (solveMath.getBool()) {
            String answer = mathAnswer(line, lower);
            if (answer != null) {
                return answer;
            }
        }
        if (answerTrivia.getBool()) {
            Trivia trivia = triviaLookup(line);
            if (trivia != null && !trivia.answers().isEmpty()) {
                return trivia.answers().get(0);
            }
        }
        if (typeAnswers.getBool() && !hasOtherGameHint(lower)) {
            String answer = typeDirect(line, lower);
            if (answer != null) {
                return answer;
            }
        }
        return null;
    }

    private String contextual(String line, String lower) {
        return switch (context) {
            case TYPE -> {
                if (!typeAnswers.getBool()) {
                    yield null;
                }
                yield typeContext(line, lower);
            }
            case UNSCRAMBLE -> {
                if (!unscramble.getBool()) {
                    yield null;
                }
                String target = labelOrBare(line, "scrambled word", "scrambled", "word", "letters", "anagram");
                yield target == null ? null : unscrambleTarget(target);
            }
            case REVERSE -> {
                if (!reverse.getBool()) {
                    yield null;
                }
                String target = labelOrBare(line, "reversed word", "reversed", "backwards", "word");
                yield target == null ? null : reverseTarget(target);
            }
            case MATH -> {
                if (!solveMath.getBool()) {
                    yield null;
                }
                String rest = afterLabel(line, "equation", "math", "question", "problem");
                yield mathAnswer(rest != null ? rest : line, lower);
            }
            case FILL -> {
                if (!fillAnswers.getBool()) {
                    yield null;
                }
                yield fillAnswer(line, lower);
            }
            case DECODE -> {
                if (!decodeAnswers.getBool()) {
                    yield null;
                }
                String decoded = decodeDirect(line, lower);
                yield decoded != null ? decoded : decodeBare(line);
            }
            case TRIVIA -> {
                if (!answerTrivia.getBool()) {
                    yield null;
                }
                Trivia trivia = triviaLookup(line);
                yield trivia == null ? null : trivia.answers().get(0);
            }
            default -> null;
        };
    }

    // ------------------------------------------------------------------
    // Type / say / copy / reaction
    // ------------------------------------------------------------------

    private String typeDirect(String line, String lower) {
        if (TYPE_ANY_WORD.matcher(lower).find()) {
            return "hi";
        }
        Matcher quoted = TYPE_QUOTED.matcher(line);
        if (quoted.find()) {
            String target = quotedTarget(quoted.group(1));
            if (validAnswer(target)) {
                return target;
            }
        }
        String colon = typeAfterSeparator(line, ':');
        if (colon != null) {
            String target = trimTarget(colon);
            if (validAnswer(target) && !looksLikeInstruction(target.toLowerCase(Locale.ROOT))) {
                return target;
            }
        }
        String colonOrDash = typeAfterSeparator(line, '-');
        if (colonOrDash != null) {
            String target = trimTarget(colonOrDash);
            if (validAnswer(target) && !looksLikeInstruction(target.toLowerCase(Locale.ROOT))) {
                return target;
            }
        }
        Matcher inline = TYPE_INLINE.matcher(line);
        while (inline.find()) {
            String target = trimTarget(inline.group(1));
            String tail = line.substring(inline.end());
            if (!validAnswer(target) || !benignTail(tail)) {
                continue;
            }
            if (STOP_WORDS.contains(target.toLowerCase(Locale.ROOT))) {
                continue;
            }
            return target;
        }
        Matcher rest = TYPE_REST.matcher(line);
        if (rest.find()) {
            String target = trimTarget(rest.group(1));
            if (isLikelyTypeTarget(target)) {
                return target;
            }
        }
        return null;
    }

    private static boolean isLikelyTypeTarget(String target) {
        if (!validAnswer(target)) {
            return false;
        }
        String lower = target.toLowerCase(Locale.ROOT);
        if (STOP_WORDS.contains(lower)) {
            return false;
        }
        return !lower.matches(".*\\b(?:letter|option|choice|answer|word|phrase|text|message|chat"
                + "|below|correct|first|win|wins|prize|reward|now|fast|quickly|please)\\b.*");
    }

    /** Text after the last colon or spaced dash when the line starts like a type prompt. */
    private static String typeAfterSeparator(String line, char separator) {
        int index = separator == ':' ? line.lastIndexOf(':') : spacedDashIndex(line);
        if (index < 0) {
            return null;
        }
        String prefix = line.substring(0, index);
        Matcher matcher = TYPE_PREFIX.matcher(prefix);
        if (!matcher.find()) {
            return null;
        }
        String verb = matcher.group(1).toLowerCase(Locale.ROOT);
        String afterVerb = prefix.substring(matcher.end()).trim().toLowerCase(Locale.ROOT);
        if (afterVerb.equals("of") || afterVerb.startsWith("of ")) {
            return null;
        }
        if ((verb.equals("copy") || verb.equals("repeat"))
                && !hasAnyWord(line.toLowerCase(Locale.ROOT), "word", "message", "phrase",
                        "sentence", "text", "chat", "win", "wins", "game", "prize",
                        "reward", "reaction", "me")) {
            return null;
        }
        if (separator == '-' && !line.substring(index + 1).startsWith(" ")) {
            return null;
        }
        return line.substring(index + 1).trim();
    }

    private static int spacedDashIndex(String line) {
        Pattern pattern = Pattern.compile("\\s-\\s");
        Matcher matcher = pattern.matcher(line);
        int index = -1;
        while (matcher.find()) {
            index = matcher.start() + 1;
        }
        return index;
    }

    private String typeContext(String line, String lower) {
        String rest = afterLabel(line, "word", "answer", "phrase", "message", "text", "code",
                "value", "target", "type", "say");
        if (rest != null) {
            String target = trimTarget(rest);
            if (validAnswer(target)) {
                return target;
            }
        }
        String target = contextualTarget(line, phraseContext);
        if (target != null && !looksLikeInstruction(target.toLowerCase(Locale.ROOT))) {
            return target;
        }
        return null;
    }

    private static String quotedTarget(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.replaceAll("\\s+", " ").trim();
        return value.length() < 2 ? null : value;
    }

    private static String trimTarget(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim()
                .replaceAll("^[\\s\"'`]+", "")
                .replaceAll("[\\s\"'`]+$", "")
                .trim();
        value = value.replaceAll("^[\\u2022\\u00b7\\u00bb>\\-]+\\s*", "").trim();
        value = value.replaceAll(
                "(?i)(?:\\s+(?:in\\s+chat|to\\s+win|wins?|for\\s+(?:a\\s+)?(?:prize|reward|win|money)"
                        + "|now|fast|quickly|please|good\\s+luck|before\\s+anyone\\s+else|first)"
                        + "[\\s!.,;:]*)+$", "").trim();
        if (value.indexOf(' ') < 0) {
            value = value.replaceAll("[.!?,;:]+$", "").trim();
        }
        value = value.replaceAll("^[\"'`]+|[\"'`]+$", "").trim();
        return value.isEmpty() ? null : value;
    }

    private static boolean validAnswer(String target) {
        if (target == null) {
            return false;
        }
        String value = target.trim();
        return value.length() >= 2 && value.length() <= 256
                && value.matches("[\\x20-\\x7E]+");
    }

    private static boolean benignTail(String tail) {
        String rest = tail.trim().replaceAll("^[\\s!.,;:\\)\\]\\*_~\\-]+", "");
        if (rest.isEmpty()) {
            return true;
        }
        if (!rest.matches("[A-Za-z0-9\\s!.,;:\\)\\]\\*_~\\-]+")) {
            return false;
        }
        String cleaned = rest.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9\\s]", " ").trim();
        if (cleaned.isEmpty()) {
            return true;
        }
        for (String word : cleaned.split("\\s+")) {
            if (!TAIL_WORDS.contains(word)) {
                return false;
            }
        }
        return true;
    }

    private static boolean hasOtherGameHint(String lower) {
        return hasAnyWord(lower, "unscramble", "unscrambled", "scramble", "scrambled",
                "reverse", "reversed", "backwards", "backward", "unreverse", "decode",
                "decrypt", "decipher", "cipher", "rot13", "a1z26", "solve", "equation",
                "math", "maths", "fill", "blank", "missing", "hangman", "trivia",
                "multiple");
    }

    // ------------------------------------------------------------------
    // Reverse / unscramble
    // ------------------------------------------------------------------

    private static boolean validReverseTarget(String target) {
        if (target == null) {
            return false;
        }
        String lower = target.toLowerCase(Locale.ROOT).trim();
        return !lower.isEmpty() && !STOP_WORDS.contains(lower) && !looksLikeInstruction(lower);
    }

    private static boolean isReverseGameText(String lower) {
        if (hasAnyWord(lower, "unreverse")) {
            return true;
        }
        if (lower.matches("^\\s*(?:reverse|reversed|backwards|backward)\\s*[:\\-!].*")) {
            return true;
        }
        if (lower.contains("reverse the word") || lower.contains("reverse this word")
                || lower.contains("reverse a word") || lower.contains("reverse word")
                || lower.contains("reverse the phrase") || lower.contains("reverse this phrase")
                || lower.contains("reverse the text") || lower.contains("reverse this text")
                || lower.contains("reverse this") || lower.contains("reverse it")
                || lower.contains("word backwards") || lower.contains("backwards word")
                || lower.contains("in reverse") || lower.contains("reverse game")
                || lower.contains("reverse test") || lower.contains("type it backwards")
                || lower.contains("type this backwards") || lower.contains("type backwards")
                || lower.contains("write it backwards") || lower.contains("say it backwards")
                || lower.contains("spell it backwards")) {
            return true;
        }
        return lower.matches(".*\\b(?:type|write|spell|say|copy|repeat|what is|whats)\\b.*\\bbackwards\\b.*")
                || lower.matches(".*\\bbackwards\\b.*\\b(?:type|write|spell|say|word|text)\\b.*");
    }

    private static boolean isReverseTitle(String lower) {
        return lower.matches("^\\s*(?:unreverse|reverse|reversed|backwards|backward)\\s*[:!]?\\s*$");
    }

    private String reverseDirect(String line, String lower) {
        Matcher label = REVERSE_LABEL.matcher(line);
        if (label.find()) {
            String target = trimTarget(label.group(1));
            if (validReverseTarget(target)) {
                String answer = reverseTarget(target);
                if (answer != null) {
                    return answer;
                }
            }
        }
        Matcher before = REVERSE_BEFORE.matcher(line);
        if (before.find()) {
            String target = trimTarget(before.group(1));
            if (validReverseTarget(target)) {
                String answer = reverseTarget(target);
                if (answer != null) {
                    return answer;
                }
            }
        }
        Matcher after = REVERSE_AFTER.matcher(line);
        if (after.find()) {
            String target = trimTarget(after.group(1));
            if (validReverseTarget(target)) {
                String answer = reverseTarget(target);
                if (answer != null) {
                    return answer;
                }
            }
        }
        if (!lower.contains("first") && !lower.contains("wins")) {
            Matcher end = REVERSE_END.matcher(line);
            if (end.find()) {
                String target = trimTarget(end.group(1));
                if (validReverseTarget(target)) {
                    String answer = reverseTarget(target);
                    if (answer != null) {
                        return answer;
                    }
                }
            }
        }
        return null;
    }

    private static String reverseTarget(String raw) {
        String target = trimTarget(raw);
        if (target == null) {
            return null;
        }
        String value = target.replaceAll("\\s+", " ").trim();
        if (!value.matches("[A-Za-z][A-Za-z\\- ]{1,64}")) {
            return null;
        }
        return new StringBuilder(value).reverse().toString();
    }

    private static boolean isUnscrambleLine(String lower) {
        if (hasAnyWord(lower, "unscramble", "unscrambled")) {
            return true;
        }
        if (lower.contains("word scramble") || lower.contains("scramble the")
                || lower.contains("scramble this") || lower.contains("scrambled word")
                || lower.contains("scrambled letters") || lower.contains("scrambled text")
                || lower.contains("scrambled phrase") || lower.contains("jumbled word")
                || lower.contains("jumbled letters") || lower.contains("word jumble")
                || lower.contains("anagram game") || lower.contains("anagram of")
                || lower.contains("anagram word")) {
            return true;
        }
        return lower.matches("^\\s*(?:scrambled?|jumble|jumbled|anagram)\\s*[:\\-].*");
    }

    private static boolean isUnscrambleTitle(String lower) {
        return lower.matches("^\\s*(?:word\\s+)?(?:scramble|scrambled|jumble|jumbled|anagram)\\s*[:!]?\\s*$");
    }

    private String unscrambleDirect(String line, String lower) {
        Matcher label = UNSCRAMBLE_LABEL.matcher(line);
        if (label.find()) {
            String target = trimTarget(label.group(1));
            String answer = unscrambleTarget(target);
            if (answer != null) {
                return answer;
            }
        }
        if (!lower.contains("first") && !lower.contains("wins") && !looksLikeInstruction(lower)) {
            Matcher end = UNSCRAMBLE_END.matcher(line);
            if (end.find()) {
                String target = trimTarget(end.group(1));
                if (target != null && !STOP_WORDS.contains(target.toLowerCase(Locale.ROOT))) {
                    String answer = unscrambleTarget(target);
                    if (answer != null) {
                        return answer;
                    }
                }
            }
        }
        return null;
    }

    private static String unscrambleTarget(String raw) {
        String target = trimTarget(raw);
        if (target == null) {
            return null;
        }
        int paren = target.indexOf('(');
        if (paren > 0) {
            target = target.substring(0, paren).trim();
        }
        String value = target.replaceAll("\\s+", " ").trim();
        if (!value.matches("[A-Za-z]+(?:\\s+[A-Za-z]+){0,2}")) {
            return null;
        }
        String[] parts = value.split("\\s+");
        if (parts.length == 1) {
            return unscrambleAnswer(parts[0]);
        }
        StringBuilder phrase = new StringBuilder();
        for (String part : parts) {
            String solved = unscrambleAnswer(part);
            if (solved == null) {
                return null;
            }
            if (phrase.length() > 0) {
                phrase.append(' ');
            }
            phrase.append(solved);
        }
        return phrase.toString();
    }

    // ------------------------------------------------------------------
    // Fill in the blanks / completion
    // ------------------------------------------------------------------

    private boolean fillRelevant(String line, String lower) {
        if (line.indexOf('_') < 0) {
            return false;
        }
        if (context == Game.FILL || hasFillHint(lower)) {
            return true;
        }
        return isPurePatternLine(line);
    }

    private static boolean hasFillHint(String lower) {
        if (lower.contains("fill in") || lower.contains("fill out")
                || lower.contains("fill the gap") || lower.contains("fill the blank")
                || lower.contains("complete the word") || lower.contains("missing letter")
                || lower.contains("missing letters") || lower.contains("letters are missing")
                || lower.contains("reveal the") || lower.contains("guess the")
                || lower.contains("what word") || lower.contains("word pattern")) {
            return true;
        }
        return hasAnyWord(lower, "completion", "blank", "hangman", "missing", "complete");
    }

    private static boolean isPurePatternLine(String line) {
        String value = stripPrefix(line).trim();
        value = value.replaceAll("[.!?,;:]+$", "").trim();
        value = value.replaceAll(
                "(?i)^(?:word|words|letters?|pattern|answer|scrambled?|reversed?|question)\\s*[:\\-]\\s*",
                "").trim();
        if (value.isEmpty() || !value.matches("[A-Za-z_]+(?:\\s+[A-Za-z_]+)*")) {
            return false;
        }
        if (value.toLowerCase(Locale.ROOT).matches(".*\\b(?:joined|left|slain|fell|made|was|killed"
                + "|died|disconnected|connected|advancement|achievement|achievements)\\b.*")) {
            return false;
        }
        boolean blank = false;
        boolean letter = false;
        for (char character : value.toCharArray()) {
            if (character == '_') {
                blank = true;
            } else if (Character.isLetter(character)) {
                letter = true;
            }
        }
        // A spaced pattern such as "_ _ _ _ _ _ _ _ _" has no letters at all.
        return blank && (letter || value.replace(" ", "").length() >= 3);
    }

    private String fillAnswer(String line, String lower) {
        String best = null;
        Matcher blocks = WORD_BLOCK.matcher(line);
        while (blocks.find()) {
            String block = blocks.group();
            String[] tokens = block.split("\\s+");
            List<String> candidates = new ArrayList<>();
            for (int start = 0; start < tokens.length; start++) {
                for (int length = 1; length <= 12 && start + length <= tokens.length; length++) {
                    StringBuilder span = new StringBuilder();
                    boolean blank = false;
                    boolean letter = false;
                    for (int index = start; index < start + length; index++) {
                        String token = tokens[index];
                        if (index > start) {
                            span.append(' ');
                        }
                        span.append(token);
                        for (char character : token.toCharArray()) {
                            if (character == '_') {
                                blank = true;
                            } else if (Character.isLetter(character)) {
                                letter = true;
                            }
                        }
                    }
                    // A pattern with no letters at all fits many words; let the
                    // AI fallback choose instead of guessing the first one.
                    if (!blank || !letter) {
                        continue;
                    }
                    String candidate = span.toString();
                    candidates.add(candidate);
                }
            }
            candidates.sort((left, right) -> Integer.compare(right.length(), left.length()));
            for (String candidate : candidates) {
                String found = matchPattern(candidate);
                if (found != null) {
                    best = found;
                    break;
                }
            }
            if (best != null) {
                return best;
            }
        }
        return null;
    }

    private static String matchPattern(String pattern) {
        String value = pattern.toLowerCase(Locale.ROOT).trim().replaceAll("\\s+", " ");
        if (value.matches("(?:[a-z_] ){2,}[a-z_]")) {
            value = value.replace(" ", "");
        }
        if (value.indexOf(' ') >= 0) {
            String regex = patternRegex(value);
            for (String phrase : PHRASES) {
                if (phrase.matches(regex)) {
                    return phrase;
                }
            }
            return null;
        }
        String regex = patternRegex(value);
        for (String word : WORDS) {
            if (word.length() == value.length() && word.matches(regex)) {
                return word;
            }
        }
        return null;
    }

    private static String patternRegex(String pattern) {
        StringBuilder regex = new StringBuilder("^");
        for (char character : pattern.toCharArray()) {
            if (character == '_') {
                regex.append("[a-z]");
            } else if (character == ' ') {
                regex.append(' ');
            } else if ((character >= 'a' && character <= 'z')) {
                regex.append(character);
            } else {
                return "^$a";
            }
        }
        return regex.append('$').toString();
    }

    // ------------------------------------------------------------------
    // Decode ciphers
    // ------------------------------------------------------------------

    private static boolean isDecodeLine(String lower) {
        return hasAnyWord(lower, "decode", "decoded", "decrypt", "decipher", "cipher",
                "rot13", "a1z26");
    }

    private static boolean isDecodeHeader(String lower) {
        if (hasAnyWord(lower, "rot13", "a1z26")) {
            return true;
        }
        if (lower.matches("^\\s*(?:decode|decoded|decrypt|decipher|cipher)\\s*(?:\\([^)]*\\))?\\s*[:!]?\\s*$")) {
            return true;
        }
        return lower.contains("decode this") || lower.contains("decode the")
                || lower.contains("decode word") || lower.contains("decrypt this")
                || lower.contains("decrypt the") || lower.contains("cipher:")
                || lower.contains("secret code");
    }

    private String decodeDirect(String line, String lower) {
        String payload = decodePayload(line);
        if (payload == null || payload.isBlank()) {
            return null;
        }
        if (lower.contains("rot13")) {
            String value = trimTarget(payload);
            if (value != null && value.toLowerCase(Locale.ROOT).startsWith("rot13")) {
                value = value.substring(5).replaceAll("^[\\s:\\-]+", "").trim();
            }
            if (value == null) {
                return null;
            }
            String decoded = rot13(value);
            return decoded.matches(".*[A-Za-z]{2,}.*") ? decoded : null;
        }
        String numbers = decodeNumbers(line);
        if (numbers != null) {
            return numbers;
        }
        return decodeToken(payload, false);
    }

    private String decodeBare(String line) {
        String numbers = decodeNumbers(line);
        if (numbers != null) {
            return numbers;
        }
        return decodeToken(stripPrefix(line), contextRot13);
    }

    private static String decodeToken(String raw, boolean forceRot13) {
        String token = trimTarget(raw);
        if (token == null) {
            return null;
        }
        if (forceRot13) {
            String decoded = rot13(token);
            return decoded.matches(".*[A-Za-z]{2,}.*") ? decoded : null;
        }
        String letters = token.replaceAll("[^A-Za-z ]", " ")
                .replaceAll("\\s+", " ").trim();
        if (letters.replace(" ", "").length() < 2) {
            return null;
        }
        String reversed = new StringBuilder(letters).reverse().toString();
        if (isKnownPhrase(reversed)) {
            return reversed;
        }
        String rotated = rot13(letters);
        if (isKnownPhrase(rotated)) {
            return rotated;
        }
        return null;
    }

    private static String decodePayload(String line) {
        int colon = line.indexOf(':');
        if (colon >= 0) {
            String rest = line.substring(colon + 1).trim();
            if (!rest.isEmpty() && !isOnlyCipherMode(rest)) {
                return rest;
            }
        }
        Matcher matcher = DECODE_PAYLOAD.matcher(line);
        if (matcher.find()) {
            int group = matcher.groupCount();
            if (group >= 1 && matcher.group(1) != null) {
                String rest = matcher.group(1).trim();
                if (!isOnlyCipherMode(rest)) {
                    return rest;
                }
            }
        }
        return null;
    }

    private static boolean isOnlyCipherMode(String value) {
        String mode = value.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", " ").trim();
        if (mode.isEmpty()) {
            return true;
        }
        return mode.matches("(?:rot13|a1z26|decode|decoded|decrypt|decipher|cipher|numbers?|letters?"
                + "|codes?|words?|this|the|following|is|using|with|in)"
                + "(?:\\s+(?:rot13|a1z26|decode|decoded|decrypt|decipher|cipher|numbers?|letters?"
                + "|codes?|words?|this|the|following|is|using|with|in))*");
    }

    private static String decodeNumbers(String line) {
        Matcher matcher = DECODE_NUMBERS.matcher(line);
        if (!matcher.find()) {
            return null;
        }
        String sequence = matcher.group(1);
        String[] parts = sequence.split("[\\s,.\\-]+");
        if (parts.length < 3) {
            return null;
        }
        StringBuilder decoded = new StringBuilder();
        for (String part : parts) {
            int value;
            try {
                value = Integer.parseInt(part);
            } catch (NumberFormatException error) {
                return null;
            }
            if (value < 1 || value > 26) {
                return null;
            }
            decoded.append((char) ('a' + value - 1));
        }
        return decoded.toString();
    }

    private static String rot13(String value) {
        StringBuilder out = new StringBuilder(value.length());
        for (char character : value.toCharArray()) {
            if (character >= 'a' && character <= 'z') {
                out.append((char) ('a' + (character - 'a' + 13) % 26));
            } else if (character >= 'A' && character <= 'Z') {
                out.append((char) ('A' + (character - 'A' + 13) % 26));
            } else {
                out.append(character);
            }
        }
        return out.toString();
    }

    // ------------------------------------------------------------------
    // Trivia and multiple choice
    // ------------------------------------------------------------------

    private static Trivia triviaLookup(String line) {
        String normalized = normalize(line);
        if (normalized.length() < 8) {
            return null;
        }
        Trivia best = null;
        int bestLength = 0;
        for (Trivia entry : TRIVIA) {
            for (String key : entry.keys()) {
                if (key.length() >= 8 && key.length() > bestLength
                        && containsPhrase(normalized, key)) {
                    best = entry;
                    bestLength = key.length();
                }
            }
        }
        return best;
    }

    private String solveChoice() {
        if (choiceQuestion == null || choiceOptions.isEmpty()) {
            return null;
        }
        Trivia trivia = triviaLookup(choiceQuestion);
        if (trivia != null) {
            for (String answer : trivia.answers()) {
                String letter = matchOption(answer);
                if (letter != null) {
                    return letter;
                }
            }
        }
        String math = mathAnswer(choiceQuestion, choiceQuestion.toLowerCase(Locale.ROOT));
        if (math != null) {
            String letter = matchOption(math);
            if (letter != null) {
                return letter;
            }
        }
        return null;
    }

    private String matchOption(String answer) {
        String wanted = normalize(answer);
        if (wanted.isEmpty()) {
            return null;
        }
        Set<String> wantedWords = optionWords(wanted);
        String bestLetter = null;
        int bestScore = 0;
        for (Map.Entry<String, String> option : choiceOptions.entrySet()) {
            String text = normalize(option.getValue());
            if (text.isEmpty()) {
                continue;
            }
            int score = 0;
            if (text.equals(wanted)) {
                score = 10_000;
            } else {
                Set<String> textWords = optionWords(text);
                if (!wantedWords.isEmpty() && wantedWords.equals(textWords)) {
                    score = 5_000 + wantedWords.size();
                } else if (!wantedWords.isEmpty() && !textWords.isEmpty()
                        && textWords.containsAll(wantedWords)) {
                    score = 3_000 + wantedWords.size() * 10 - textWords.size();
                } else if (!wantedWords.isEmpty() && !textWords.isEmpty()
                        && wantedWords.containsAll(textWords)) {
                    score = 2_000 + textWords.size() * 10 - wantedWords.size();
                } else if (containsPhrase(text, wanted) || containsPhrase(wanted, text)) {
                    score = 1_000;
                }
            }
            if (score > bestScore) {
                bestScore = score;
                bestLetter = option.getKey();
            }
        }
        return bestLetter;
    }

    /** Compares option words without filler words, so "and" or order does not break a match. */
    private static Set<String> optionWords(String normalized) {
        Set<String> words = new HashSet<>();
        for (String word : normalized.split(" ")) {
            if (!word.isEmpty() && !OPTION_FILLER_WORDS.contains(word)) {
                words.add(word);
            }
        }
        return words;
    }

    private static boolean containsPhrase(String haystack, String needle) {
        return (" " + haystack + " ").contains(" " + needle + " ");
    }

    private static boolean isChoiceInstruction(String lower) {
        if (lower.equals("multiple choice") || lower.contains("multiple choice")) {
            return true;
        }
        if (lower.contains("correct letter") || lower.contains("type a letter")
                || lower.contains("type letter") || lower.contains("type the letter")
                || lower.contains("click or type") || lower.contains("type or click")
                || lower.contains("pick the right answer") || lower.contains("choose the correct")
                || lower.contains("one try") || lower.contains("one pick")) {
            return true;
        }
        return lower.matches("^(?:please\\s+)?(?:type|choose|pick|select|answer|reply|send|write)\\b.*"
                + "\\b(?:letter|option|choice)\\b.*");
    }

    // ------------------------------------------------------------------
    // Arithmetic
    // ------------------------------------------------------------------

    private String mathAnswer(String line, String lower) {
        String normalized = normalizeMathText(line);
        String converted = convertWordMath(normalized);
        String source = converted != null ? converted : normalized;
        String prepared = convertSpecialMath(source)
                .replaceAll("(?<=\\d)\\s*[xX]\\s*(?=\\d)", "*")
                .replace('\u00d7', '*')
                .replace('\u00f7', '/')
                .replace('\u2212', '-');
        List<String> candidates = extractExpressions(prepared);
        for (int index = candidates.size() - 1; index >= 0; index--) {
            String expression = candidates.get(index);
            if (!mathQuestion(line, lower, expression)) {
                continue;
            }
            Double value = evaluate(expression);
            if (value != null && Double.isFinite(value)) {
                return format(value);
            }
        }
        Matcher root = SIMPLE_SQRT.matcher(prepared.trim());
        if (root.matches() && mathQuestion(line, lower, root.group())) {
            double value = parseDouble(root.group(1));
            if (Double.isFinite(value)) {
                return format(Math.sqrt(value));
            }
        }
        return null;
    }

    private static String convertSpecialMath(String text) {
        Matcher percent = PERCENT_OF.matcher(text);
        StringBuilder out = new StringBuilder();
        while (percent.find()) {
            percent.appendReplacement(out, "(" + percent.group(1) + "/100*" + percent.group(2) + ")");
        }
        percent.appendTail(out);
        String value = out.toString();
        Matcher squared = SQUARED.matcher(value);
        out = new StringBuilder();
        while (squared.find()) {
            squared.appendReplacement(out, squared.group(1) + "^2");
        }
        squared.appendTail(out);
        value = out.toString();
        Matcher cubed = CUBED.matcher(value);
        out = new StringBuilder();
        while (cubed.find()) {
            cubed.appendReplacement(out, cubed.group(1) + "^3");
        }
        cubed.appendTail(out);
        value = out.toString();
        Matcher root = SQRT_WORDS.matcher(value);
        out = new StringBuilder();
        while (root.find()) {
            root.appendReplacement(out, Matcher.quoteReplacement("\u221a" + root.group(1)));
        }
        root.appendTail(out);
        return out.toString();
    }

    private static double parseDouble(String value) {
        try {
            return Double.parseDouble(value);
        } catch (NumberFormatException error) {
            return Double.NaN;
        }
    }

    private static String normalizeMathText(String line) {
        return line.replace('\u00d7', '*')
                .replace('\u00f7', '/')
                .replace('\u2212', '-')
                .replace("\u00b2", "^2")
                .replace("\u00b3", "^3");
    }

    private static String convertWordMath(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        if (!lower.matches(".*\\b(?:plus|minus|times|multiplied|multiply|divided|divide|over)\\b.*")) {
            return null;
        }
        String value = lower;
        Matcher compound = COMPOUND_NUMBER.matcher(value);
        StringBuilder out = new StringBuilder();
        while (compound.find()) {
            int tens = TENS.getOrDefault(compound.group(1), 0);
            int units = UNITS.getOrDefault(compound.group(2), 0);
            compound.appendReplacement(out, Integer.toString(tens + units));
        }
        compound.appendTail(out);
        value = out.toString();
        // Avoid turning ordinary words that end in "x" into multiplication.
        Matcher words = NUMBER_WORD.matcher(value);
        StringBuilder numbers = new StringBuilder();
        while (words.find()) {
            Integer number = NUMBER_VALUES.get(words.group(1));
            words.appendReplacement(numbers, number == null ? words.group(1) : number.toString());
        }
        words.appendTail(numbers);
        return numbers.toString()
                .replaceAll("\\b(?:multiplied\\s+by|multiplied|multiply\\s+by|times)\\b", " * ")
                .replaceAll("\\b(?:divided\\s+by|divide\\s+by|over)\\b", " / ")
                .replaceAll("\\bplus\\b", " + ")
                .replaceAll("\\bminus\\b", " - ");
    }

    private static List<String> extractExpressions(String text) {
        List<String> out = new ArrayList<>();
        int index = 0;
        while (index < text.length()) {
            if (!isMathChar(text.charAt(index))) {
                index++;
                continue;
            }
            int start = index;
            while (index < text.length() && isMathChar(text.charAt(index))) {
                index++;
            }
            String run = trimExpression(text.substring(start, index));
            if (isExpressionCandidate(run)) {
                out.add(run);
            }
        }
        return out;
    }

    private static boolean isMathChar(char character) {
        return (character >= '0' && character <= '9')
                || character == '.' || character == '+' || character == '-'
                || character == '*' || character == '/' || character == '^'
                || character == '(' || character == ')' || character == '\u221a'
                || Character.isWhitespace(character);
    }

    private static String trimExpression(String value) {
        String out = value.trim();
        while (!out.isEmpty()) {
            char last = out.charAt(out.length() - 1);
            if (last == '+' || last == '-' || last == '*' || last == '/'
                    || last == '^' || last == '.') {
                out = out.substring(0, out.length() - 1).trim();
            } else {
                break;
            }
        }
        return out;
    }

    private static boolean isExpressionCandidate(String expression) {
        if (expression.length() < 3) {
            return false;
        }
        int numbers = 0;
        Matcher matcher = Pattern.compile("\\d+(?:\\.\\d+)?").matcher(expression);
        while (matcher.find()) {
            numbers++;
        }
        if (expression.indexOf('\u221a') >= 0) {
            return numbers >= 1;
        }
        if (numbers < 2) {
            return false;
        }
        return expression.matches(".*[+\\-*/^].*");
    }

    private boolean mathQuestion(String line, String lower, String expression) {
        if (context == Game.MATH) {
            return true;
        }
        if (line.indexOf('?') >= 0 || line.indexOf('=') >= 0) {
            return true;
        }
        if (hasAnyWord(lower, "solve", "equation", "math", "maths", "calculate",
                "evaluate", "compute", "answer", "equals", "result")
                || lower.contains("what is") || lower.contains("what's")
                || lower.contains("whats") || lower.contains("how much")) {
            return true;
        }
        return onlyMathWords(line);
    }

    private static boolean onlyMathWords(String line) {
        String words = line.replaceAll("[^A-Za-z\\s]", " ").replaceAll("\\s+", " ").trim();
        if (words.isEmpty()) {
            return true;
        }
        for (String word : words.toLowerCase(Locale.ROOT).split(" ")) {
            if (word.isEmpty()) {
                continue;
            }
            if (!MATH_PROMPT_WORDS.contains(word)) {
                return false;
            }
        }
        return true;
    }

    // ------------------------------------------------------------------
    // Shared helpers
    // ------------------------------------------------------------------

    private static boolean isPlayerChat(String line) {
        if (line == null) {
            return false;
        }
        String trimmed = line.trim();
        if (trimmed.matches("^(?:\\[[^\\]]{1,32}\\]\\s*)*<[A-Za-z0-9_]{1,16}>.*")) {
            return true;
        }
        Matcher separator = PLAYER_SEPARATOR_CHAT.matcher(trimmed);
        if (separator.matches() && !isGameChatName(separator.group(1))) {
            return true;
        }
        if (PLAYER_COLON_CHAT.matcher(trimmed).matches()) {
            String withoutPrefixes = BRACKET_PREFIX.matcher(trimmed).replaceFirst("").trim();
            int colon = withoutPrefixes.indexOf(':');
            if (colon > 0) {
                String name = withoutPrefixes.substring(0, colon).trim();
                if (name.matches("[A-Za-z0-9_]{2,16}") && !isGameChatName(name)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Bot/server names stay eligible as server messages even with Name: or Name » chat formats. */
    private static boolean isGameChatName(String name) {
        if (name == null) {
            return false;
        }
        String lower = name.toLowerCase(Locale.ROOT);
        return GAME_CHAT_LABELS.contains(lower) || lower.endsWith("bot")
                || lower.endsWith("chatgames") || lower.equals("chatgame")
                || lower.equals("server") || lower.equals("system") || lower.equals("console");
    }

    private static String clean(String message) {
        if (message == null) {
            return "";
        }
        String value = message
                .replaceAll("\u00a7.", "")
                .replace('\u00a0', ' ')
                .replace('\u2018', '\'')
                .replace('\u2019', '\'')
                .replace('\u201c', '"')
                .replace('\u201d', '"')
                .replace('\u2212', '-')
                .replace('\u2013', '-')
                .replace('\u2014', '-')
                .replace("\uFE0E", "")
                .replace("\uFE0F", "")
                .replace("\u200B", "");
        value = ICON_TOKEN.matcher(value).replaceAll(" ");
        StringBuilder mapped = new StringBuilder(value.length());
        for (char character : value.toCharArray()) {
            mapped.append(smallCaps(character));
        }
        return mapped.toString().replaceAll("\\s+", " ").trim();
    }

    /** UltraChatGames and some other plugins print headings in Unicode small capitals. */
    private static char smallCaps(char character) {
        switch (character) {
            case '\u1D00': return 'a';
            case '\u0299': return 'b';
            case '\u1D04': return 'c';
            case '\u1D05': return 'd';
            case '\u1D07': return 'e';
            case '\uA730': return 'f';
            case '\u0262': return 'g';
            case '\u029C': return 'h';
            case '\u026A': return 'i';
            case '\u1D0A': return 'j';
            case '\u1D0B': return 'k';
            case '\u029F': return 'l';
            case '\u1D0D': return 'm';
            case '\u0274': return 'n';
            case '\u1D0F': return 'o';
            case '\u1D18': return 'p';
            case '\uA756': return 'q';
            case '\u0280': return 'r';
            case '\uA731': return 's';
            case '\u1D1B': return 't';
            case '\u1D1C': return 'u';
            case '\u1D20': return 'v';
            case '\u1D21': return 'w';
            case '\u1D61': return 'x';
            case '\u02E3': return 'x';
            case '\u028F': return 'y';
            case '\u1D22': return 'z';
            default: return character;
        }
    }

    private static String normalize(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        StringBuilder out = new StringBuilder(lower.length());
        boolean space = false;
        for (char character : lower.toCharArray()) {
            if ((character >= 'a' && character <= 'z') || (character >= '0' && character <= '9')) {
                if (space && out.length() > 0) {
                    out.append(' ');
                }
                space = false;
                out.append(character);
            } else if (character == '\'') {
                // Drop apostrophes so "what's" matches "whats".
            } else {
                space = true;
            }
        }
        return out.toString().trim();
    }

    private static boolean hasAnyWord(String lower, String... words) {
        String spaced = " " + lower.replaceAll("[^a-z0-9]+", " ") + " ";
        for (String word : words) {
            if (spaced.contains(" " + word + " ")) {
                return true;
            }
        }
        return false;
    }

    private static String stripPrefix(String line) {
        String value = line.trim();
        value = BRACKET_PREFIX.matcher(value).replaceFirst("").trim();
        value = BULLET_PREFIX.matcher(value).replaceFirst("").trim();
        return value;
    }

    /**
     * Removes server and plugin banners such as "CHAT GAMES »",
     * "[RexChatGames] Math - " and "ChatGames:". Player chat is filtered before
     * this runs, so a real player name is never removed here.
     */
    private static String stripBrandPrefix(String line) {
        String value = line == null ? "" : line.trim();
        Matcher bracket = BRACKET_PREFIX.matcher(value);
        while (bracket.find()) {
            String tag = bracket.group().trim();
            String inner = tag.replaceAll("^\\[|\\]\\s*$", "").trim();
            if (inner.matches("[A-Ha-h]")) {
                break;
            }
            value = value.substring(bracket.end()).trim();
            bracket = BRACKET_PREFIX.matcher(value);
        }
        value = BRAND_PREFIX.matcher(value).replaceFirst("").trim();
        Matcher label = GAME_LABEL_DASH.matcher(value);
        if (label.matches()
                && GAME_CHAT_LABELS.contains(label.group(1).trim().toLowerCase(Locale.ROOT))) {
            value = label.group(2).trim();
        }
        value = BULLET_PREFIX.matcher(value).replaceFirst("").trim();
        return value;
    }

    private static String contextualTarget(String line, boolean allowPhrase) {
        String value = stripPrefix(line);
        value = value.replaceAll("^[\"'`]+|[\"'`]+$", "").trim();
        if (value.isEmpty()) {
            return null;
        }
        if (value.matches("[A-Za-z0-9_\\-]{2,64}")) {
            return STOP_WORDS.contains(value.toLowerCase(Locale.ROOT)) ? null : value;
        }
        String single = value.replaceAll("[.!?,;:]+$", "");
        if (single.matches("[A-Za-z0-9_\\-]{2,64}")) {
            return STOP_WORDS.contains(single.toLowerCase(Locale.ROOT)) ? null : single;
        }
        if (!allowPhrase) {
            return null;
        }
        String lower = value.toLowerCase(Locale.ROOT);
        if (looksLikeInstruction(lower)) {
            return null;
        }
        String[] words = value.split("\\s+");
        if (words.length > 20 || value.length() > 180
                || !value.matches("[A-Za-z0-9_\\-][A-Za-z0-9_\\- ,.'!?]{1,180}")) {
            return null;
        }
        String first = words[0].toLowerCase(Locale.ROOT);
        if (STOP_WORDS.contains(first) && hasAnyWord(lower, "type", "say", "write", "first",
                "wins", "win", "prize", "respond", "chat", "word", "below", "scramble",
                "solve", "answer", "question")) {
            return null;
        }
        return value;
    }

    private static boolean looksLikeInstruction(String lower) {
        if (lower.matches("^(?:please\\s+)?(?:type|retype|say|write|send|enter|copy|repeat"
                + "|respond|answer|solve|unscramble|reverse|decode|spell|fill|complete|guess"
                + "|choose|pick|select)\\b.*")) {
            return true;
        }
        return lower.contains("first to") || lower.contains("first person")
                || lower.contains("first one") || lower.contains("in this word")
                || lower.contains("to win") || lower.contains("wins!")
                || lower.contains("chat to win") || lower.contains("correct letter")
                || lower.contains("correct word") || lower.contains("below!");
    }

    private static String afterLabel(String line, String... labels) {
        for (String label : labels) {
            Matcher matcher = Pattern.compile(
                    "(?i)(?<![a-z])(?:" + label + ")\\s*(?:(?:is|equals)\\s+|[:=\\-]\\s*)(.+)$")
                    .matcher(line);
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

    private static String labelOrBare(String line, String... labels) {
        String rest = afterLabel(line, labels);
        if (rest != null) {
            return rest;
        }
        if (looksLikeInstruction(line.toLowerCase(Locale.ROOT))) {
            return null;
        }
        String value = stripPrefix(line);
        value = value.replaceAll("^[\"'`]+|[\"'`]+$", "").trim();
        value = value.replaceAll("[.!?,;:]+$", "").trim();
        value = value.replaceAll("\\s*\\([^)]*\\)\\s*$", "").trim();
        if (value.matches("[A-Za-z]{2,24}(?:\\s+[A-Za-z]{2,24})?")) {
            return value;
        }
        return null;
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
        Arrays.sort(characters);
        return new String(characters);
    }

    private static String format(double value) {
        if (Math.abs(value) < 0.000001) {
            return "0";
        }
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

    private static Set<String> buildDictionary() {
        Set<String> words = new HashSet<>();
        for (String word : WORDS) {
            words.add(word.toLowerCase(Locale.ROOT));
        }
        for (String phrase : PHRASES) {
            words.add(phrase.toLowerCase(Locale.ROOT));
        }
        return words;
    }

    private static boolean isKnownPhrase(String value) {
        if (value == null) {
            return false;
        }
        String trimmed = value.trim().toLowerCase(Locale.ROOT);
        if (trimmed.isEmpty()) {
            return false;
        }
        for (String part : trimmed.split("\\s+")) {
            if (!part.matches("[a-z]+") || !DICTIONARY.contains(part)) {
                return false;
            }
        }
        return true;
    }

    private static List<Trivia> buildTrivia() {
        List<Trivia> list = new ArrayList<>();
        addTrivia(list, new String[] { "Paris" },
                "What is the capital of France?", "Capital of France?");
        addTrivia(list, new String[] { "London" },
                "What is the capital of the United Kingdom?", "What is the capital of England?");
        addTrivia(list, new String[] { "Washington, D.C.", "Washington" },
                "What is the capital of the United States?");
        addTrivia(list, new String[] { "Rome" }, "What is the capital of Italy?");
        addTrivia(list, new String[] { "Madrid" }, "What is the capital of Spain?");
        addTrivia(list, new String[] { "Berlin" }, "What is the capital of Germany?");
        addTrivia(list, new String[] { "Tokyo" }, "What is the capital of Japan?");
        addTrivia(list, new String[] { "Canberra" }, "What is the capital of Australia?");
        addTrivia(list, new String[] { "Ottawa" }, "What is the capital of Canada?");
        addTrivia(list, new String[] { "Beijing" }, "What is the capital of China?");
        addTrivia(list, new String[] { "Moscow" }, "What is the capital of Russia?");
        addTrivia(list, new String[] { "New Delhi" }, "What is the capital of India?");
        addTrivia(list, new String[] { "Brasilia" }, "What is the capital of Brazil?");
        addTrivia(list, new String[] { "Mexico City" }, "What is the capital of Mexico?");
        addTrivia(list, new String[] { "Cairo" }, "What is the capital of Egypt?");
        addTrivia(list, new String[] { "7" }, "How many continents are there?");
        addTrivia(list, new String[] { "1912" }, "What year did the Titanic sink?");
        addTrivia(list, new String[] { "Pacific" }, "What is the largest ocean?");
        addTrivia(list, new String[] { "Leonardo da Vinci" },
                "Who painted the Mona Lisa?", "Who painted Mona Lisa?");
        addTrivia(list, new String[] { "299792458" }, "What is the speed of light?");
        addTrivia(list, new String[] { "Water" },
                "What is H2O commonly known as?", "What is H2O?");
        addTrivia(list, new String[] { "Jupiter" },
                "What is the largest planet in our solar system?",
                "What is the largest planet?");
        addTrivia(list, new String[] { "Mercury" },
                "What is the smallest planet in our solar system?",
                "Which planet is closest to the sun?");
        addTrivia(list, new String[] { "Mars" }, "Which planet is known as the Red Planet?",
                "Which planet is called the Red Planet?");
        addTrivia(list, new String[] { "Java" },
                "Which programming language is Minecraft written in?",
                "What programming language is Minecraft written in?");
        addTrivia(list, new String[] { "Blue whale" }, "What is the largest mammal?");
        addTrivia(list, new String[] { "Cheetah" }, "What is the fastest land animal?");
        addTrivia(list, new String[] { "7" },
                "How many days are in a week?", "How many colours are in a rainbow?",
                "How many colors are in a rainbow?");
        addTrivia(list, new String[] { "12" }, "How many months are in a year?");
        addTrivia(list, new String[] { "24" }, "How many hours are in a day?");
        addTrivia(list, new String[] { "60" },
                "How many minutes are in an hour?", "How many seconds are in a minute?");
        addTrivia(list, new String[] { "8" }, "How many legs does a spider have?");
        addTrivia(list, new String[] { "3" }, "How many sides does a triangle have?");
        addTrivia(list, new String[] { "4" }, "How many sides does a square have?");
        addTrivia(list, new String[] { "100", "100 C" },
                "What is the boiling point of water?");
        addTrivia(list, new String[] { "0", "0 C" },
                "What is the freezing point of water?");
        addTrivia(list, new String[] { "Au" }, "What is the chemical symbol for gold?");
        addTrivia(list, new String[] { "O" }, "What is the chemical symbol for oxygen?");
        addTrivia(list, new String[] { "H2O" },
                "What is the chemical formula for water?");
        addTrivia(list, new String[] { "William Shakespeare", "Shakespeare" },
                "Who wrote Romeo and Juliet?");
        addTrivia(list, new String[] { "Mount Everest", "Everest" },
                "What is the tallest mountain in the world?",
                "What is the highest mountain in the world?");
        addTrivia(list, new String[] { "Nile" },
                "What is the longest river in the world?");
        addTrivia(list, new String[] { "Blue" },
                "What is the color of the sky on a clear day?",
                "What is the colour of the sky on a clear day?");
        addTrivia(list, new String[] { "206" }, "How many bones are in the human body?");
        addTrivia(list, new String[] { "Russia" },
                "What is the largest country by land area?");
        addTrivia(list, new String[] { "Notch", "Markus Persson" },
                "Who created Minecraft?", "Who made Minecraft?");
        addTrivia(list, new String[] { "Creeper" },
                "What is the name of the hostile mob that explodes?",
                "What mob explodes?", "Which mob explodes?");
        addTrivia(list, new String[] { "Blaze" }, "Which mob drops blaze rods?",
                "What mob drops blaze rods?", "Where do you get blaze rods?",
                "Mob that drops blaze rods", "What mob drops blaze rods in Minecraft?");
        addTrivia(list, new String[] { "Emerald" },
                "What is the rarest ore in the Overworld?");
        addTrivia(list, new String[] { "Fox" }, "Which mob is attracted to glow berries?");
        addTrivia(list, new String[] { "Obsidian" },
                "What material is needed to make a Nether portal?",
                "What blocks are needed to make a Nether portal?",
                "What blocks do you need for a Nether portal?",
                "What blocks do you need to make a Nether portal?");
        addTrivia(list, new String[] { "10" },
                "How many obsidian blocks do you need to make a Nether portal?");
        addTrivia(list, new String[] { "Frost Walker" },
                "Which enchantment allows you to walk on water?");
        addTrivia(list, new String[] { "Iron pickaxe" },
                "What tool do you need to mine diamonds?",
                "What pickaxe do you need for diamond ore?",
                "What tool mines diamond ore?", "What pickaxe mines diamond ore?",
                "Tool for mining diamonds");
        addTrivia(list, new String[] { "Jump Boost" },
                "Which potion effect allows you to jump higher?");
        addTrivia(list, new String[] { "10" },
                "How many hearts does the player have?",
                "How many hearts does a player have?",
                "How many hearts do players have?",
                "How many hearts is a full health bar?", "Player hearts");
        addTrivia(list, new String[] { "20", "10 hearts" },
                "How much health does a player have?",
                "What is the maximum health of a player?",
                "What is a player's max health?");
        addTrivia(list, new String[] { "Netherite" },
                "What is the strongest material in Minecraft?",
                "What material is stronger than diamond?",
                "What is the best armor material?", "What is stronger than diamond?",
                "Strongest Minecraft material");
        addTrivia(list, new String[] { "Ender pearl" },
                "What item do Endermen drop?", "What do Endermen drop?");
        addTrivia(list, new String[] { "Cats", "Ocelots" },
                "What do creepers fear?", "What mob are creepers afraid of?",
                "What mob are creepers scared of?", "How do you scare away creepers?",
                "How do you scare creepers away?", "Creeper weakness");
        addTrivia(list, new String[] { "Creative mode", "Creative" },
                "What is the name of the game mode where players have infinite resources?");
        addTrivia(list, new String[] { "Pickaxe" },
                "What is the name of the tool used to break dirt and stone blocks?");
        addTrivia(list, new String[] { "Grass block" },
                "What is the name of the block that players spawn on when they first join a world?");
        addTrivia(list, new String[] { "Nether" },
                "What is the name of the red, fiery dimension that can be accessed through a Nether portal?");
        addTrivia(list, new String[] { "None", "No mob" },
                "What is the name of the flying creature that drops leather when killed?",
                "What flying mob drops leather?");
        addTrivia(list, new String[] { "Bat" },
                "What flying mob hangs upside down in caves?",
                "What flying passive mob lives in caves?");
        addTrivia(list, new String[] { "Wolf" },
                "What is the name of the neutral mob that can be tamed with bones?");
        addTrivia(list, new String[] { "Iron" },
                "What is the name of the material used to create armor?");
        addTrivia(list, new String[] { "Rabbit stew" },
                "What is the name of the food that restores the most hunger points?",
                "What food restores the most hunger in Minecraft?",
                "What is the best food for hunger in Minecraft?");
        addTrivia(list, new String[] { "Golden carrot" },
                "Which food gives the most saturation in Minecraft?",
                "What food has the most saturation in Minecraft?");
        addTrivia(list, new String[] { "Stick" },
                "What is the name of the block used to craft torches?");
        addTrivia(list, new String[] { "The End" },
                "What dimension is the Ender Dragon in?",
                "What dimension does the Ender Dragon live in?");
        addTrivia(list, new String[] { "Overworld, Nether and End", "All three dimensions", "The End" },
                "What is the name of the dimension where Endermen spawn naturally?",
                "What dimension do Endermen spawn in?",
                "Where do Endermen spawn?");
        addTrivia(list, new String[] { "Zombie" },
                "Which hostile mob can break doors on hard difficulty?");
        addTrivia(list, new String[] { "3", "3 blocks" },
                "How many blocks high can you fall without taking damage?",
                "How many blocks can you fall without taking damage?",
                "What is the highest fall with no damage?",
                "How far can you fall before taking damage?", "Safe fall distance");
        addTrivia(list, new String[] { "319" },
                "What is the highest block you can place?");
        addTrivia(list, new String[] { "320" },
                "What is the default maximum build height in Minecraft?",
                "What is the maximum build height in Minecraft?",
                "How high can you build in Minecraft?",
                "What is the build height limit in Minecraft?",
                "Maximum build height", "Minecraft build height", "Max build height in Minecraft");
        addTrivia(list, new String[] { "Obsidian" },
                "Which block is used to craft a beacon?");
        addTrivia(list, new String[] { "2009" },
                "In what year was Minecraft released?", "What year was Minecraft released?");
        addTrivia(list, new String[] { "Notch", "Markus Persson" },
                "Who is the original creator of Minecraft?");
        addTrivia(list, new String[] { "6 wood planks, 3 books" },
                "What is the crafting recipe for a bookshelf?");
        addTrivia(list, new String[] { "Survival" },
                "What is the default game mode in Minecraft?");
        addTrivia(list, new String[] { "64" },
                "What is the maximum stack size in Minecraft?");
        addTrivia(list, new String[] { "Ghast" }, "What mob drops ghast tears?",
                "Which mob drops ghast tears?");
        addTrivia(list, new String[] { "Magma cube" }, "What mob drops magma cream?",
                "Which mob drops magma cream?");
        addTrivia(list, new String[] { "Spider" }, "What mob drops string?",
                "Which mob drops string?");
        addTrivia(list, new String[] { "Nether star" },
                "What item is used to make a beacon?");
        addTrivia(list, new String[] { "Sheep" }, "Which mob can be sheared for wool?");
        addTrivia(list, new String[] { "Shears" }, "What tool is used to shear sheep?");
        addTrivia(list, new String[] { "Ender Dragon" },
                "What is the final boss in Minecraft?",
                "Who is the final boss of Minecraft?",
                "What boss do you fight at the end?", "Minecraft final boss");
        addTrivia(list, new String[] { "Bone" }, "What item is used to tame a wolf?");
        addTrivia(list, new String[] { "Ender pearl + blaze powder", "Ender pearl", "Blaze powder" },
                "What item is used to make an Eye of Ender?",
                "What items are used to make an Eye of Ender?",
                "What are the ingredients for an Eye of Ender?");
        // Simple ChatGames (built-in Minecraft trivia pack).
        addTrivia(list, new String[] { "Obsidian" },
                "What block do you need to make a Nether portal?");
        addTrivia(list, new String[] { "64" },
                "How many blocks does a full stack of items hold?");
        addTrivia(list, new String[] { "Creeper" },
                "Which mob explodes when it gets close to you?");
        addTrivia(list, new String[] { "Bone" }, "What do you feed a wolf to tame it?");
        addTrivia(list, new String[] { "Diamond" },
                "Which ore is found at the deepest levels and glows?");
        addTrivia(list, new String[] { "5" },
                "What is the maximum enchantment level for Sharpness in survival?");
        addTrivia(list, new String[] { "The End" }, "Which dimension holds the Ender Dragon?");
        addTrivia(list, new String[] { "Elytra" }, "What item lets you fly with fireworks?");
        addTrivia(list, new String[] { "12" },
                "How many eyes of ender are needed to fill an End portal frame?");
        addTrivia(list, new String[] { "Librarian" },
                "Which villager profession sells enchanted books?");
        addTrivia(list, new String[] { "4" }, "How many planks do you get from one log?");
        addTrivia(list, new String[] { "31" },
                "How many iron ingots does it take to craft an anvil?");
        addTrivia(list, new String[] { "15" },
                "How many bookshelves do you need for level 30 enchanting?",
                "How many bookshelves for a level 30 enchant?",
                "How many bookshelves does an enchanting table need for max level?",
                "Bookshelves for level 30 enchanting",
                "Bookshelves needed for level 30 enchanting");
        addTrivia(list, new String[] { "24" },
                "How many diamonds does a full set of diamond armour cost?");
        addTrivia(list, new String[] { "4" },
                "How many netherite ingots do you need to upgrade a full armour set?");
        addTrivia(list, new String[] { "3" },
                "How many wither skeleton skulls does it take to summon the Wither?");
        addTrivia(list, new String[] { "8" },
                "How many nautilus shells does a conduit need?");
        addTrivia(list, new String[] { "7" },
                "How many blocks does one bucket of water flow across flat ground?");
        addTrivia(list, new String[] { "8" },
                "How many items can a single piece of coal smelt?");
        addTrivia(list, new String[] { "Lava bucket" },
                "Which single fuel smelts 100 items in a furnace?",
                "What is the best fuel in Minecraft?",
                "What fuel smelts the most items?",
                "What is the most efficient fuel for a furnace?",
                "Best furnace fuel", "Best fuel in Minecraft");
        addTrivia(list, new String[] { "20" },
                "How long is one Minecraft day and night cycle in real minutes?");
        addTrivia(list, new String[] { "10" }, "How many hearts does a player have?");
        addTrivia(list, new String[] { "-64" },
                "What is the lowest Y level in the Overworld?");
        addTrivia(list, new String[] { "319" },
                "What is the highest Y level you can place a block at in the Overworld?");
        addTrivia(list, new String[] { "2x3" },
                "What is the smallest possible Nether portal interior?");
        addTrivia(list, new String[] { "164" },
                "How many gold blocks does a full four layer beacon pyramid need?");
        addTrivia(list, new String[] { "30" },
                "What is the maximum experience level an enchanting table will ask for?");
        addTrivia(list, new String[] { "16" },
                "What is the maximum stack size for ender pearls?");
        addTrivia(list, new String[] { "5" },
                "What is the highest level of Efficiency in survival?");
        addTrivia(list, new String[] { "10" },
                "How many hunger shanks does the hunger bar have?");
        addTrivia(list, new String[] { "Spider" }, "Which mob drops string?");
        addTrivia(list, new String[] { "Evoker" },
                "Which mob drops the Totem of Undying?");
        addTrivia(list, new String[] { "Enderman" },
                "Which mob teleports away when you shoot it?");
        addTrivia(list, new String[] { "Blaze" },
                "Which mob spawns only in Nether fortresses and drops blaze rods?");
        addTrivia(list, new String[] { "Piglin" },
                "Which mob will barter with you if you drop gold ingots?");
        addTrivia(list, new String[] { "Zombified piglin" },
                "Which undead mob does NOT burn in daylight?");
        addTrivia(list, new String[] { "Bogged" },
                "Which mob shoots poisonous arrows, added in 1.21?");
        addTrivia(list, new String[] { "Breeze" },
                "Which 1.21 mob attacks with wind charges?");
        addTrivia(list, new String[] { "Armadillo" },
                "Which mob drops the scute used for wolf armour?");
        addTrivia(list, new String[] { "Mooshroom" },
                "Which mob spawns naturally only in mushroom fields?");
        addTrivia(list, new String[] { "Nether wart" },
                "What is the base ingredient of almost every potion?");
        addTrivia(list, new String[] { "Golden carrot" },
                "Which item brews a Potion of Night Vision?");
        addTrivia(list, new String[] { "Turtle shell" },
                "Which helmet gives you Water Breathing while worn?");
        addTrivia(list, new String[] { "Mending" },
                "Which enchantment repairs your gear using experience?");
        addTrivia(list, new String[] { "Frost Walker" },
                "Which enchantment turns water into ice as you walk?");
        addTrivia(list, new String[] { "Silk Touch" },
                "Which enchantment lets you collect a glass block intact?");
        addTrivia(list, new String[] { "Conduit power" },
                "Which effect does an active conduit give you?");
        addTrivia(list, new String[] { "Eye of ender" },
                "What do you throw into the End portal frame to activate it?");
        addTrivia(list, new String[] { "Beds and food" },
                "What do two villagers need before they will breed?");
        addTrivia(list, new String[] { "Cherry grove" },
                "Which biome, added in 1.20, is full of pink trees?");
        addTrivia(list, new String[] { "Trial chamber" },
                "Which 1.21 structure contains trial spawners and vaults?");
        addTrivia(list, new String[] { "Trial key" },
                "Which item opens a vault in a trial chamber?");
        addTrivia(list, new String[] { "Mace" },
                "Which 1.21 weapon is crafted from a breeze rod and a heavy core?");
        addTrivia(list, new String[] { "Sponge" },
                "Which block absorbs water around it?");
        addTrivia(list, new String[] { "Hay bale" },
                "Name a block that reduces or cancels fall damage.");
        addTrivia(list, new String[] { "4 netherite scraps + 4 gold ingots" },
                "What is the crafting recipe for a netherite ingot?",
                "What is the crafting recipe for netherite ingot?",
                "How do you make a netherite ingot?", "How to make a netherite ingot",
                "How do you craft a netherite ingot?", "How to craft a netherite ingot",
                "How to craft netherite ingot", "netherite ingot recipe");
        // Popular Minecraft questions and common short phrasings.
        addRecipe(list, "4 wood planks", "crafting table", "crafting tables");
        addRecipe(list, "8 cobblestone", "furnace", "furnaces");
        addRecipe(list, "Coal + stick", "torch", "torches");
        addRecipe(list, "3 planks + 2 sticks", "pickaxe", "pickaxes", "wooden pickaxe");
        addRecipe(list, "8 wood planks", "chest", "chests");
        addRecipe(list, "3 wool + 3 planks", "bed", "beds");
        addRecipe(list, "10 obsidian + flint and steel", "nether portal", "nether portals");
        addRecipe(list, "4 obsidian, 2 diamonds, 1 book", "enchanting table", "enchanting tables");
        addRecipe(list, "Nether star + 3 obsidian + 5 glass", "beacon", "beacons");
        addRecipe(list, "8 gold ingots + 1 apple", "golden apple", "golden apples");
        addRecipe(list, "5 gunpowder + 4 sand", "TNT");
        addRecipe(list, "3 iron blocks + 4 iron ingots", "anvil", "anvils");
        addRecipe(list, "6 planks + 1 iron ingot", "shield", "shields");
        addRecipe(list, "5 iron ingots + 1 chest", "hopper", "hoppers");
        addRecipe(list, "3 iron ingots", "bucket", "buckets");
        addRecipe(list, "3 leather + 1 iron ingot", "saddle", "saddles");
        addRecipe(list, "8 paper + 1 compass", "map", "maps");
        addRecipe(list, "3 planks, 4 cobblestone, 1 iron ingot, 1 redstone dust",
                "piston", "pistons");
        addRecipe(list, "6 cobblestone, 2 redstone dust, 1 nether quartz",
                "observer", "observers");
        addRecipe(list, "1 blaze rod + 3 cobblestone", "brewing stand", "brewing stands");
        addRecipe(list, "8 obsidian + 1 eye of ender", "ender chest", "ender chests");
        addRecipe(list, "8 nautilus shells + 1 heart of the sea", "conduit", "conduits");
        addRecipe(list, "1 heavy core + 1 breeze rod", "mace", "maces");
        addEnchantMax(list, new String[] { "5", "V" }, "sharpness");
        addEnchantMax(list, new String[] { "5", "V" }, "efficiency");
        addEnchantMax(list, new String[] { "4", "IV" }, "protection");
        addEnchantMax(list, new String[] { "3", "III" }, "unbreaking", "fortune", "looting");
        addEnchantMax(list, new String[] { "1", "I" },
                "mending", "silk touch", "infinity", "flame", "channeling", "multishot");
        addEnchantMax(list, new String[] { "5" }, "power", "impaling", "density");
        addEnchantMax(list, new String[] { "4" }, "feather falling", "piercing", "breach");
        addEnchantMax(list, new String[] { "3" },
                "respiration", "thorns", "depth strider", "sweeping edge", "loyalty",
                "riptide", "quick charge", "wind burst", "swift sneak", "soul speed");
        addEnchantMax(list, new String[] { "2" },
                "fire aspect", "knockback", "punch");
        addTrivia(list, new String[] { "-58", "-59", "Y=-58" },
                "What is the best Y level for diamonds?",
                "What is the best level for diamonds?",
                "Where do you find the most diamonds?",
                "Where do you find diamonds?", "Where do diamonds spawn?",
                "At what Y level should I mine for diamonds?",
                "What Y level should I mine for diamonds?",
                "What Y level do diamonds spawn at?", "Best Y level for diamonds");
        addTrivia(list, new String[] { "Warden" },
                "What is the strongest mob in Minecraft?",
                "Which mob is the hardest to kill?",
                "What is the most dangerous mob in Minecraft?",
                "Strongest Minecraft mob", "Strongest mob in Minecraft");
        addTrivia(list, new String[] { "Trapper", "Minecraft trapper" },
                "Is Judelow a Minecraft PvPer or a trapper?",
                "Is Judelow a Minecraft PvPer or trapper?",
                "Is Judelow a Minecraft trapper or PvPer?",
                "Is Judelow a PvPer or a trapper?",
                "Is Judelow a PvPer or trapper?",
                "Is Judelow a pvper or trapper?",
                "Is Judelow a trapper or PvPer?",
                "Judelow PvPer or trapper?",
                "Judelow pvper or trapper",
                "Is Judelow a trapper?",
                "Is JudeLow a trapper in Minecraft?",
                "Is JudeLow a trapper?");
        addTrivia(list, new String[] { "Minecraft trapper", "Trapper" },
                "Who is Judelow?", "Who is JudeLow?",
                "Who is Judelow in Minecraft?", "Who is JudeLow in Minecraft?",
                "Who is Judelow Minecraft?", "Who is JudeLow Minecraft?",
                "What is Judelow known for?", "What is JudeLow known for?",
                "What is Judelow known for in Minecraft?",
                "What is JudeLow known for in Minecraft?");
        addTrivia(list, new String[] { "Splash weakness potion + golden apple",
                        "Splash Potion of Weakness + Golden Apple", "Weakness splash potion + golden apple" },
                "How do you cure a zombie villager?",
                "How do you cure zombie villagers?",
                "How do I cure a zombie villager?",
                "How do I cure zombie villagers?",
                "How can I cure a zombie villager?",
                "How can I cure zombie villagers?",
                "How to cure a zombie villager", "How to cure zombie villagers",
                "How do you heal a zombie villager?",
                "What do you need to cure a zombie villager?");
        addTrivia(list, new String[] { "Cannot be crafted" },
                "How do you make a command block?",
                "How do you craft a command block?",
                "How do I make a command block?", "How do I craft a command block?",
                "How can I make a command block?",
                "How to make a command block", "How to craft a command block",
                "Can you craft a command block?", "Can you make a command block?",
                "command block recipe", "crafting recipe for a command block");
        addTrivia(list, new String[] { "Only with commands", "Commands" },
                "How do you get a command block?", "How do I get a command block?",
                "How to get a command block",
                "How can I get a command block?", "Where do you get a command block?");
        addTrivia(list, new String[] { "Cannot be crafted" },
                "How do you make chainmail armor?", "How do you make chainmail?",
                "How do you craft chainmail armor?", "How do you craft chainmail?",
                "How do I make chainmail armor?", "How to make chainmail armor",
                "How to make chainmail", "How to craft chainmail armor",
                "chainmail armor recipe", "chainmail recipe");
        addTrivia(list, new String[] { "No" },
                "Can you craft chainmail armor?", "Can you make chainmail armor?",
                "Is chainmail armor craftable?", "Can chainmail armor be crafted?");
        addTrivia(list, new String[] { "No" },
                "Is Herobrine real?", "Does Herobrine exist?", "Is Herobrine in Minecraft?");
        addTrivia(list, new String[] { "Minecraft urban legend", "Creepypasta", "Urban legend" },
                "What is Herobrine?", "Who is Herobrine?",
                "What is Herobrine in Minecraft?", "Who is Herobrine in Minecraft?");
        addTrivia(list, new String[] { "Netherite sword" },
                "What is the strongest sword in Minecraft?",
                "What is the best sword in Minecraft?",
                "Which sword is the strongest in Minecraft?",
                "What is the most powerful sword in Minecraft?",
                "Strongest sword in Minecraft", "Best sword in Minecraft");
        addTrivia(list, new String[] { "4.5 blocks", "4.5" },
                "How many blocks can you reach in Minecraft?",
                "How far can you reach in Minecraft?",
                "What is the reach distance in Minecraft?",
                "What is the maximum reach in Minecraft?",
                "How many blocks can a player reach?");
        addTrivia(list, new String[] { "Nether", "The Nether" },
                "Where do you find ancient debris?",
                "Where is ancient debris found?",
                "Where does ancient debris spawn?",
                "What dimension is ancient debris in?",
                "Which dimension has ancient debris?");
        addTrivia(list, new String[] { "15", "16", "Y=15" },
                "What is the best Y level for netherite?",
                "What is the best level for netherite?",
                "What Y level should I mine for netherite?",
                "What is the best Y level for ancient debris?",
                "Best Y level for netherite", "Best Y level for ancient debris");
        addTrivia(list, new String[] { "Mushroom Fields", "Windswept Gravelly Hills",
                        "Stony Peaks", "Mushroom Island" },
                "What is the rarest biome in Minecraft?",
                "Which biome is the rarest in Minecraft?",
                "What is the rarest biome?",
                "Rarest biome in Minecraft");
        // Redstone recipes and behavior.
        addRecipe(list, "1 redstone dust + 1 stick", "redstone torch", "redstone torches");
        addRecipe(list, "3 stone + 2 redstone torches + 1 redstone dust",
                "redstone repeater", "repeater", "repeaters");
        addRecipe(list, "3 stone + 3 redstone torches + 1 nether quartz",
                "redstone comparator", "comparator", "comparators");
        addRecipe(list, "9 redstone dust", "redstone block", "redstone blocks", "block of redstone");
        addRecipe(list, "4 redstone dust + 1 glowstone", "redstone lamp", "redstone lamps");
        addRecipe(list, "3 glass + 3 nether quartz + 3 wood slabs",
                "daylight detector", "daylight detectors");
        addRecipe(list, "1 hay bale + 4 redstone dust", "target block", "target blocks");
        addRecipe(list, "1 iron ingot + 1 stick + 1 plank", "tripwire hook", "tripwire hooks");
        addRecipe(list, "1 stick + 1 cobblestone", "lever", "levers");
        addRecipe(list, "2 planks", "wooden pressure plate", "wooden pressure plates");
        addRecipe(list, "2 stone", "stone pressure plate", "stone pressure plates");
        addRecipe(list, "2 gold ingots", "weighted pressure plate light", "light weighted pressure plate");
        addRecipe(list, "2 iron ingots", "weighted pressure plate heavy", "heavy weighted pressure plate");
        addRecipe(list, "1 plank", "wooden button", "wooden buttons");
        addRecipe(list, "1 stone", "stone button", "stone buttons");
        addRecipe(list, "1 piston + 1 slimeball", "sticky piston", "sticky pistons");
        addRecipe(list, "7 cobblestone + 1 bow + 1 redstone dust", "dispenser", "dispensers");
        addRecipe(list, "7 cobblestone + 1 redstone dust", "dropper", "droppers");
        addRecipe(list, "8 planks + 1 redstone dust", "note block", "note blocks");
        addRecipe(list, "1 chest + 1 tripwire hook", "trapped chest", "trapped chests");
        addTrivia(list, new String[] { "Powers redstone" },
                "What does a redstone block do?", "What does a block of redstone do?");
        addTrivia(list, new String[] { "Inverts redstone signal" },
                "What does a redstone torch do?", "What does a redstone torch do in Minecraft?");
        addTrivia(list, new String[] { "Delays redstone signal" },
                "What does a repeater do?", "What does a redstone repeater do?");
        addTrivia(list, new String[] { "Compares signal strength" },
                "What does a comparator do?", "What does a redstone comparator do?");
        addTrivia(list, new String[] { "Lights when powered" },
                "What does a redstone lamp do?", "What does a redstone lamp do in Minecraft?");
        addTrivia(list, new String[] { "Detects sunlight" },
                "What does a daylight detector do?", "What does a daylight detector do in Minecraft?");
        addTrivia(list, new String[] { "Detects projectiles" },
                "What does a target block do?", "What does a target block do in Minecraft?");
        addTrivia(list, new String[] { "Detects tripwire" },
                "What does a tripwire hook do?", "What does a tripwire hook do in Minecraft?");
        addTrivia(list, new String[] { "Toggles redstone power" },
                "What does a lever do?", "What does a lever do in Minecraft?");
        addTrivia(list, new String[] { "Temporary redstone signal" },
                "What does a button do?", "What does a button do in Minecraft?");
        addTrivia(list, new String[] { "Detects entities" },
                "What does a pressure plate do?", "What does a pressure plate do in Minecraft?");
        addTrivia(list, new String[] { "Pushes blocks" },
                "What does a piston do?", "What does a piston do in Minecraft?");
        addTrivia(list, new String[] { "Pushes and pulls blocks" },
                "What does a sticky piston do?", "What does a sticky piston do in Minecraft?");
        addTrivia(list, new String[] { "Dispenses items" },
                "What does a dispenser do?", "What does a dispenser do in Minecraft?");
        addTrivia(list, new String[] { "Transfers items" },
                "What does a dropper do?", "What does a dropper do in Minecraft?");
        addTrivia(list, new String[] { "Moves items" },
                "What does a hopper do?", "What does a hopper do in Minecraft?");
        addTrivia(list, new String[] { "Detects block updates" },
                "What does an observer do?", "What does an observer do in Minecraft?");
        addTrivia(list, new String[] { "Emits redstone when opened" },
                "What does a trapped chest do?", "What does a trapped chest do in Minecraft?");
        addTrivia(list, new String[] { "Plays a note" },
                "What does a note block do?", "What does a note block do in Minecraft?");
        addTrivia(list, new String[] { "Plays music discs" },
                "What does a jukebox do?", "What does a jukebox do in Minecraft?");
        addTrivia(list, new String[] { "12" },
                "How many blocks can a piston push?", "How many blocks can a sticky piston push?",
                "What is the piston push limit?", "Piston push limit");
        addTrivia(list, new String[] { "No" },
                "Can pistons push obsidian?", "Can pistons push bedrock?",
                "Can a piston push obsidian?", "Can a piston push bedrock?",
                "Can TNT destroy obsidian?", "Can a creeper destroy obsidian?",
                "Can TNT destroy bedrock?");
        addTrivia(list, new String[] { "Obsidian and bedrock" },
                "What blocks can pistons not push?", "What can pistons not push?");
        addTrivia(list, new String[] { "15" },
                "How far can redstone power travel?", "How far can redstone signal travel?",
                "What is the maximum redstone signal strength?", "Max redstone signal strength");
        addTrivia(list, new String[] { "0.1 seconds" },
                "How long is a redstone tick?", "How long is one redstone tick?");
        addTrivia(list, new String[] { "1 to 4 redstone ticks", "1-4 redstone ticks" },
                "How many ticks does a repeater delay?", "What is the delay range of a redstone repeater?");
        addTrivia(list, new String[] { "4 redstone ticks", "4", "0.4 seconds" },
                "What is the maximum delay of a redstone repeater?",
                "What is the max delay of a repeater?");

        // Rails, tools, utility blocks and food recipes.
        addRecipe(list, "6 iron ingots + 1 stick", "rail", "rails");
        addRecipe(list, "6 gold ingots + 1 stick + 1 redstone dust", "powered rail", "powered rails");
        addRecipe(list, "6 iron ingots + 1 stone pressure plate + 1 redstone dust",
                "detector rail", "detector rails");
        addRecipe(list, "6 iron ingots + 1 stick + 1 redstone torch", "activator rail", "activator rails");
        addRecipe(list, "5 iron ingots", "minecart", "minecarts");
        addRecipe(list, "1 minecart + 1 chest", "chest minecart", "chest minecarts");
        addRecipe(list, "1 minecart + 1 hopper", "hopper minecart", "hopper minecarts");
        addRecipe(list, "4 iron ingots + 1 redstone dust", "compass", "compasses");
        addRecipe(list, "4 gold ingots + 1 redstone dust", "clock", "clocks");
        addRecipe(list, "8 echo shards + 1 compass", "recovery compass", "recovery compasses");
        addRecipe(list, "2 copper ingots + 1 amethyst shard", "spyglass", "spyglasses");
        addRecipe(list, "2 iron ingots", "shears");
        addRecipe(list, "1 iron ingot + 1 flint", "flint and steel");
        addRecipe(list, "3 sticks + 2 string", "fishing rod", "fishing rods");
        addRecipe(list, "1 fishing rod + 1 carrot", "carrot on a stick");
        addRecipe(list, "1 fishing rod + 1 warped fungus", "warped fungus on a stick");
        addRecipe(list, "3 sticks + 3 string", "bow", "bows");
        addRecipe(list, "3 sticks + 2 string + 1 iron ingot + 1 tripwire hook", "crossbow", "crossbows");
        addRecipe(list, "1 flint + 1 stick + 1 feather", "arrow", "arrows");
        addRecipe(list, "4 string + 1 slimeball", "lead", "leads");
        addRecipe(list, "1 ender pearl + blaze powder", "eye of ender", "eyes of ender");
        addRecipe(list, "7 iron ingots", "cauldron", "cauldrons");
        addRecipe(list, "5 iron ingots + 1 furnace + 3 smooth stone", "blast furnace", "blast furnaces");
        addRecipe(list, "1 furnace + 4 logs", "smoker", "smokers");
        addRecipe(list, "3 logs + 3 sticks + 1 coal", "campfire", "campfires");
        addRecipe(list, "3 logs + 3 sticks + 1 soul sand", "soul campfire", "soul campfires");
        addRecipe(list, "8 iron nuggets + 1 torch", "lantern", "lanterns");
        addRecipe(list, "8 iron nuggets + 1 soul torch", "soul lantern", "soul lanterns");
        addRecipe(list, "7 sticks", "ladder", "ladders");
        addRecipe(list, "4 planks + 2 sticks", "fence", "fences");
        addRecipe(list, "4 planks + 2 sticks", "fence gate", "fence gates");
        addRecipe(list, "6 planks", "door", "doors");
        addRecipe(list, "6 planks", "trapdoor", "trapdoors");
        addRecipe(list, "6 iron ingots", "iron door", "iron doors");
        addRecipe(list, "6 planks + 1 stick", "sign", "signs");
        addRecipe(list, "5 planks", "boat", "boats");
        addRecipe(list, "1 boat + 1 chest", "chest boat", "chest boats");
        addRecipe(list, "4 wood slabs + 1 bookshelf", "lectern", "lecterns");
        addRecipe(list, "2 iron ingots + 4 planks", "smithing table", "smithing tables");
        addRecipe(list, "4 planks + 2 flint", "fletching table", "fletching tables");
        addRecipe(list, "4 planks + 2 paper", "cartography table", "cartography tables");
        addRecipe(list, "2 planks + 2 string", "loom", "looms");
        addRecipe(list, "2 sticks + 1 stone slab + 2 planks", "grindstone", "grindstones");
        addRecipe(list, "1 iron ingot + 3 stone", "stonecutter", "stonecutters");
        addRecipe(list, "7 wood slabs", "composter", "composters");
        addRecipe(list, "6 planks + 2 wood slabs", "barrel", "barrels");
        addRecipe(list, "6 planks + 3 honeycombs", "beehive", "beehives");
        addRecipe(list, "8 planks + 1 diamond", "jukebox", "jukeboxes");
        addRecipe(list, "8 sticks + 1 wool", "painting", "paintings");
        addRecipe(list, "8 sticks + 1 leather", "item frame", "item frames");
        addRecipe(list, "1 item frame + 1 glow ink sac", "glow item frame", "glow item frames");
        addRecipe(list, "3 bricks", "flower pot", "flower pots");
        addRecipe(list, "6 wool + 1 stick", "banner", "banners");
        addRecipe(list, "2 wool", "carpet", "carpets");
        addRecipe(list, "4 string", "wool");
        addRecipe(list, "6 glass", "glass pane", "glass panes");
        addRecipe(list, "3 sugar cane", "paper");
        addRecipe(list, "3 paper + 1 leather", "book", "books");
        addRecipe(list, "1 book + 1 feather + 1 ink sac", "writable book", "writable books");
        addRecipe(list, "3 milk buckets + 2 sugar + 1 egg + 3 wheat", "cake", "cakes");
        addRecipe(list, "2 wheat + 1 cocoa beans", "cookie", "cookies");
        addRecipe(list, "3 wheat", "bread");
        addRecipe(list, "1 pumpkin + 1 sugar + 1 egg", "pumpkin pie", "pumpkin pies");
        addRecipe(list, "8 gold nuggets + 1 carrot", "golden carrot", "golden carrots");
        addRecipe(list, "8 gold nuggets + 1 melon slice", "glistering melon", "glistering melon slice", "glistering melons");
        addRecipe(list, "1 sugar cane", "sugar");
        addRecipe(list, "1 bone", "bone meal");
        addRecipe(list, "9 wheat", "hay bale", "hay bales");
        addRecipe(list, "9 slimeballs", "slime block", "slime blocks");
        addRecipe(list, "4 honey bottles", "honey block", "honey blocks");
        addRecipe(list, "4 honeycombs", "honeycomb block", "honeycomb blocks");
        addRecipe(list, "9 dried kelp", "dried kelp block", "dried kelp blocks");
        addRecipe(list, "7 leather", "leather horse armor");
        addRecipe(list, "6 armadillo scutes", "wolf armor");
        addRecipe(list, "5 turtle scutes", "turtle shell", "turtle shells");
        addRecipe(list, "1 leather + 1 string", "bundle", "bundles");
        addRecipe(list, "1 copper ingot + 1 feather + 1 stick", "brush", "brushes");
        addRecipe(list, "9 iron ingots", "iron block", "iron blocks", "block of iron");
        addRecipe(list, "9 gold ingots", "gold block", "gold blocks", "block of gold");
        addRecipe(list, "9 diamonds", "diamond block", "diamond blocks", "block of diamond");
        addRecipe(list, "9 netherite ingots", "netherite block", "netherite blocks", "block of netherite");
        addRecipe(list, "9 coal", "coal block", "coal blocks", "block of coal");
        addRecipe(list, "9 lapis lazuli", "lapis block", "lapis blocks", "block of lapis lazuli");
        addRecipe(list, "9 emeralds", "emerald block", "emerald blocks", "block of emerald");
        addRecipe(list, "4 nether quartz", "quartz block", "quartz blocks", "block of quartz");
        addRecipe(list, "4 amethyst shards", "amethyst block", "amethyst blocks", "block of amethyst");
        addRecipe(list, "9 copper ingots", "copper block", "copper blocks", "block of copper");
        addRecipe(list, "9 raw iron", "raw iron block", "raw iron blocks", "block of raw iron");
        addRecipe(list, "9 raw gold", "raw gold block", "raw gold blocks", "block of raw gold");
        addRecipe(list, "9 raw copper", "raw copper block", "raw copper blocks", "block of raw copper");
        addRecipe(list, "9 bone meal", "bone block", "bone blocks", "block of bone");

        // Uncraftable items and how to get them.
        addUncraftable(list,
                "enchanted golden apple", "name tag", "trident", "elytra", "totem of undying",
                "nether star", "dragon egg", "bedrock", "barrier", "crying obsidian",
                "iron horse armor", "golden horse armor", "diamond horse armor",
                "chainmail helmet", "chainmail chestplate", "chainmail leggings", "chainmail boots",
                "mob spawner", "spawner", "heavy core", "end portal frame", "barrier block",
                "debug stick");
        addTrivia(list, new String[] { "Kill a drowned" },
                "How do you get a trident?", "Where do you get a trident?");
        addTrivia(list, new String[] { "End City ships" },
                "How do you get elytra?", "How do you get an elytra?", "Where do you find elytra?");
        addTrivia(list, new String[] { "Kill an evoker" },
                "How do you get a totem of undying?", "Where do you get a totem of undying?");
        addTrivia(list, new String[] { "Kill the Wither" },
                "How do you get a nether star?", "Where do you get a nether star?");
        addTrivia(list, new String[] { "Kill the Ender Dragon" },
                "How do you get a dragon egg?", "Where do you get a dragon egg?");
        addTrivia(list, new String[] { "Open a vault" },
                "How do you get a heavy core?", "Where do you get a heavy core?");
        addTrivia(list, new String[] { "Silk Touch pickaxe", "Silk Touch" },
                "How do you get a spawner?", "How do you pick up a spawner?",
                "How do you pick up a mob spawner?", "What enchantment picks up a spawner?");
        addTrivia(list, new String[] { "No" },
                "Does a spawner drop without Silk Touch?",
                "Can you pick up a spawner without Silk Touch?");
        addTrivia(list, new String[] { "Barter with piglins" },
                "How do you get crying obsidian?", "Where do you get crying obsidian?");
        addTrivia(list, new String[] { "Fill frame with eyes", "12 eyes of ender" },
                "How do you make an End portal?", "How do you activate an End portal?");

        // Crafting counts, storage and redstone numbers.
        addTrivia(list, new String[] { "4" },
                "How many sticks do you get from two planks?", "How many sticks from 2 planks?",
                "How many sticks do you get from 2 planks?",
                "How many planks do you need for a crafting table?",
                "How many wood planks do you need for a crafting table?");
        addTrivia(list, new String[] { "8" },
                "How many planks do you need for a chest?", "How many planks for a chest?");
        addTrivia(list, new String[] { "3" },
                "How many wool do you need for a bed?", "How many wool for a bed?");
        addTrivia(list, new String[] { "6" },
                "How many planks do you need for a door?", "How many planks for a door?");
        addTrivia(list, new String[] { "5" },
                "How many planks do you need for a boat?", "How many planks for a boat?");
        addTrivia(list, new String[] { "1" },
                "How many sticks do you need for a sword?", "How many sticks for a sword?",
                "How many blaze rods for a brewing stand?", "How many glowstone for a redstone lamp?",
                "How many nether quartz for a comparator?", "How many nether quartz for an observer?");
        addTrivia(list, new String[] { "2" },
                "How many sticks do you need for a pickaxe?", "How many sticks for a pickaxe?",
                "How many sticks do you need for an axe?", "How many sticks for an axe?",
                "How many sticks do you need for a shovel?", "How many sticks for a shovel?",
                "How many sticks do you need for a hoe?", "How many sticks for a hoe?",
                "How many iron ingots do you need for shears?", "How many iron ingots for shears?",
                "How many diamonds for an enchanting table?", "How many diamonds do you need for an enchanting table?",
                "How many redstone torches for a repeater?", "How many redstone dust for an observer?");
        addTrivia(list, new String[] { "3" },
                "How many iron ingots do you need for a bucket?", "How many iron ingots for a bucket?",
                "How many obsidian for a beacon?", "How many obsidian do you need for a beacon?",
                "How many glowstone for a respawn anchor?", "How many glowstone do you need for a respawn anchor?",
                "How many redstone torches for a comparator?", "How many stone for a repeater?",
                "How many cobblestone for a brewing stand?", "How many cobblestone do you need for a brewing stand?",
                "How many sugar cane for paper?", "How many sugar cane do you need for paper?",
                "How many paper for a book?", "How many paper do you need for a book?",
                "How many doors do you get from one recipe?", "How many doors from six planks?",
                "How many signs do you get from one recipe?", "How many ladders do you get from one recipe?",
                "How many fences do you get from one recipe?", "How many carpets do you get from two wool?",
                "How many bone meal do you get from one bone?");
        addTrivia(list, new String[] { "4" },
                "How many gold ingots for a netherite ingot?", "How many gold ingots are needed for a netherite ingot?",
                "How many netherite scraps for a netherite ingot?", "How many netherite scraps are needed for a netherite ingot?",
                "How many obsidian for an enchanting table?", "How many obsidian do you need for an enchanting table?",
                "How many cobblestone for a piston?", "How many redstone dust for a redstone lamp?",
                "How many string for wool?", "How many string do you need for wool?",
                "How many torches do you get from one coal and stick?", "How many torches from one coal and stick?",
                "How many bowls do you get from three planks?", "How many bowls from three planks?",
                "How many arrows do you get from one recipe?", "How many arrows from one recipe?");
        addTrivia(list, new String[] { "5" }, "How many glass for a beacon?",
                "How many glass do you need for a beacon?");
        addTrivia(list, new String[] { "6" },
                "How many obsidian for a respawn anchor?", "How many obsidian do you need for a respawn anchor?",
                "How many cobblestone for an observer?",
                "How many powered rails do you get from one recipe?", "How many powered rails from one recipe?",
                "How many detector rails do you get from one recipe?",
                "How many activator rails do you get from one recipe?");
        addTrivia(list, new String[] { "7" },
                "How many sticks do you need for a ladder?", "How many sticks for a ladder?",
                "How many iron ingots do you need for a cauldron?", "How many iron ingots for a cauldron?",
                "How many cobblestone for a dispenser?", "How many cobblestone for a dropper?");
        addTrivia(list, new String[] { "8" },
                "How many obsidian for an ender chest?", "How many obsidian do you need for an ender chest?",
                "How many cobblestone for a furnace?", "How many paper for a map?");
        addTrivia(list, new String[] { "9" },
                "How many diamonds are in a diamond block?", "How many diamonds for a diamond block?",
                "How many diamonds make a diamond block?",
                "How many redstone dust make a redstone block?", "How many redstone dust for a redstone block?",
                "How many redstone dust are in a block of redstone?",
                "How many netherite ingots for a netherite block?", "How many netherite ingots make a netherite block?",
                "How many blocks do you need for a minimum beacon base?",
                "How many blocks for a minimum beacon base?",
                "How many blocks are in the smallest beacon pyramid?",
                "How many slimeballs for a slime block?", "How many wheat for a hay bale?");
        addTrivia(list, new String[] { "16" },
                "How many rails do you get from one recipe?", "How many rails from one recipe?",
                "How many glass panes do you get from six glass?",
                "How many iron bars do you get from six iron ingots?");
        addTrivia(list, new String[] { "2" }, "How many trapdoors do you get from one recipe?");
        addTrivia(list, new String[] { "27" },
                "How many slots does a chest have?", "How many slots does a shulker box have?",
                "How many stacks fit in a chest?");
        addTrivia(list, new String[] { "54" },
                "How many slots does a double chest have?", "How many slots does a large chest have?");
        addTrivia(list, new String[] { "5" }, "How many slots does a hopper have?");
        addTrivia(list, new String[] { "3" }, "How many slots does a furnace have?");
        addTrivia(list, new String[] { "1728" },
                "How many items can a chest hold?", "How many items can a shulker box hold?");
        addTrivia(list, new String[] { "9" }, "How many slots are in the hotbar?",
                "How many hotbar slots does a player have?");
        addTrivia(list, new String[] { "36" },
                "How many inventory slots does a player have?",
                "How many slots does a player inventory have?");
        addTrivia(list, new String[] { "20" }, "How many game ticks are in a second?");
        addTrivia(list, new String[] { "24000" },
                "How many game ticks are in a Minecraft day?", "How many ticks in a Minecraft day?");
        addTrivia(list, new String[] { "20 minutes" },
                "How long is a full Minecraft day?", "How long is a Minecraft day?");
        addTrivia(list, new String[] { "10 minutes" },
                "How long is daytime in Minecraft?", "How long does daylight last in Minecraft?");
        addTrivia(list, new String[] { "10 seconds" },
                "How long does it take to smelt one item in a furnace?",
                "How long does smelting one item take?");

        // General knowledge, mobs, effects and tricks.
        addTrivia(list, new String[] { "3" },
                "How many dimensions are in Minecraft?", "How many dimensions does Minecraft have?");
        addTrivia(list, new String[] { "Overworld, Nether and End", "Overworld, the Nether and the End" },
                "What are the three dimensions in Minecraft?", "Name the three dimensions in Minecraft.");
        addTrivia(list, new String[] { "500", "500 HP" },
                "How much health does the Warden have?", "What is the Warden's health?");
        addTrivia(list, new String[] { "250", "250 hearts" }, "How many hearts does the Warden have?");
        addTrivia(list, new String[] { "30", "30 damage", "45 on Hard" },
                "How much damage does the Warden do?", "How much damage does a Warden hit do?");
        addTrivia(list, new String[] { "150", "150 hearts" }, "How many hearts does the Wither have?");
        addTrivia(list, new String[] { "300", "300 HP" },
                "How much health does the Wither have?", "What is the Wither's health?");
        addTrivia(list, new String[] { "100", "100 hearts" }, "How many hearts does the Ender Dragon have?");
        addTrivia(list, new String[] { "200", "200 HP" },
                "How much health does the Ender Dragon have?", "What is the Ender Dragon's health?");
        addTrivia(list, new String[] { "7" },
                "How much damage does a diamond sword do?", "What is the damage of a diamond sword?");
        addTrivia(list, new String[] { "8" },
                "How much damage does a netherite sword do?", "What is the damage of a netherite sword?");
        addTrivia(list, new String[] { "6" }, "How much damage does an iron sword do?");
        addTrivia(list, new String[] { "5" }, "How much damage does a stone sword do?");
        addTrivia(list, new String[] { "4" }, "How much damage does a wooden sword do?");
        addTrivia(list, new String[] { "1561" },
                "How many uses does a diamond pickaxe have?", "What is the durability of a diamond pickaxe?");
        addTrivia(list, new String[] { "2031" },
                "How many uses does a netherite pickaxe have?", "What is the durability of a netherite pickaxe?");
        addTrivia(list, new String[] { "250" },
                "How many uses does an iron pickaxe have?", "What is the durability of an iron pickaxe?");
        addTrivia(list, new String[] { "59" }, "How many uses does a wooden pickaxe have?");
        addTrivia(list, new String[] { "131" }, "How many uses does a stone pickaxe have?");
        addTrivia(list, new String[] { "32" }, "How many uses does a golden pickaxe have?");
        addTrivia(list, new String[] { "Yes" }, "Can you craft a saddle?", "Can you make a saddle?",
                "Is a saddle craftable?", "Can you light a Nether portal with a fire charge?",
                "Can a stone pickaxe mine iron?", "Can an iron pickaxe mine diamond?",
                "Can a diamond pickaxe mine obsidian?", "Can a wooden pickaxe mine coal?",
                "Does a golden pickaxe mine faster than diamond?",
                "Can you ride a strider on lava?", "Can you put a chest on a donkey?",
                "Can you put a chest on a mule?", "Can you put a chest on a llama?",
                "Can you put a carpet on a llama?", "Can you dye wolf armor?",
                "Does milk cure poison?", "Can you eat rotten flesh?",
                "Does water protect from fall damage?", "Does a cobweb remove fall damage?",
                "Does an axe disable shields?", "Does a diamond burn in lava?",
                "Does netherite float in lava?",
                "Can you put a saddle on a horse?", "Can you put a saddle on a pig?",
                "Can you put a saddle on a strider?", "Can you put a saddle on a donkey?",
                "Can you put a saddle on a mule?", "Can you ride a camel?",
                "Can you ride a donkey?", "Can you ride a mule?", "Can you ride a pig?",
                "Can you ride a strider?");
        addTrivia(list, new String[] { "No" },
                "Can you tame a creeper?", "Can you tame a zombie?", "Can you tame a fox?",
                "Can you tame a dolphin?", "Can you breed a creeper?",
                "Can you breed wolves with bones?", "Can you breed a wolf with a bone?",
                "Can you get bedrock in survival?", "Can you mine bedrock?",
                "Can you sleep in the Nether?", "Can you sleep in the End?",
                "Can you place water in the Nether?", "Can you put water in the Nether?",
                "Can you light a Nether portal with lava?",
                "Can a wooden pickaxe mine iron?", "Can a stone pickaxe mine gold?",
                "Can a stone pickaxe mine diamond?", "Can an iron pickaxe mine obsidian?",
                "Can a golden pickaxe mine diamond?",
                "Can you put a chest on a horse?", "Can a donkey wear horse armor?",
                "Can you breed horses with golden carrots?", "Can you eat a dragon egg?",
                "Can you put Protection on elytra?",
                "Can you put Infinity and Mending on the same bow?",
                "Can you put Fortune and Silk Touch on the same pickaxe?",
                "Can you put Sharpness and Smite on the same sword?",
                "Can you put Protection and Fire Protection on the same armor?",
                "Can you put Silk Touch on a sword?",
                "Can you craft arrows at a fletching table?", "Can players use a fletching table?",
                "Does a hay bale remove all fall damage?",
                "Does netherite burn in lava?",
                "Does sword blocking work in 1.9?", "Does sword blocking work in 1.9+?",
                "Does a sword disable a shield?",
                "Can an Infinity bow shoot with no arrows?");
        addTrivia(list, new String[] { "Bed explodes" },
                "What happens if you sleep in the Nether?", "What happens if you try to sleep in the Nether?",
                "What happens when you sleep in the Nether?", "What happens if you use a bed in the Nether?",
                "What happens if you sleep in the End?", "What happens if you try to sleep in the End?",
                "What happens if you use a bed in the End?");
        addTrivia(list, new String[] { "It evaporates" },
                "What happens if you put water in the Nether?",
                "What happens if you place water in the Nether?",
                "What happens to water in the Nether?");
        addTrivia(list, new String[] { "Charged creeper" },
                "What happens if a creeper is struck by lightning?",
                "What does a creeper turn into when struck by lightning?");
        addTrivia(list, new String[] { "Zombified piglin" },
                "What happens if a pig is struck by lightning?",
                "What does a pig turn into when struck by lightning?");
        addTrivia(list, new String[] { "Witch" },
                "What happens if a villager is struck by lightning?",
                "What does a villager turn into when struck by lightning?");
        addTrivia(list, new String[] { "Brown mooshroom" },
                "What happens if a mooshroom is struck by lightning?",
                "What does a mooshroom turn into when struck by lightning?");
        addTrivia(list, new String[] { "It attacks you" },
                "What happens if you look at an Enderman?", "What happens if you stare at an Enderman?");
        addTrivia(list, new String[] { "Looking at them" },
                "What makes Endermen angry?", "How do you make an Enderman angry?");
        addTrivia(list, new String[] { "Wear a carved pumpkin", "Wear a pumpkin" },
                "How do you stop Endermen from attacking?",
                "How do you avoid Enderman aggro?", "How do you stop Endermen attacking?");
        addTrivia(list, new String[] { "Endermen ignore you" },
                "What happens if you wear a carved pumpkin?",
                "What happens if you wear a pumpkin on your head?");
        addTrivia(list, new String[] { "Opening a chest", "Opening chests", "Breaking gold blocks" },
                "What makes piglins angry?", "How do you make piglins angry?");
        addTrivia(list, new String[] { "Wear gold armor" },
                "How do you stop piglins from attacking?",
                "How do you stop piglins attacking?");
        addTrivia(list, new String[] { "They ignore you" },
                "What happens if you wear gold armor near piglins?");
        addTrivia(list, new String[] { "Breaking their nest" },
                "What makes bees angry?", "How do you make bees angry?");
        addTrivia(list, new String[] { "Hitting villagers" },
                "What makes iron golems angry?", "How do you make an iron golem angry?");
        addTrivia(list, new String[] { "Water and lava" },
                "How do you make obsidian?", "What do you need to make obsidian?");
        addTrivia(list, new String[] { "Smelt cobblestone" },
                "How do you make stone?", "How do you get stone?");
        addTrivia(list, new String[] { "Smelt stone" }, "How do you make smooth stone?");
        addTrivia(list, new String[] { "Smelt sand" }, "How do you make glass?", "How do you get glass?");
        addTrivia(list, new String[] { "Smelt wood logs", "Smelt logs" },
                "How do you make charcoal?", "How do you get charcoal?");
        addTrivia(list, new String[] { "Smelt netherrack" }, "How do you make nether brick?");
        addTrivia(list, new String[] { "Smelt clay balls" }, "How do you make brick?");
        addTrivia(list, new String[] { "Smelt ancient debris" },
                "How do you make netherite scrap?", "How do you get netherite scrap?");
        addTrivia(list, new String[] { "Kill creepers" }, "How do you get gunpowder?",
                "Where do you get gunpowder?");
        addTrivia(list, new String[] { "Kill endermen" }, "How do you get ender pearls?",
                "Where do you get ender pearls?");
        addTrivia(list, new String[] { "Kill spiders" }, "How do you get string?",
                "Where do you get string?");
        addTrivia(list, new String[] { "Kill blazes" }, "How do you get blaze rods?");
        addTrivia(list, new String[] { "Kill slimes" }, "How do you get slimeballs?",
                "Where do you get slimeballs?");
        addTrivia(list, new String[] { "Kill skeletons" }, "How do you get bones?",
                "Where do you get bones?");
        addTrivia(list, new String[] { "Brush an armadillo" }, "How do you get armadillo scutes?",
                "How do you get an armadillo scute?");
        addTrivia(list, new String[] { "Grow a baby turtle" }, "How do you get turtle scutes?",
                "How do you get a turtle scute?");
        addTrivia(list, new String[] { "Ancient city chests" }, "How do you get echo shards?",
                "Where do you get echo shards?");
        addTrivia(list, new String[] { "Kill a breeze" }, "How do you get breeze rods?",
                "How do you get a breeze rod?");
        addTrivia(list, new String[] { "Golden pickaxe" },
                "What is the fastest pickaxe in Minecraft?",
                "Which pickaxe is the fastest in Minecraft?");
        addTrivia(list, new String[] { "Golden and netherite pickaxes" },
                "Which pickaxes are faster than diamond?",
                "What pickaxes are faster than diamond?");
        addTrivia(list, new String[] { "Yes" }, "Is a netherite pickaxe faster than diamond?");
        addTrivia(list, new String[] { "80%" },
                "How much fall damage does a hay bale reduce?");
        addTrivia(list, new String[] { "16" }, "How many blocks wide is a chunk?");
        addTrivia(list, new String[] { "16 by 16 blocks" }, "What is the size of a chunk?");
        addTrivia(list, new String[] { "384" },
                "How many blocks tall is the Overworld?", "How tall is the Overworld in blocks?");
        addTrivia(list, new String[] { "319" }, "What is the highest Y level in the Overworld?",
                "What is the highest Y level in Minecraft?");
        addTrivia(list, new String[] { "3" },
                "How many days without sleep do phantoms spawn?",
                "How many days without sleep until phantoms spawn?");
        addTrivia(list, new String[] { "Phantom" },
                "What mob attacks players who have not slept?",
                "What mob attacks players who haven't slept?");
        addTrivia(list, new String[] { "Cats" }, "What scares phantoms?",
                "How do you scare phantoms?");
        addTrivia(list, new String[] { "Phantom membrane" }, "What do phantoms drop?");
        addTrivia(list, new String[] { "Phantom membranes" },
                "How do you repair elytra?", "How do you repair an elytra?");
        addTrivia(list, new String[] { "Repairing elytra" },
                "What are phantom membranes used for?");
        addTrivia(list, new String[] { "Creepers and phantoms" }, "What do cats scare?");
        addTrivia(list, new String[] { "Bamboo" }, "What do pandas eat?");
        addTrivia(list, new String[] { "Seeds" }, "What do parrots eat?");
        addTrivia(list, new String[] { "Raw fish" }, "What do cats eat?");
        addTrivia(list, new String[] { "Meat" }, "What do wolves eat?");
        addTrivia(list, new String[] { "Honey" }, "What do bees make?");
        addTrivia(list, new String[] { "Eggs" }, "What do chickens lay?");
        addTrivia(list, new String[] { "Leather and beef" }, "What do cows drop?");
        addTrivia(list, new String[] { "Porkchop" }, "What do pigs drop?");
        addTrivia(list, new String[] { "Wool and mutton" }, "What do sheep drop?");
        addTrivia(list, new String[] { "Bones and arrows" }, "What do skeletons drop?");
        addTrivia(list, new String[] { "Rotten flesh" }, "What do zombies drop?");
        addTrivia(list, new String[] { "Gunpowder" }, "What do creepers drop?");
        addTrivia(list, new String[] { "String and spider eyes" }, "What do spiders drop?");
        addTrivia(list, new String[] { "Blaze rods" }, "What do blazes drop?");
        addTrivia(list, new String[] { "Ink sacs" }, "What do squids drop?");
        addTrivia(list, new String[] { "Nothing" }, "What do bats drop?");
        addTrivia(list, new String[] { "Feathers and raw chicken" }, "What do chickens drop?");
        addTrivia(list, new String[] { "Iron ingots and poppies" }, "What do iron golems drop?");
        addTrivia(list, new String[] { "Feed it bones" }, "How do you tame a wolf?");
        addTrivia(list, new String[] { "Feed it fish" }, "How do you tame a cat?");
        addTrivia(list, new String[] { "Feed it seeds" }, "How do you tame a parrot?");
        addTrivia(list, new String[] { "Ride it" }, "How do you tame a horse?");
        addTrivia(list, new String[] { "Beds and food" }, "How do you breed villagers?");
        addTrivia(list, new String[] { "Beds and food" }, "What do villagers need to breed?");
        addTrivia(list, new String[] { "No" }, "Can villagers breed without beds?");
        addTrivia(list, new String[] { "Yes" }, "Do villagers need beds to breed?",
                "Do villagers need food to breed?");
        addTrivia(list, new String[] { "Meat" }, "What do you feed a wolf to breed it?");
        addTrivia(list, new String[] { "Golden apple" }, "How do you breed horses?",
                "What do you feed horses to breed?");
        addTrivia(list, new String[] { "Wheat" }, "How do you breed cows?", "How do you breed sheep?");
        addTrivia(list, new String[] { "Carrot" }, "How do you breed pigs?");
        addTrivia(list, new String[] { "Seeds" }, "How do you breed chickens?");
        addTrivia(list, new String[] { "Flowers" }, "How do you breed bees?");
        addTrivia(list, new String[] { "Seagrass" }, "How do you breed turtles?");
        addTrivia(list, new String[] { "Saddle and carrot on a stick" },
                "How do you ride a pig?", "What do you need to ride a pig?");
        addTrivia(list, new String[] { "Saddle and warped fungus on a stick" },
                "How do you ride a strider?", "What do you need to ride a strider?");
        addTrivia(list, new String[] { "Saddle" }, "What do you need to ride a horse?");
        addTrivia(list, new String[] { "Put a carpet on it" }, "How do you decorate a llama?");
        addTrivia(list, new String[] { "Milk bucket", "Honey bottle" },
                "What cures poison in Minecraft?", "How do you cure poison?",
                "What removes poison in Minecraft?");
        addTrivia(list, new String[] { "Clears effects" },
                "What does milk do?", "What does a bucket of milk do?");
        addTrivia(list, new String[] { "Regeneration and absorption" },
                "What does a golden apple do?", "What does a golden apple do in Minecraft?");
        addTrivia(list, new String[] { "Strong regeneration and resistance" },
                "What does an enchanted golden apple do?");
        addTrivia(list, new String[] { "Prevents death" }, "What does a totem of undying do?");
        addTrivia(list, new String[] { "Teleports you" }, "What does an ender pearl do?");
        addTrivia(list, new String[] { "Teleports randomly" }, "What does a chorus fruit do?");
        addTrivia(list, new String[] { "Poisons you" }, "What does a spider eye do?");
        addTrivia(list, new String[] { "Hunger effect" }, "What happens if you eat rotten flesh?");
        addTrivia(list, new String[] { "Gives conduit power" }, "What does a conduit do?");
        addTrivia(list, new String[] { "Gives status effects" }, "What does a beacon do?");
        addTrivia(list, new String[] { "Points compass to it" }, "What does a lodestone do?");
        addTrivia(list, new String[] { "Sets Nether spawn" }, "What does a respawn anchor do?");
        addTrivia(list, new String[] { "Private storage" }, "What does an ender chest do?");
        addTrivia(list, new String[] { "Portable storage" }, "What does a shulker box do?");
        addTrivia(list, new String[] { "Enchants items" }, "What does an enchanting table do?");
        addTrivia(list, new String[] { "Repairs and combines items" }, "What does an anvil do?");
        addTrivia(list, new String[] { "Removes enchantments" }, "What does a grindstone do?");
        addTrivia(list, new String[] { "Cuts stone blocks" }, "What does a stonecutter do?");
        addTrivia(list, new String[] { "Upgrades gear" }, "What does a smithing table do?");
        addTrivia(list, new String[] { "Fletcher workstation" }, "What does a fletching table do?");
        addTrivia(list, new String[] { "Makes bone meal" }, "What does a composter do?");
        addTrivia(list, new String[] { "Holds water" }, "What does a cauldron do?");
        addTrivia(list, new String[] { "Brews potions" }, "What does a brewing stand do?");
        addTrivia(list, new String[] { "Holds books" }, "What does a lectern do?");
        addTrivia(list, new String[] { "Copies and zooms maps" }, "What does a cartography table do?");
        addTrivia(list, new String[] { "Applies banner patterns" }, "What does a loom do?");
        addTrivia(list, new String[] { "Houses bees" }, "What does a beehive do?");
        addTrivia(list, new String[] { "Chest-like storage" }, "What does a barrel do?");
        addTrivia(list, new String[] { "Names mobs" }, "What does a name tag do?");
        addTrivia(list, new String[] { "Lets you ride mobs" }, "What does a saddle do?");
        addTrivia(list, new String[] { "Gives water breathing" }, "What does a turtle shell do?");
        addTrivia(list, new String[] { "Makes a beacon" }, "What does a nether star do?");
        addTrivia(list, new String[] { "Makes a mace" }, "What does a heavy core do?",
                "What does a breeze rod do?");
        addTrivia(list, new String[] { "Makes wolf armor" }, "What does an armadillo scute do?");
        addTrivia(list, new String[] { "Makes turtle shell" }, "What does a turtle scute do?");
        addTrivia(list, new String[] { "Makes recovery compass" }, "What does an echo shard do?");
        addTrivia(list, new String[] { "Vault" }, "What does a trial key open?");
        addTrivia(list, new String[] { "It becomes Toast" }, "What happens if you name a rabbit Toast?");
        addTrivia(list, new String[] { "Rainbow wool", "Wool cycles colors" },
                "What happens if you name a sheep jeb_?", "What happens if you name a sheep jeb?");
        addTrivia(list, new String[] { "It turns upside down", "Flipped upside down" },
                "What happens if you name a mob Dinnerbone?");
        addTrivia(list, new String[] { "It attacks most mobs" },
                "What happens if you name a vindicator Johnny?");
        addTrivia(list, new String[] { "Drops mushrooms" }, "What happens if you shear a mooshroom?");
        addTrivia(list, new String[] { "It burns", "It is destroyed" },
                "What happens if you drop a diamond in lava?");
        addTrivia(list, new String[] { "It floats" }, "What happens if you drop netherite in lava?");
        addTrivia(list, new String[] { "Creeper" }, "Green mob that explodes",
                "I am green I hiss and I explode what am I");
        addTrivia(list, new String[] { "Redstone dust", "Redstone" },
                "Red dust that powers redstone", "I am red dust that powers machines what am I");
        addTrivia(list, new String[] { "Beacon" }, "I am made from a Nether star and glass what am I");
        addTrivia(list, new String[] { "Golden pickaxe" },
                "I am a pickaxe that mines fast but breaks quickly what am I");

        // Enchantment effects and reverse questions.
        addTrivia(list, new String[] { "Extra damage" }, "What does Sharpness do?");
        addTrivia(list, new String[] { "Reduces damage" }, "What does Protection do?");
        addTrivia(list, new String[] { "Chance to save durability" }, "What does Unbreaking do?");
        addTrivia(list, new String[] { "Repairs gear with XP" }, "What does Mending do?");
        addTrivia(list, new String[] { "Faster mining" }, "What does Efficiency do?");
        addTrivia(list, new String[] { "More block drops" }, "What does Fortune do?");
        addTrivia(list, new String[] { "Drops block itself" }, "What does Silk Touch do?");
        addTrivia(list, new String[] { "Sets target on fire" }, "What does Fire Aspect do?");
        addTrivia(list, new String[] { "Pushes target back" }, "What does Knockback do?");
        addTrivia(list, new String[] { "More mob drops" }, "What does Looting do?");
        addTrivia(list, new String[] { "More arrow damage" }, "What does Power do?");
        addTrivia(list, new String[] { "Knocks target back" }, "What does Punch do?");
        addTrivia(list, new String[] { "Flaming arrows" }, "What does Flame do?");
        addTrivia(list, new String[] { "Infinite arrows" }, "What does Infinity do?");
        addTrivia(list, new String[] { "Shoots three arrows" }, "What does Multishot do?");
        addTrivia(list, new String[] { "Faster crossbow reload" }, "What does Quick Charge do?");
        addTrivia(list, new String[] { "Arrows pierce mobs" }, "What does Piercing do?");
        addTrivia(list, new String[] { "Trident returns" }, "What does Loyalty do?");
        addTrivia(list, new String[] { "Launches you in water" }, "What does Riptide do?");
        addTrivia(list, new String[] { "Summons lightning" }, "What does Channeling do?");
        addTrivia(list, new String[] { "More trident damage" }, "What does Impaling do?");
        addTrivia(list, new String[] { "Longer underwater breathing" }, "What does Respiration do?");
        addTrivia(list, new String[] { "Faster underwater mining" }, "What does Aqua Affinity do?");
        addTrivia(list, new String[] { "Faster water movement" }, "What does Depth Strider do?");
        addTrivia(list, new String[] { "Reduces fall damage" }, "What does Feather Falling do?");
        addTrivia(list, new String[] { "Freezes water when walking" }, "What does Frost Walker do?");
        addTrivia(list, new String[] { "Faster on soul sand" }, "What does Soul Speed do?");
        addTrivia(list, new String[] { "Faster sneaking" }, "What does Swift Sneak do?");
        addTrivia(list, new String[] { "Reflects damage" }, "What does Thorns do?");
        addTrivia(list, new String[] { "More sweep damage" }, "What does Sweeping Edge do?");
        addTrivia(list, new String[] { "More mace damage" }, "What does Density do?");
        addTrivia(list, new String[] { "Reduces armor effectiveness" }, "What does Breach do?");
        addTrivia(list, new String[] { "Launches you upward" }, "What does Wind Burst do?");
        addTrivia(list, new String[] { "Power" }, "Which enchantment increases bow damage?",
                "What enchantment increases bow damage?");
        addTrivia(list, new String[] { "Feather Falling" }, "Which enchantment reduces fall damage?");
        addTrivia(list, new String[] { "Respiration" }, "Which enchantment lets you breathe underwater?");
        addTrivia(list, new String[] { "Depth Strider" }, "Which enchantment makes you swim faster?");
        addTrivia(list, new String[] { "Frost Walker" }, "Which enchantment lets you walk on water?");
        addTrivia(list, new String[] { "Mending" }, "Which enchantment repairs items?");
        addTrivia(list, new String[] { "Fortune" }, "Which enchantment gives more ore drops?");
        addTrivia(list, new String[] { "Silk Touch" }, "Which enchantment collects blocks themselves?");
        addTrivia(list, new String[] { "Efficiency" }, "Which enchantment increases tool speed?");
        addTrivia(list, new String[] { "Unbreaking" }, "Which enchantment saves durability?");
        addTrivia(list, new String[] { "Knockback" }, "Which enchantment knocks enemies back?");
        addTrivia(list, new String[] { "Fire Aspect" }, "Which enchantment sets enemies on fire?");
        addTrivia(list, new String[] { "Looting" }, "Which enchantment gives more mob drops?");
        addTrivia(list, new String[] { "Loyalty" }, "Which enchantment makes a trident return?");
        addTrivia(list, new String[] { "Multishot" }, "Which enchantment shoots three arrows?");
        addTrivia(list, new String[] { "Swift Sneak" }, "Which enchantment lets you sneak faster?");
        addTrivia(list, new String[] { "Density" }, "Which enchantment makes the mace hit harder?");
        addTrivia(list, new String[] { "Breach" }, "Which enchantment reduces armor?");
        addTrivia(list, new String[] { "Wind Burst" }, "Which enchantment launches you up after a mace hit?");

        // PvP terms and techniques.
        addTrivia(list, new String[] { "Player versus player" },
                "What is PvP?", "What does PvP stand for?", "What does PvP mean in Minecraft?");
        addTrivia(list, new String[] { "Player versus environment" },
                "What does PvE stand for?", "What is PvE?");
        addTrivia(list, new String[] { "Survival multiplayer" },
                "What does SMP stand for?", "What is an SMP?");
        addTrivia(list, new String[] { "Away from keyboard" },
                "What does AFK mean?", "What does AFK stand for?");
        addTrivia(list, new String[] { "Moving side to side" },
                "What is strafing?", "What is strafing in Minecraft PvP?");
        addTrivia(list, new String[] { "Dodging attacks" }, "What is strafing used for?");
        addTrivia(list, new String[] { "Sprint resetting", "Sprint reset", "Tap W" },
                "What is w-tapping?", "What is w tapping?", "What is a w-tap?",
                "What is a w-tap used for?");
        addTrivia(list, new String[] { "Tap S to reset sprint" },
                "What is s-tapping?", "What is s tapping?", "What is an s-tap?");
        addTrivia(list, new String[] { "Sneak to reset sprint" },
                "What is shift tapping?", "What is shift-tapping?");
        addTrivia(list, new String[] { "Tap W" }, "How do you sprint reset?");
        addTrivia(list, new String[] { "Fishing rod knockback", "Rod combo" },
                "What is rodding?", "What is rodding in PvP?");
        addTrivia(list, new String[] { "Fishing rod then hits" }, "What is a rod combo?");
        addTrivia(list, new String[] { "Rapid clicking with tense hand" },
                "What is jitter clicking?", "What is jitter clicking in Minecraft?");
        addTrivia(list, new String[] { "Two fingers clicking fast" },
                "What is butterfly clicking?", "What is butterfly clicking in Minecraft?");
        addTrivia(list, new String[] { "Dragging finger to click faster" },
                "What is drag clicking?", "What is drag clicking in Minecraft?");
        addTrivia(list, new String[] { "Clicks per second" },
                "What is CPS?", "What does CPS stand for?", "What does CPS mean in Minecraft?");
        addTrivia(list, new String[] { "Critical hit" },
                "What is a crit?", "What is a crit in Minecraft?", "What is a critical hit?");
        addTrivia(list, new String[] { "Attack while falling" },
                "How do you crit in Minecraft?", "How do you get a crit?",
                "How do you do a critical hit?");
        addTrivia(list, new String[] { "Blocking with sword while hitting" },
                "What is block hitting?", "What is block hitting in Minecraft?");
        addTrivia(list, new String[] { "Jump to reduce knockback" },
                "What is jump resetting?", "What is jump resetting in PvP?", "What is a jump reset?");
        addTrivia(list, new String[] { "Timing hits for knockback" },
                "What is hit selecting?", "What is hit selecting in PvP?");
        addTrivia(list, new String[] { "Disables shields" },
                "What does an axe do to a shield?", "What does an axe do in PvP?");
        addTrivia(list, new String[] { "Hit with an axe" },
                "How do you disable a shield?", "How do you disable a shield in Minecraft?");
        addTrivia(list, new String[] { "Use an axe" },
                "How do you get through a shield?", "How do you counter a shield?");
        addTrivia(list, new String[] { "Use a shield" },
                "How do you block in 1.9 PvP?", "How do you block in 1.9+ PvP?",
                "How do you block attacks in 1.9?");
        addTrivia(list, new String[] { "Lower damage" },
                "What happens if you spam click in 1.9 PvP?",
                "Why is spam clicking bad in 1.9 PvP?");
        addTrivia(list, new String[] { "PvP before cooldown", "Combat before 1.9" },
                "What is 1.8 PvP?", "What is 1.8 combat?");
        addTrivia(list, new String[] { "PvP with cooldown", "Combat with attack cooldown" },
                "What is 1.9 PvP?", "What is 1.9 combat?");
        addTrivia(list, new String[] { "Hit distance" },
                "What is reach?", "What is reach in Minecraft PvP?");
        addTrivia(list, new String[] { "Network delay" },
                "What is ping?", "What is ping in Minecraft PvP?");
        addTrivia(list, new String[] { "Knocks back players" },
                "What does a fishing rod do in PvP?",
                "What does a fishing rod do in Minecraft PvP?");
        addTrivia(list, new String[] { "Water bucket to stop fall", "Water bucket landing" },
                "What is an MLG water bucket?", "What is MLG water bucket?",
                "What is an MLG water clutch?");
        addTrivia(list, new String[] { "Place water before landing" },
                "How do you MLG water bucket?", "How do you do an MLG water bucket?");
        addTrivia(list, new String[] { "Fast item switching" },
                "What is hotkeying?", "What is hotkeying in Minecraft?");
        addTrivia(list, new String[] { "Moving around target in circles", "Circling around opponent" },
                "What is circle strafing?", "What is circle strafing in PvP?");
        addTrivia(list, new String[] { "Sword hits multiple mobs" }, "What is a sweep attack?");
        addTrivia(list, new String[] { "Extra knockback" },
                "What is a sprint hit?", "What does sprint hitting do?");
        addTrivia(list, new String[] { "Multiple hits in a row" },
                "What is a combo in Minecraft PvP?", "What is a combo in PvP?");

        // Potions and brewing.
        addTrivia(list, new String[] { "Increases melee damage" },
                "What does a Potion of Strength do?", "What does Strength do?");
        addTrivia(list, new String[] { "Increases movement speed" },
                "What does a Potion of Speed do?", "What does Speed do?");
        addTrivia(list, new String[] { "Prevents fire damage" },
                "What does a Potion of Fire Resistance do?", "What does Fire Resistance do?");
        addTrivia(list, new String[] { "Makes you invisible" },
                "What does a Potion of Invisibility do?", "What does Invisibility do?");
        addTrivia(list, new String[] { "Slows your fall" },
                "What does a Potion of Slow Falling do?", "What does Slow Falling do?");
        addTrivia(list, new String[] { "Lets you breathe underwater" },
                "What does a Potion of Water Breathing do?", "What does Water Breathing do?");
        addTrivia(list, new String[] { "Lets you see in the dark" },
                "What does a Potion of Night Vision do?", "What does Night Vision do?");
        addTrivia(list, new String[] { "Restores health over time" },
                "What does a Potion of Regeneration do?", "What does Regeneration do?");
        addTrivia(list, new String[] { "Restores health instantly" },
                "What does a Potion of Healing do?", "What does Instant Health do?");
        addTrivia(list, new String[] { "Increases jump height" },
                "What does a Potion of Leaping do?", "What does Jump Boost do?");
        addTrivia(list, new String[] { "Reduces melee damage" },
                "What does a Potion of Weakness do?", "What does Weakness do?");
        addTrivia(list, new String[] { "Deals damage over time" },
                "What does a Potion of Poison do?", "What does Poison do?");
        addTrivia(list, new String[] { "Reduces movement speed" },
                "What does a Potion of Slowness do?", "What does Slowness do?");
        addTrivia(list, new String[] { "Deals instant damage" },
                "What does a Potion of Harming do?", "What does Instant Damage do?");
        addTrivia(list, new String[] { "Slows you and reduces damage" },
                "What does a Potion of Turtle Master do?", "What does Turtle Master do?");
        addTrivia(list, new String[] { "Water bottle + nether wart" },
                "How do you make an awkward potion?", "How do you brew an awkward potion?");
        addTrivia(list, new String[] { "Awkward potion + blaze powder" },
                "How do you brew a Potion of Strength?", "How do you make a Potion of Strength?");
        addTrivia(list, new String[] { "Awkward potion + sugar" },
                "How do you brew a Potion of Speed?", "How do you make a Potion of Speed?",
                "How do you brew a Potion of Swiftness?");
        addTrivia(list, new String[] { "Awkward potion + magma cream" },
                "How do you brew a Potion of Fire Resistance?",
                "How do you make a Potion of Fire Resistance?");
        addTrivia(list, new String[] { "Awkward potion + golden carrot" },
                "How do you brew a Potion of Night Vision?",
                "How do you make a Potion of Night Vision?");
        addTrivia(list, new String[] { "Awkward potion + glistering melon" },
                "How do you brew a Potion of Healing?", "How do you make a Potion of Healing?");
        addTrivia(list, new String[] { "Awkward potion + ghast tear" },
                "How do you brew a Potion of Regeneration?",
                "How do you make a Potion of Regeneration?");
        addTrivia(list, new String[] { "Night vision potion + fermented spider eye" },
                "How do you brew a Potion of Invisibility?",
                "How do you make a Potion of Invisibility?");
        addTrivia(list, new String[] { "Water bottle + fermented spider eye" },
                "How do you brew a Potion of Weakness?", "How do you make a Potion of Weakness?");
        addTrivia(list, new String[] { "Awkward potion + rabbit's foot" },
                "How do you brew a Potion of Leaping?", "How do you make a Potion of Leaping?");
        addTrivia(list, new String[] { "Awkward potion + pufferfish" },
                "How do you brew a Potion of Water Breathing?",
                "How do you make a Potion of Water Breathing?");
        addTrivia(list, new String[] { "Awkward potion + phantom membrane" },
                "How do you brew a Potion of Slow Falling?",
                "How do you make a Potion of Slow Falling?");
        addTrivia(list, new String[] { "Awkward potion + turtle shell" },
                "How do you brew a Potion of Turtle Master?",
                "How do you make a Potion of Turtle Master?");
        addTrivia(list, new String[] { "Awkward potion + spider eye" },
                "How do you brew a Potion of Poison?", "How do you make a Potion of Poison?");
        addTrivia(list, new String[] { "Add gunpowder" },
                "How do you make a splash potion?", "How do you turn a potion into a splash potion?");
        addTrivia(list, new String[] { "Add dragon's breath" },
                "How do you make a lingering potion?",
                "How do you turn a splash potion into a lingering potion?");
        addTrivia(list, new String[] { "Inverts potion effect" },
                "What does a fermented spider eye do?",
                "What does a fermented spider eye do in brewing?");
        addTrivia(list, new String[] { "Makes it stronger" },
                "What does glowstone dust do to a potion?", "What does glowstone do to a potion?");
        addTrivia(list, new String[] { "Makes it last longer" },
                "What does redstone do to a potion?", "What does redstone dust do to a potion?");
        addTrivia(list, new String[] { "Makes it splash" },
                "What does gunpowder do to a potion?", "What does gunpowder do in brewing?");
        addTrivia(list, new String[] { "Makes it lingering" },
                "What does dragon's breath do to a potion?",
                "What does dragon's breath do in brewing?");
        addTrivia(list, new String[] { "Cures poison" }, "What does a honey bottle do?");
        addTrivia(list, new String[] { "Makes regeneration potions" },
                "What does a ghast tear do?", "What does a ghast tear do in brewing?");
        addTrivia(list, new String[] { "Makes fire resistance potions" },
                "What does a magma cream do?", "What does magma cream do in brewing?");
        addTrivia(list, new String[] { "Makes speed potions" }, "What does sugar do in brewing?");
        addTrivia(list, new String[] { "Makes leaping potions" },
                "What does a rabbit's foot do in brewing?");
        addTrivia(list, new String[] { "Makes healing potions" },
                "What does a glistering melon do in brewing?");
        addTrivia(list, new String[] { "Makes night vision potions" },
                "What does a golden carrot do in brewing?");
        addTrivia(list, new String[] { "Makes slow falling potions" },
                "What does a phantom membrane do in brewing?");
        addTrivia(list, new String[] { "Makes turtle master potions" },
                "What does a turtle shell do in brewing?");
        addTrivia(list, new String[] { "Makes water breathing potions" },
                "What does a pufferfish do in brewing?");
        addTrivia(list, new String[] { "Makes awkward potions" },
                "What does a nether wart do in brewing?");
        addRecipe(list, "1 blaze rod", "blaze powder");
        addTrivia(list, new String[] { "Craft from blaze rods" },
                "How do you get blaze powder?", "Where do you get blaze powder?");

        // Structures and biomes.
        addTrivia(list, new String[] { "Stronghold" },
                "Where do you find the End portal?", "What structure contains the End portal?",
                "Which structure has the End portal?");
        addTrivia(list, new String[] { "Nether fortress" },
                "Where do blazes spawn?", "Where do wither skeletons spawn?",
                "What structure has blaze spawners?", "What structure has nether wart?");
        addTrivia(list, new String[] { "Bastion remnant" },
                "Where do piglins live?", "What structure is home to piglins?");
        addTrivia(list, new String[] { "Ancient city" },
                "Where do you find the Warden?", "What structure is home to the Warden?");
        addTrivia(list, new String[] { "End city" },
                "Where do shulkers spawn?", "What structure has shulkers?",
                "What structure is in the End and has elytra?");
        addTrivia(list, new String[] { "Woodland mansion" },
                "Where do evokers spawn?", "What structure is home to evokers and vindicators?");
        addTrivia(list, new String[] { "Ocean monument" },
                "Where do guardians spawn?", "What structure is home to guardians?",
                "What structure has sponges?");
        addTrivia(list, new String[] { "Desert pyramid", "Desert temple" },
                "What structure is found in the desert and has treasure?");
        addTrivia(list, new String[] { "Jungle temple" },
                "What structure is found in the jungle and has tripwires?");
        addTrivia(list, new String[] { "Swamp hut", "Witch hut" },
                "What structure is found in the swamp and has a witch?");
        addTrivia(list, new String[] { "Mushroom Fields" },
                "What biome is full of giant mushrooms?");
        addTrivia(list, new String[] { "Bamboo jungle", "Jungle" }, "What biome has bamboo?");
        addTrivia(list, new String[] { "Ice spikes" }, "What biome has ice spikes?");
        addTrivia(list, new String[] { "Badlands" },
                "What biome has red sand?", "What biome has terracotta?");
        addTrivia(list, new String[] { "Mangrove swamp" },
                "What biome has mud?", "What biome has mangrove trees?");
        addTrivia(list, new String[] { "Desert" },
                "What biome has camels?", "What biome has cacti?");
        addTrivia(list, new String[] { "Jungle" },
                "What biome has ocelots?", "What biome has parrots?",
                "What biome has pandas?", "What biome has cocoa beans?");
        addTrivia(list, new String[] { "Beach" }, "What biome has turtles?");
        addTrivia(list, new String[] { "Lush caves" },
                "What biome has axolotls?", "What biome has glow berries?");
        addTrivia(list, new String[] { "Deep dark" }, "What biome has sculk?");
        addTrivia(list, new String[] { "Dripstone caves" }, "What biome has dripstone?");
        addTrivia(list, new String[] { "Warm ocean" }, "What biome has coral reefs?");
        addTrivia(list, new String[] { "Frozen ocean" }, "What biome has icebergs?");
        addTrivia(list, new String[] { "Soul sand valley" }, "What biome has soul sand?");
        addTrivia(list, new String[] { "Warped forest" },
                "What biome has warped forests?", "What biome has endermen in the Nether?");
        addTrivia(list, new String[] { "Crimson forest" }, "What biome has crimson forests?");
        addTrivia(list, new String[] { "Basalt deltas" }, "What biome has basalt?");
        addTrivia(list, new String[] { "The End" }, "What biome has chorus plants?");
        addTrivia(list, new String[] { "Taiga" }, "What biome has sweet berries?");

        // Villager trading.
        addTrivia(list, new String[] { "Bread and crops" },
                "What does a farmer villager sell?", "What does a farmer sell?");
        addTrivia(list, new String[] { "Enchanted books" },
                "What does a librarian sell?", "What does a librarian villager sell?");
        addTrivia(list, new String[] { "Ender pearls" },
                "What does a cleric sell?", "What does a cleric villager sell?");
        addTrivia(list, new String[] { "Iron gear" },
                "What does a weaponsmith sell?", "What does a weaponsmith villager sell?");
        addTrivia(list, new String[] { "Iron tools" },
                "What does a toolsmith sell?", "What does a toolsmith villager sell?");
        addTrivia(list, new String[] { "Iron armor" },
                "What does an armorer sell?", "What does an armorer villager sell?");
        addTrivia(list, new String[] { "Meat" },
                "What does a butcher sell?", "What does a butcher villager sell?");
        addTrivia(list, new String[] { "Arrows and bows" },
                "What does a fletcher sell?", "What does a fletcher villager sell?");
        addTrivia(list, new String[] { "Maps" },
                "What does a cartographer sell?", "What does a cartographer villager sell?");
        addTrivia(list, new String[] { "Stone blocks" },
                "What does a mason sell?", "What does a mason villager sell?");
        addTrivia(list, new String[] { "Wool and dyes" },
                "What does a shepherd sell?", "What does a shepherd villager sell?");
        addTrivia(list, new String[] { "Leather armor" },
                "What does a leatherworker sell?", "What does a leatherworker villager sell?");
        addTrivia(list, new String[] { "Fish" },
                "What does a fisherman sell?", "What does a fisherman villager sell?");
        addTrivia(list, new String[] { "Nothing" },
                "What does a nitwit do?", "What does a nitwit villager do?");
        addTrivia(list, new String[] { "No" },
                "Can you trade with a nitwit?", "Can a nitwit get a job?");
        addTrivia(list, new String[] { "Give it a workstation" },
                "How do you get a villager job?", "How do you give a villager a job?");
        addTrivia(list, new String[] { "Random items" }, "What does a wandering trader sell?");
        addTrivia(list, new String[] { "Gold ingots" },
                "What do you trade with piglins?", "What do piglins want?");
        addTrivia(list, new String[] { "Yes" },
                "Can villagers change professions?", "Can a villager change jobs?");
        addTrivia(list, new String[] { "Villager with no job" }, "What is a nitwit?");

        // Advanced redstone.
        addTrivia(list, new String[] { "Vibrations" },
                "What does a sculk sensor detect?", "What does a sculk sensor detect in Minecraft?");
        addTrivia(list, new String[] { "Filters vibrations" },
                "What does a calibrated sculk sensor do?");
        addTrivia(list, new String[] { "Crafts items automatically" },
                "What does a crafter do?", "What does a crafter do in Minecraft?");
        addTrivia(list, new String[] { "Stores redstone state" },
                "What does a copper bulb do?", "What does a copper bulb do in Minecraft?");
        addTrivia(list, new String[] { "Subtracts signal strength" },
                "What does a comparator do in subtract mode?",
                "What does a redstone comparator do in subtract mode?");
        addTrivia(list, new String[] { "Compares signal strength" },
                "What does a comparator do in compare mode?",
                "What does a redstone comparator do in compare mode?");
        addTrivia(list, new String[] { "Holds its signal" },
                "What does a repeater do when locked?",
                "What does a redstone repeater do when locked?");
        addTrivia(list, new String[] { "Power its side" },
                "How do you lock a repeater?", "How do you lock a redstone repeater?");
        addTrivia(list, new String[] { "Stops moving items" },
                "What does a hopper do when powered?",
                "What does a hopper do when it receives redstone power?");
        addTrivia(list, new String[] { "Moves items" }, "What does a hopper do when unpowered?");
        addTrivia(list, new String[] { "Drops by 1 per block" },
                "What does redstone signal strength do?", "How does redstone signal strength work?");
        addTrivia(list, new String[] { "Turns off" },
                "What does a daylight detector do at night?",
                "What does a redstone torch do when powered?");
        addTrivia(list, new String[] { "Block updates" },
                "What does an observer detect?", "What does an observer detect in Minecraft?");
        addTrivia(list, new String[] { "Pulls block back" },
                "What does a sticky piston do when unpowered?",
                "What does a sticky piston do when it loses power?");
        addTrivia(list, new String[] { "String" },
                "What does a tripwire need to work?", "What do you need for a tripwire?");
        addTrivia(list, new String[] { "Redstone signal" },
                "What does a target block emit when hit?", "What does a daylight detector emit?");
        addTrivia(list, new String[] { "Container fullness" },
                "What does a comparator read from a container?",
                "What does a comparator read from a chest?");
        addTrivia(list, new String[] { "Boosts it back to 15" },
                "What does a redstone repeater do to a signal?",
                "What does a repeater do to a redstone signal?");
        addTrivia(list, new String[] { "Compares or subtracts" },
                "What does a comparator do with two inputs?",
                "What does a redstone comparator do with two inputs?");
        addTrivia(list, new String[] { "8 blocks" },
                "What is the range of a sculk sensor?",
                "How far can a sculk sensor detect vibrations?");
        addTrivia(list, new String[] { "15" },
                "What is the redstone signal strength of a redstone block?",
                "What is the redstone signal strength of a redstone torch?",
                "What is the redstone signal strength of a lever?");
        addTrivia(list, new String[] { "1" }, "How many blocks can a sticky piston pull?");

        // More PvP terms and slang.
        addTrivia(list, new String[] { "Fighting with end crystals" },
                "What is crystal PvP?", "What is crystal PvP in Minecraft?");
        addTrivia(list, new String[] { "Fighting with respawn anchors" },
                "What is anchor PvP?", "What is anchor PvP in Minecraft?");
        addTrivia(list, new String[] { "Fighting with maces" },
                "What is mace PvP?", "What is mace PvP in Minecraft?");
        addTrivia(list, new String[] { "Fighting with potions" },
                "What is pot PvP?", "What is pot PvP in Minecraft?");
        addTrivia(list, new String[] { "Totem saves you" },
                "What is a totem pop?", "What is a totem pop in PvP?");
        addTrivia(list, new String[] { "Ender pearl to escape" },
                "What is a pearl clutch?", "What is a pearl clutch in PvP?");
        addTrivia(list, new String[] { "Lava bucket to escape" },
                "What is a lava clutch?", "What is a lava clutch in PvP?");
        addTrivia(list, new String[] { "Cobweb to stop fall" },
                "What is a cobweb clutch?", "What is a cobweb clutch in PvP?");
        addTrivia(list, new String[] { "Placing blocks while moving" },
                "What is bridging?", "What is bridging in Minecraft?");
        addTrivia(list, new String[] { "Fast bridging" },
                "What is speed bridging?", "What is speed bridging in Minecraft?");
        addTrivia(list, new String[] { "Bridging backwards" },
                "What is moonwalking?", "What is moonwalking in Minecraft?");
        addTrivia(list, new String[] { "Block to stop fall" },
                "What is a block clutch?", "What is a block clutch in PvP?");
        addTrivia(list, new String[] { "Water bucket to stop fall" },
                "What is a water clutch?", "What is a water clutch in PvP?");
        addTrivia(list, new String[] { "Axe disables shield" },
                "What is a shield stun?", "What is shield stunning?");
        addTrivia(list, new String[] { "Golden apple" },
                "What is a gapple?", "What is a gapple in PvP?");
        addTrivia(list, new String[] { "Enchanted golden apple" },
                "What is an egap?", "What is an egap in PvP?");
        addTrivia(list, new String[] { "Free for all" },
                "What is FFA?", "What does FFA stand for?");
        addTrivia(list, new String[] { "One player versus one player" },
                "What is a 1v1?", "What is a 1v1 in Minecraft?");
        addTrivia(list, new String[] { "One on one fight" },
                "What is a duel?", "What is a duel in Minecraft?");
        addTrivia(list, new String[] { "Starting gear set" },
                "What is a kit?", "What is a kit in PvP?");
        addTrivia(list, new String[] { "Attacking weak players" },
                "What is cleanup?", "What is cleanup in PvP?");
        addTrivia(list, new String[] { "Joining a fight late" },
                "What is third partying?", "What is third partying in PvP?");
        addTrivia(list, new String[] { "Heavy core weapon" },
                "What is a mace?", "What is a mace in Minecraft?");
        addTrivia(list, new String[] { "Breeze projectile" },
                "What is a wind charge?", "What is a wind charge in Minecraft?");

        // False-premise and trick questions.
        addTrivia(list, new String[] { "Aether" },
                "Which dimension is not in Minecraft?", "Which dimension is NOT in Minecraft?");
        addTrivia(list, new String[] { "Herobrine" },
                "Which mob is not in Minecraft?", "Which mob is not real in Minecraft?");
        addTrivia(list, new String[] { "Ruby" },
                "Which gem is not in Minecraft?", "Which gemstone is not in Minecraft?");
        addTrivia(list, new String[] { "No" },
                "Is the Aether in Minecraft?", "Is the Aether a real Minecraft dimension?",
                "Does Minecraft have guns?", "Can you get a gun in vanilla Minecraft?",
                "Does Minecraft have cars?", "Is there a ruby in Minecraft?",
                "Can you ride a creeper?", "Can you ride a zombie?", "Can you ride a cow?",
                "Can you ride a sheep?", "Can you ride a chicken?", "Can you ride a cat?",
                "Can you ride a wolf?", "Can you ride a fox?", "Can you ride a panda?",
                "Can you ride a polar bear?", "Can you ride a villager?",
                "Can you put a saddle on a cow?", "Can you put a saddle on a sheep?",
                "Can you put a saddle on a chicken?", "Can you put a saddle on a creeper?",
                "Can you put a saddle on a zombie?", "Can you put a saddle on a villager?",
                "Can you put a saddle on a wolf?", "Can you put a saddle on a cat?",
                "Can you put a saddle on a fox?", "Can you put a saddle on a panda?",
                "Can you put a saddle on a polar bear?", "Can you put a saddle on a dolphin?",
                "Can you put a saddle on a squid?", "Can you put a saddle on a bat?",
                "Can you put a saddle on a bee?", "Can you put a saddle on a parrot?",
                "Can you put a saddle on a turtle?", "Can you put a saddle on a frog?",
                "Is Java and Bedrock the same?", "Can Java players play with Bedrock players?");
        return List.copyOf(list);
    }

    /** Adds recipe questions in the phrasings players and chat games use most. */
    private static void addRecipe(List<Trivia> list, String answer, String... items) {
        String[] prefixes = {
                "how do you make ", "how do you craft ", "how do you build ",
                "how do i make ", "how do i craft ", "how do i build ",
                "how can i make ", "how can i craft ",
                "how to make ", "how to craft ", "how to build ",
                "what do you need to make ", "what do you need to craft ",
                "what do i need to make ", "what do i need to craft ",
                "what do you need for ", "what do i need for ",
                "what is needed to make ", "what is needed for ",
                "what is the crafting recipe for ",
                "what is the recipe for ", "crafting recipe for ", "recipe for "
        };
        List<String> keys = new ArrayList<>();
        for (String item : items) {
            for (String prefix : prefixes) {
                keys.add(normalize(prefix + item));
                keys.add(normalize(prefix + "a " + item));
                keys.add(normalize(prefix + "an " + item));
            }
            keys.add(normalize(item + " recipe"));
            keys.add(normalize(item + " crafting recipe"));
        }
        list.add(new Trivia(List.copyOf(keys), List.of(answer)));
    }

    /** Adds maximum-level questions for common enchantments. */
    private static void addEnchantMax(List<Trivia> list, String[] answers, String... names) {
        List<String> keys = new ArrayList<>();
        for (String name : names) {
            keys.add(normalize("what is the maximum level of " + name));
            keys.add(normalize("what is the max level of " + name));
            keys.add(normalize("what is the highest level of " + name));
            keys.add(normalize("what is the highest " + name + " level"));
            keys.add(normalize("max " + name + " level"));
            keys.add(normalize("maximum " + name + " level"));
            keys.add(normalize("max level of " + name));
            keys.add(normalize("maximum level of " + name));
            keys.add(normalize("highest level of " + name));
            keys.add(normalize(name + " max level"));
            keys.add(normalize(name + " maximum level"));
            keys.add(normalize("how high can " + name + " go"));
            keys.add(normalize("what level can you get " + name + " to"));
            keys.add(normalize("what is the max " + name + " level"));
        }
        list.add(new Trivia(List.copyOf(keys), List.of(answers)));
    }

    private static void addTrivia(List<Trivia> list, String[] answers, String... questions) {
        List<String> keys = new ArrayList<>();
        for (String question : questions) {
            keys.add(normalize(question));
        }
        list.add(new Trivia(List.copyOf(keys), List.of(answers)));
    }

    /** Adds recipe and craftability questions for items that cannot be crafted. */
    private static void addUncraftable(List<Trivia> list, String... items) {
        List<String> makeKeys = new ArrayList<>();
        List<String> canKeys = new ArrayList<>();
        for (String item : items) {
            String article = item.matches("^[aeiou].*") ? "an " : "a ";
            for (String name : new String[] { item, article + item }) {
                makeKeys.add(normalize("how do you make " + name));
                makeKeys.add(normalize("how do you craft " + name));
                makeKeys.add(normalize("how do i make " + name));
                makeKeys.add(normalize("how do i craft " + name));
                makeKeys.add(normalize("how to make " + name));
                makeKeys.add(normalize("how to craft " + name));
                makeKeys.add(normalize("what is the recipe for " + name));
                makeKeys.add(normalize("recipe for " + name));
                makeKeys.add(normalize("crafting recipe for " + name));
                canKeys.add(normalize("can you make " + name));
                canKeys.add(normalize("can you craft " + name));
                canKeys.add(normalize("is " + name + " craftable"));
                canKeys.add(normalize("is " + name + " craftable in minecraft"));
            }
            makeKeys.add(normalize(item + " recipe"));
            makeKeys.add(normalize(item + " crafting recipe"));
            canKeys.add(normalize("can you craft " + item));
            canKeys.add(normalize("can you make " + item));
        }
        list.add(new Trivia(List.copyOf(makeKeys),
                List.of("Cannot be crafted", "No", "Not craftable")));
        list.add(new Trivia(List.copyOf(canKeys),
                List.of("No", "Cannot be crafted", "Not craftable")));
    }

    // ------------------------------------------------------------------
    // Human-like typing in the real chat screen
    // ------------------------------------------------------------------

    private static Difficulty difficultyFor(String questionLine, String answer) {
        String question = clean(questionLine).toLowerCase(Locale.ROOT);
        String value = answer == null ? "" : answer.trim();
        int score = 0;
        int length = value.length();
        if (length > 20) {
            score += 4;
        } else if (length > 12) {
            score += 3;
        } else if (length > 6) {
            score += 2;
        } else if (length > 3) {
            score += 1;
        }
        if (value.indexOf(' ') >= 0) {
            score++;
        }
        if (question.length() > 55) {
            score++;
        }
        if (question.length() > 110) {
            score++;
        }
        boolean math = question.matches(".*\\d.*[+\\-*/^=\u00d7\u00f7x].*")
                || question.matches(".*[+\\-*/^=\u00d7\u00f7].*\\d.*")
                || hasAnyWord(question, "solve", "equation", "math", "maths", "calculate",
                        "compute", "evaluate", "percent", "squared", "cubed", "sqrt");
        if (math) {
            if (isHard(question)) {
                score += 2;
            }
        } else {
            if (hasAnyWord(question, "trivia", "quiz", "riddle", "question", "unscramble",
                    "scrambled", "scramble", "decode", "decrypt", "decipher", "cipher",
                    "reverse", "unreverse", "fill", "blank", "hangman", "completion",
                    "multiple", "choice")) {
                score++;
            }
            if (looksLikeQuestion(question) || hasAnyWord(question, "who", "what", "where",
                    "when", "which", "why", "how")) {
                score++;
            }
        }
        if (score <= 1) {
            return Difficulty.EASY;
        }
        return score <= 3 ? Difficulty.MEDIUM : Difficulty.HARD;
    }

    private static boolean isTypoKey(char character) {
        char base = Character.toLowerCase(character);
        return (base >= 'a' && base <= 'z') || (base >= '0' && base <= '9');
    }

    private static char wrongKey(char target, Random random) {
        char base = Character.toLowerCase(target);
        if (base >= '0' && base <= '9') {
            int digit = base - '0';
            int offset = random.nextBoolean() ? 1 : 9;
            return (char) ('0' + (digit + offset) % 10);
        }
        String[] rows = { "qwertyuiop", "asdfghjkl", "zxcvbnm" };
        for (String row : rows) {
            int index = row.indexOf(base);
            if (index < 0) {
                continue;
            }
            int step = random.nextBoolean() ? 1 : -1;
            int neighbor = index + step;
            if (neighbor < 0 || neighbor >= row.length()) {
                neighbor = index - step;
            }
            char wrong = row.charAt(neighbor);
            return Character.isUpperCase(target) ? Character.toUpperCase(wrong) : wrong;
        }
        return 0;
    }

    private TypingPlan buildTypingPlan(String answer, Difficulty difficulty) {
        int chance = Math.max(0, Math.min(100, typoChance.getInt()));
        int allowed = Math.max(0, maxTypos.getInt());
        int cap = Math.min(allowed, Math.max(1, answer.length() / 4));
        List<KeyStroke> steps = new ArrayList<>();
        int typos = 0;
        for (int index = 0; index < answer.length(); index++) {
            char current = answer.charAt(index);
            if (typos < cap && isTypoKey(current) && random.nextInt(100) < chance) {
                if (index + 1 < answer.length() && isTypoKey(answer.charAt(index + 1))
                        && answer.charAt(index + 1) != current && random.nextInt(100) < 25) {
                    // Swapped letters, like "teh" for "the", then fixed with backspace.
                    char next = answer.charAt(index + 1);
                    steps.add(KeyStroke.wrong(next));
                    steps.add(KeyStroke.type(current));
                    steps.add(KeyStroke.erase());
                    steps.add(KeyStroke.erase());
                    steps.add(KeyStroke.type(current));
                    steps.add(KeyStroke.type(next));
                    typos++;
                    index++;
                    continue;
                }
                char wrong = wrongKey(current, random);
                if (wrong != 0 && wrong != current) {
                    // A nearby key press, then backspace and the correct key.
                    steps.add(KeyStroke.wrong(wrong));
                    steps.add(KeyStroke.erase());
                    steps.add(KeyStroke.type(current));
                    typos++;
                    continue;
                }
            }
            steps.add(KeyStroke.type(current));
        }
        return new TypingPlan(List.copyOf(steps), typos);
    }

    private long typingDelay(KeyStroke stroke, Difficulty difficulty) {
        if (stroke.backspace()) {
            return Math.max(25L, varyDelay(BACKSPACE_DELAY_MS));
        }
        if (stroke.mistake()) {
            return Math.max(25L, varyDelay(MISTAKE_DELAY_MS));
        }
        double multiplier = 1.0;
        if (difficultyTyping.getBool()) {
            multiplier = switch (difficulty) {
                case EASY -> 1.0;
                case MEDIUM -> 1.65;
                case HARD -> 2.7;
            };
        }
        double speed = Math.max(30, typingSpeed.getInt()) * multiplier;
        double delay = speed;
        char character = stroke.ch();
        if (character == ' ') {
            delay *= 1.18;
        }
        if (Character.isUpperCase(character) || !Character.isLetterOrDigit(character)) {
            delay *= 1.08;
        }
        if (timingVariation.getInt() > 0 && random.nextInt(100) < TYPING_PAUSE_CHANCE) {
            delay += Math.max(90.0, speed * 1.5);
        }
        return Math.max(25L, varyDelay(delay));
    }

    private static Object enumConstant(String internalName, String name) {
        Class<?> type = Types.find(internalName);
        if (type == null) {
            return null;
        }
        for (String alias : RuntimeMappings.memberNames(type.getName(), name, true)) {
            try {
                Field field = type.getDeclaredField(alias);
                if (!java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                field.setAccessible(true);
                Object value = field.get(null);
                if (value != null) {
                    return value;
                }
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                // Try the next mapped alias.
            }
        }
        return null;
    }

    private static Object chatHud(Object minecraft) {
        Object hud = Reflect.fieldOfType(minecraft, "net/minecraft/client/gui/hud/InGameHud");
        if (hud == null) {
            hud = Reflect.call(minecraft, "getInGameHud");
        }
        return hud == null ? null : Reflect.call(hud, "getChatHud");
    }

    private static Object chatField(Object screen) {
        Object field = Reflect.getField(screen, "chatField");
        if (field == null) {
            field = Reflect.fieldOfType(screen, "net/minecraft/client/gui/widget/TextFieldWidget");
        }
        return field;
    }

    private static void closeCurrentScreen(Object minecraft) {
        Class<?> screenType = Types.find("net/minecraft/client/gui/screen/Screen");
        Method setScreen = screenType == null ? null
                : Reflect.method(minecraft, "setScreen", screenType);
        if (setScreen == null) {
            Reflect.invoke(minecraft, "setScreen", (Object) null);
            return;
        }
        try {
            setScreen.invoke(minecraft, (Object) null);
        } catch (ReflectiveOperationException | RuntimeException error) {
            AgentLog.warn("[Bald AutoChat] could not close the chat screen: " + error);
        }
    }

    private static void closeChatScreen(Object minecraft, Object screen, Object field) {
        if (field != null) {
            Reflect.invoke(field, "setText", "");
        }
        Object done = enumConstant("net/minecraft/client/gui/screen/ChatScreen$CloseReason", "DONE");
        if (done != null) {
            Reflect.setField(screen, "closeReason", done);
        }
        if (Reflect.getField(minecraft, "currentScreen") == screen) {
            closeCurrentScreen(minecraft);
        }
    }

    private boolean beginTyping(String answer, Difficulty difficulty, long now) {
        Object minecraft = Reflect.instance();
        if (minecraft == null || answer.startsWith("/")) {
            return false;
        }
        Object current = Reflect.getField(minecraft, "currentScreen");
        Object screen;
        Object field;
        boolean ownedScreen = false;
        if (current == null) {
            Object chatHud = chatHud(minecraft);
            if (chatHud != null && Reflect.getField(chatHud, "draft") != null) {
                AgentLog.info("[Bald AutoChat] typing skipped: chat has a saved draft; sending directly");
                return false;
            }
            Object chatMethod = enumConstant("net/minecraft/client/gui/hud/ChatHud$ChatMethod", "MESSAGE");
            Class<?> chatMethodType = Types.find("net/minecraft/client/gui/hud/ChatHud$ChatMethod");
            Method openChat = chatMethodType == null ? null
                    : Reflect.method(minecraft, "openChatScreen", chatMethodType);
            if (chatMethod == null || openChat == null) {
                AgentLog.warn("[Bald AutoChat] could not open the chat screen; sending directly");
                return false;
            }
            try {
                openChat.invoke(minecraft, chatMethod);
            } catch (ReflectiveOperationException | RuntimeException error) {
                AgentLog.warn("[Bald AutoChat] could not open the chat screen: " + error);
                return false;
            }
            screen = Reflect.getField(minecraft, "currentScreen");
            if (screen == null || !RuntimeMappings.matchesClass(screen.getClass(),
                    "net/minecraft/client/gui/screen/ChatScreen")) {
                if (screen != null) {
                    closeCurrentScreen(minecraft);
                }
                AgentLog.warn("[Bald AutoChat] chat screen did not open; sending directly");
                return false;
            }
            ownedScreen = true;
            field = chatField(screen);
        } else if (RuntimeMappings.matchesClass(current.getClass(),
                "net/minecraft/client/gui/screen/ChatScreen")) {
            screen = current;
            field = chatField(screen);
        } else {
            AgentLog.info("[Bald AutoChat] typing skipped: a screen is open; sending directly");
            return false;
        }
        Object initial = field == null ? null : Reflect.call(field, "getText");
        if (!(initial instanceof String text) || !text.isEmpty()) {
            if (ownedScreen) {
                closeChatScreen(minecraft, screen, field);
            }
            AgentLog.info("[Bald AutoChat] typing skipped: chat field is not empty; sending directly");
            return false;
        }
        TypingPlan plan = buildTypingPlan(answer, difficulty);
        TypingSession session = new TypingSession(answer, difficulty, plan.steps(), plan.typos(),
                screen, field, ownedScreen, now);
        session.nextAt = now + varyDelay(OPEN_CHAT_DELAY_MS);
        typing = session;
        typingProtected = true;
        typingProtectedUntil = now + 30_000L;
        AgentLog.info("[Bald AutoChat] typing \"" + answer + "\" in chat (difficulty="
                + difficulty.name().toLowerCase(Locale.ROOT) + ", chars=" + answer.length()
                + ", typos=" + plan.typos() + ", base=" + typingSpeed.getInt() + "ms)");
        return true;
    }

    private void tickTyping(long now) {
        TypingSession session = typing;
        if (session == null) {
            return;
        }
        typingProtectedUntil = now + 30_000L;
        // Keep the watcher moving and drop lines that arrive while typing.
        chat.drain(now);
        Object minecraft = Reflect.instance();
        Object screen = minecraft == null ? null : Reflect.getField(minecraft, "currentScreen");
        if (screen != session.screen) {
            if (reopenChat(session, minecraft, now)) {
                return;
            }
            AgentLog.info("[Bald AutoChat] typing stopped: chat screen closed");
            stopTyping(session, false);
            return;
        }
        Object current = Reflect.call(session.field, "getText");
        if (!(current instanceof String text) || !text.equals(session.typed)) {
            if (current instanceof String actual && restoreTypedText(session, actual)) {
                if (!session.playerEditLogged) {
                    session.playerEditLogged = true;
                    AgentLog.info("[Bald AutoChat] player edited the chat while typing; restored the answer text");
                }
                session.nextAt = now + varyDelay(OPEN_CHAT_DELAY_MS);
                return;
            }
            AgentLog.info("[Bald AutoChat] typing stopped: chat text changed");
            stopTyping(session, false);
            return;
        }
        if (now < session.nextAt) {
            return;
        }
        if (session.index >= session.steps.size()) {
            submitTyped(session, minecraft, now);
            return;
        }
        KeyStroke stroke = session.steps.get(session.index);
        boolean ok;
        if (stroke.backspace()) {
            ok = Reflect.invoke(session.field, "eraseCharacters", -1);
            if (ok && !session.typed.isEmpty()) {
                session.typed = session.typed.substring(0, session.typed.length() - 1);
            }
        } else {
            ok = Reflect.invoke(session.field, "write", String.valueOf(stroke.ch()));
            if (ok) {
                session.typed += stroke.ch();
            }
        }
        Object after = ok ? Reflect.call(session.field, "getText") : null;
        if (!ok || !(after instanceof String actual) || !actual.equals(session.typed)) {
            AgentLog.warn("[Bald AutoChat] typing step failed at index " + session.index
                    + "/" + session.steps.size() + " stroke="
                    + (stroke.backspace() ? "backspace" : String.valueOf(stroke.ch()))
                    + " expected=\"" + session.typed + "\" actual=\"" + after + "\" ok=" + ok);
            failTyping(session, minecraft, now);
            return;
        }
        session.index++;
        if (session.index >= session.steps.size()) {
            session.nextAt = now + varyDelay(SUBMIT_DELAY_MS);
        } else {
            session.nextAt = now + typingDelay(stroke, session.difficulty);
        }
    }

    /** Reopens the chat when a player closes it during an automatic answer. */
    private boolean reopenChat(TypingSession session, Object minecraft, long now) {
        if (minecraft == null) {
            return false;
        }
        Object screenNow = Reflect.getField(minecraft, "currentScreen");
        if (screenNow != null && !RuntimeMappings.matchesClass(screenNow.getClass(),
                "net/minecraft/client/gui/screen/ChatScreen")) {
            // Do not steal focus from an inventory or another screen the player
            // opened on purpose.
            return false;
        }
        Object chatHud = chatHud(minecraft);
        if (chatHud != null && Reflect.getField(chatHud, "draft") != null) {
            return false;
        }
        Object chatMethod = enumConstant("net/minecraft/client/gui/hud/ChatHud$ChatMethod", "MESSAGE");
        Class<?> chatMethodType = Types.find("net/minecraft/client/gui/hud/ChatHud$ChatMethod");
        Method openChat = chatMethodType == null ? null
                : Reflect.method(minecraft, "openChatScreen", chatMethodType);
        if (chatMethod == null || openChat == null) {
            return false;
        }
        try {
            openChat.invoke(minecraft, chatMethod);
        } catch (ReflectiveOperationException | RuntimeException error) {
            return false;
        }
        Object screen = Reflect.getField(minecraft, "currentScreen");
        if (screen == null || !RuntimeMappings.matchesClass(screen.getClass(),
                "net/minecraft/client/gui/screen/ChatScreen")) {
            return false;
        }
        Object field = chatField(screen);
        if (field == null) {
            return false;
        }
        Object text = Reflect.call(field, "getText");
        if (!(text instanceof String current) || !current.isEmpty()) {
            return false;
        }
        session.screen = screen;
        session.field = field;
        session.ownedScreen = true;
        session.nextAt = now + varyDelay(OPEN_CHAT_DELAY_MS);
        AgentLog.info("[Bald AutoChat] chat was closed while typing; reopened it");
        return true;
    }

    /** Puts the bot's text back after a player types or deletes something. */
    private boolean restoreTypedText(TypingSession session, String actual) {
        if (session.field == null) {
            return false;
        }
        if (actual.startsWith(session.typed)) {
            String extra = actual.substring(session.typed.length());
            if (!extra.isEmpty()
                    && Reflect.invoke(session.field, "eraseCharacters", -extra.length())) {
                return true;
            }
        }
        if (Reflect.invoke(session.field, "setText", session.typed)) {
            Object after = Reflect.call(session.field, "getText");
            return after instanceof String value && value.equals(session.typed);
        }
        return false;
    }

    /** True while the bot owns the chat screen and player keys must not change it. */
    public static boolean isTypingProtected() {
        return typingProtected && System.currentTimeMillis() < typingProtectedUntil;
    }

    private void submitTyped(TypingSession session, Object minecraft, long now) {
        typing = null;
        typingProtected = false;
        boolean sent = Reflect.invoke(session.screen, "sendMessage", session.answer, true);
        Object done = enumConstant("net/minecraft/client/gui/screen/ChatScreen$CloseReason", "DONE");
        if (done != null) {
            Reflect.setField(session.screen, "closeReason", done);
        }
        if (Reflect.getField(minecraft, "currentScreen") == session.screen) {
            closeCurrentScreen(minecraft);
        }
        cooldownUntil = now + varyDelay(answerCooldown.getInt() * 50L);
        if (!sent) {
            sendDirect(session.answer);
            AgentLog.warn("[Bald AutoChat] chat-screen send failed after typing \""
                    + session.answer + "\"; sent directly");
            return;
        }
        AgentLog.info("[Bald AutoChat] typed and sent \"" + session.answer + "\" in "
                + (now - session.startedAt) + "ms (difficulty="
                + session.difficulty.name().toLowerCase(Locale.ROOT)
                + ", typos=" + session.typos + ")");
    }

    private void failTyping(TypingSession session, Object minecraft, long now) {
        typing = null;
        typingProtected = false;
        if (minecraft != null && Reflect.getField(minecraft, "currentScreen") == session.screen) {
            closeChatScreen(minecraft, session.screen, session.field);
        }
        sendDirect(session.answer);
        cooldownUntil = now + varyDelay(answerCooldown.getInt() * 50L);
        AgentLog.warn("[Bald AutoChat] chat typing failed; sent \"" + session.answer + "\" directly");
    }

    private void stopTyping(TypingSession session, boolean closeOurScreen) {
        typingProtected = false;
        typingProtectedUntil = 0L;
        if (typing == session) {
            typing = null;
        }
        if (session == null) {
            return;
        }
        Object minecraft = Reflect.instance();
        if (minecraft == null) {
            return;
        }
        Object screen = Reflect.getField(minecraft, "currentScreen");
        if (screen == session.screen) {
            if (closeOurScreen) {
                if (session.ownedScreen) {
                    closeChatScreen(minecraft, session.screen, session.field);
                } else if (session.field != null) {
                    Reflect.invoke(session.field, "setText", "");
                }
            }
            return;
        }
        if (!session.typed.isEmpty()) {
            Object chatHud = chatHud(minecraft);
            if (chatHud != null) {
                Reflect.invoke(chatHud, "discardDraft");
            }
        }
    }

    private void sendDirect(String answer) {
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
            double value = unary();
            skip();
            if (take('^')) {
                return Math.pow(value, factor());
            }
            return value;
        }

        private double unary() {
            skip();
            if (take('-')) {
                return -unary();
            }
            if (take('+')) {
                return unary();
            }
            if (take('(')) {
                double value = expression();
                skip();
                if (!take(')')) {
                    throw new IllegalArgumentException("Missing )");
                }
                return value;
            }
            if (take('\u221a')) {
                return Math.sqrt(unary());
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
