package bl.module.misc;

import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import bl.mc.Reflect;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;
import bl.render.ChatWatcher;

/**
 * Watches server chat for the usual chat-game prompts and answers them after a
 * configurable, slightly random reaction time.
 *
 * <p>Supported prompts: arithmetic ("what is 12 + 7"), "type/say &lt;word&gt;",
 * "reverse &lt;word&gt;" and "unscramble &lt;letters&gt;" when the answer is one
 * of the built-in common words. Ordinary chat is ignored unless it looks like a
 * game prompt.</p>
 */
public final class AutoChatGame extends Module {

    private static final Pattern MATH = Pattern.compile(
            "(-?\\d+(?:\\.\\d+)?)(\\s*[+\\-*/x\u00d7\u00f7]\\s*-?\\d+(?:\\.\\d+)?)+");
    private static final Pattern TYPE = Pattern.compile(
            "(?:type|say|write|send)\\s*(?:the\\s+word\\s*)?[:\\-]?\\s*[\"']?([a-zA-Z0-9_-]{2,32})",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern UNSCRAMBLE = Pattern.compile(
            "unscramble(?:\\s+the\\s+word)?\\s*[:\\-]?\\s*([a-zA-Z]{3,20})",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern REVERSE = Pattern.compile(
            "reverse(?:\\s+the\\s+word|\\s+this)?\\s*[:\\-]?\\s*([a-zA-Z]{2,20})",
            Pattern.CASE_INSENSITIVE);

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
            "winner", "winter", "wither", "wood", "yellow", "zombie"
    };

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
    }

    @Override
    protected void onDisable() {
        pendingAnswer = null;
        nextAnswerAt = 0L;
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
            String reply = solve(line);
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

    private String solve(String message) {
        String line = clean(message);
        String lower = line.toLowerCase(Locale.ROOT);
        if (!looksLikeGame(lower)) {
            return null;
        }
        if (reverse.getBool()) {
            Matcher matcher = REVERSE.matcher(line);
            if (matcher.find()) {
                return new StringBuilder(matcher.group(1)).reverse().toString();
            }
        }
        if (unscramble.getBool()) {
            Matcher matcher = UNSCRAMBLE.matcher(line);
            if (matcher.find()) {
                String answer = unscrambleAnswer(matcher.group(1));
                if (answer != null) {
                    return answer;
                }
            }
        }
        if (typeAnswers.getBool()) {
            Matcher matcher = TYPE.matcher(line);
            if (matcher.find()) {
                return matcher.group(1);
            }
        }
        if (solveMath.getBool()) {
            Matcher matcher = MATH.matcher(line);
            if (matcher.find()) {
                Double value = evaluate(matcher.group());
                if (value != null && Double.isFinite(value)) {
                    return format(value);
                }
            }
        }
        return null;
    }

    private static boolean looksLikeGame(String lower) {
        boolean strong = lower.contains("first to") || lower.contains("first one")
                || lower.contains("chat game") || lower.contains("unscramble")
                || lower.contains("reverse") || lower.contains("math")
                || lower.contains("solve") || lower.contains("calculate")
                || lower.contains("what is") || lower.contains("what's")
                || lower.contains("answer") || lower.contains("question")
                || lower.contains("puzzle") || lower.contains("type:")
                || lower.contains("type the word") || lower.contains("say the word")
                || lower.contains("write the word");
        if (strong) {
            return true;
        }
        boolean trigger = lower.contains("type ") || lower.contains("say ")
                || lower.contains("write ") || lower.contains("send ");
        return trigger && (lower.contains("first") || lower.contains("fast")
                || lower.contains("chat") || lower.contains("quick"));
    }

    private static boolean isHard(String line) {
        int operators = 0;
        for (char character : line.toCharArray()) {
            if (character == '+' || character == '-' || character == '*' || character == '/') {
                operators++;
            }
        }
        return line.length() > 60 || operators > 1;
    }

    private static String clean(String message) {
        return message.replaceAll("\u00a7.", "").trim();
    }

    private static String unscrambleAnswer(String letters) {
        String wanted = sort(letters.toLowerCase(Locale.ROOT));
        for (String word : WORDS) {
            if (word.length() == letters.length() && sort(word).equals(wanted)) {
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
