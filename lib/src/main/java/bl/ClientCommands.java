package bl;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.tree.RootCommandNode;

import bl.mc.Packets;
import bl.mc.Reflect;
import bl.mc.Worlds;
import bl.module.Module;
import bl.util.KeyNames;

/**
 * Client-side {@code /baldclient} commands. The packet hook calls
 * {@link #handle(String)} before a chat or slash-command packet is signed, so
 * these commands work on every server without it knowing the prefix.
 */
public final class ClientCommands {

    private static final Map<String, String> ANTICHEATS = new LinkedHashMap<>();
    private static final Map<String, String> PLUGINS = new LinkedHashMap<>();
    private static final Set<String> VANILLA = Set.of(
            "advancement", "attribute", "ban", "ban-ip", "banlist", "bossbar", "clear", "clone",
            "damage", "data", "datapack", "debug", "defaultgamemode", "deop", "dialog", "difficulty",
            "effect", "enchant", "execute", "experience", "fill", "fillbiome", "forceload", "function",
            "gamemode", "gamerule", "give", "help", "item", "jfr", "kick", "kill", "list", "locate",
            "loot", "me", "msg", "op", "pardon", "particle", "perf", "place", "playsound", "profile",
            "publish", "random", "recipe", "reload", "return", "ride", "save-all", "save-off",
            "save-on", "say", "schedule", "scoreboard", "seed", "setblock", "setidletimeout",
            "setworldspawn", "spawnpoint", "spectate", "spreadplayers", "stop", "stopsound", "summon",
            "tag", "team", "teammsg", "teleport", "tell", "tellraw", "test", "tick", "time", "title",
            "tm", "tp", "transfer", "trigger", "wardenwarning", "waypoint", "whitelist", "worldborder",
            "xp");

    static {
        anticheat("grim", "GrimAC");
        anticheat("grimac", "GrimAC");
        anticheat("vulcan", "Vulcan");
        anticheat("matrix", "Matrix");
        anticheat("spartan", "Spartan");
        anticheat("nocheatplus", "NoCheatPlus");
        anticheat("ncp", "NoCheatPlus");
        anticheat("aac", "AAC");
        anticheat("verus", "Verus");
        anticheat("polar", "Polar");
        anticheat("karhu", "Karhu");
        anticheat("intave", "Intave");
        anticheat("reflex", "Reflex");
        anticheat("buzz", "Buzz");
        anticheat("watchdog", "Watchdog");
        anticheat("sentinel", "Sentinel");
        anticheat("themis", "Themis");
        anticheat("negativity", "Negativity");
        anticheat("horizon", "Horizon");
        anticheat("lightning", "Lightning");
        anticheat("frequency", "Frequency");
        anticheat("echo", "Echo");
        anticheat("kauri", "Kauri");
        anticheat("medusa", "Medusa");
        anticheat("eris", "Eris");

        plugin("essentials", "Essentials");
        plugin("worldguard", "WorldGuard");
        plugin("worldedit", "WorldEdit");
        plugin("luckperms", "LuckPerms");
        plugin("vault", "Vault");
        plugin("citizens", "Citizens");
        plugin("deluxemenus", "DeluxeMenus");
        plugin("shopgui", "ShopGUI+");
        plugin("placeholderapi", "PlaceholderAPI");
        plugin("viaversion", "ViaVersion");
        plugin("viabackwards", "ViaBackwards");
        plugin("geyser", "Geyser");
        plugin("floodgate", "Floodgate");
        plugin("protocollib", "ProtocolLib");
        plugin("simplevoicechat", "Simple Voice Chat");
        plugin("voicechat", "Simple Voice Chat");
        plugin("dynmap", "Dynmap");
        plugin("bluemap", "BlueMap");
        plugin("squaremap", "squaremap");
        plugin("griefprevention", "GriefPrevention");
        plugin("towny", "Towny");
        plugin("factions", "Factions");
        plugin("mcmmo", "mcMMO");
        plugin("jobs", "Jobs");
        plugin("chestshop", "ChestShop");
        plugin("auctionhouse", "AuctionHouse");
        plugin("cratesplus", "CratesPlus");
        plugin("excellentcrates", "ExcellentCrates");
        plugin("holographicdisplays", "HolographicDisplays");
        plugin("premiumvanish", "PremiumVanish");
        plugin("supervanish", "SuperVanish");
        plugin("ultracosmetics", "UltraCosmetics");
        plugin("treeassist", "TreeAssist");
        plugin("coreprotect", "CoreProtect");
        plugin("litebans", "LiteBans");
        plugin("advancedban", "AdvancedBan");
        plugin("spark", "spark");
        plugin("plan", "Plan");
    }

    private ClientCommands() {
    }

    private static void anticheat(String key, String label) {
        ANTICHEATS.put(key, label);
    }

    private static void plugin(String key, String label) {
        PLUGINS.put(key, label);
    }

    /** True when this message is one of our commands and must not be sent. */
    public static boolean handle(String message) {
        String body = bodyOf(message);
        if (body == null) {
            return false;
        }
        // After /baldclient destroy the client is inert: swallow its own
        // commands so nothing runs and nothing leaks into server chat.
        if (Bl.isDestroyed()) {
            return true;
        }
        try {
            execute(body);
        } catch (Throwable error) {
            Bl.reportFailure("Client command", error);
            Bl.chat("\u00a7cBald command failed: " + error.getMessage());
        }
        return true;
    }

    /** Returns the command body for a client message, or null if it is not ours. */
    public static String bodyOf(String message) {
        if (message == null) {
            return null;
        }
        String trimmed = message.trim();
        if (startsWith(trimmed, "/baldclient")) {
            return trimmed.substring("/baldclient".length()).trim();
        }
        if (startsWith(trimmed, "/bald client")) {
            return trimmed.substring("/bald client".length()).trim();
        }
        if (startsWith(trimmed, ".baldclient")) {
            return trimmed.substring(".baldclient".length()).trim();
        }
        if (startsWith(trimmed, ".bald client")) {
            return trimmed.substring(".bald client".length()).trim();
        }
        if (startsWith(trimmed, ".bald")) {
            return trimmed.substring(".bald".length()).trim();
        }
        if (trimmed.equalsIgnoreCase("/vclip") || startsWith(trimmed, "/vclip ")) {
            return "vclip " + trimmed.substring("/vclip".length()).trim();
        }
        if (trimmed.equalsIgnoreCase("/hclip") || startsWith(trimmed, "/hclip ")) {
            return "hclip " + trimmed.substring("/hclip".length()).trim();
        }
        if (trimmed.equalsIgnoreCase(".vclip") || startsWith(trimmed, ".vclip ")) {
            return "vclip " + trimmed.substring(".vclip".length()).trim();
        }
        if (trimmed.equalsIgnoreCase(".hclip") || startsWith(trimmed, ".hclip ")) {
            return "hclip " + trimmed.substring(".hclip".length()).trim();
        }
        return null;
    }

    /** Root name shown by tab completion; execution stays in the packet hook. */
    private static final String NAME = "baldclient";
    /** Top-level names offered once {@code /baldclient } is typed. */
    private static final List<String> SUGGESTIONS = List.of(
            "help", "server", "bind", "toggle", "vclip", "hclip", "list", "gui", "destroy");
    private static Object installedPlayer;
    private static Object installedDispatcher;
    private static Object scannedPlayer;
    private static boolean commandEntryUnavailable;

    /**
     * Puts a literal {@code /baldclient} into the client's command tree so the
     * chat box offers it. The node has no executor: pressing enter still sends
     * the text through {@code ClientPacketListener}, where the packet hook
     * cancels it and runs {@link #handle(String)}. Without this the command only
     * worked when typed out in full, because a packet hook never appears in
     * tab completion.
     *
     * <p>Called from the client tick; the tree is only touched again when a new
     * connection brings a new dispatcher instance.</p>
     */
    public static void installCommandEntry() {
        if (commandEntryUnavailable || Bl.isDestroyed()) {
            return;
        }
        try {
            Object player = Reflect.player();
            if (player == null) {
                installedPlayer = null;
                installedDispatcher = null;
                scannedPlayer = null;
                return;
            }
            Object dispatcher = dispatcherFor(player);
            if (!(dispatcher instanceof CommandDispatcher<?>)) {
                // The broad scan runs once per connection, never per tick.
                if (player == scannedPlayer) {
                    return;
                }
                scannedPlayer = player;
                dispatcher = scanForDispatcher(player);
            }
            if (!(dispatcher instanceof CommandDispatcher<?>)) {
                installedPlayer = null;
                installedDispatcher = null;
                return;
            }
            if (dispatcher == installedDispatcher) {
                return;
            }
            @SuppressWarnings("unchecked")
            CommandDispatcher<Object> commands = (CommandDispatcher<Object>) dispatcher;
            RootCommandNode<Object> root = commands.getRoot();
            if (root.getChild(NAME) == null) {
                LiteralArgumentBuilder<Object> node = LiteralArgumentBuilder.literal(NAME);
                for (String name : SUGGESTIONS) {
                    node.then(LiteralArgumentBuilder.literal(name));
                }
                root.addChild(node.build());
            }
            installedPlayer = player;
            installedDispatcher = dispatcher;
        } catch (Throwable t) {
            // A different brigadier shape must never break the client; fall back
            // to typing the command out in full.
            commandEntryUnavailable = true;
        }
    }

    /**
     * Finds the command tree of a connection. The mapping name of the client
     * packet listener differs between game versions, so the fallback walks the
     * player's fields and takes the first object that owns a dispatcher.
     */
    private static Object dispatcherFor(Object player) {
        return dispatcherOf(Reflect.fieldOfType(player,
                "net/minecraft/client/multiplayer/ClientPacketListener"));
    }

    /** Broad once-per-connection scan; only used when the name lookup misses. */
    private static Object scanForDispatcher(Object player) {
        for (Class<?> type = player.getClass(); type != null && type != Object.class;
                type = type.getSuperclass()) {
            for (java.lang.reflect.Field field : type.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                try {
                    field.setAccessible(true);
                    Object value = field.get(player);
                    if (value == null || value == player) {
                        continue;
                    }
                    Object found = dispatcherOf(value);
                    if (found != null) {
                        return found;
                    }
                } catch (Throwable ignored) {
                    // A field that refuses access is simply not the connection.
                }
            }
        }
        return null;
    }

    /** Finds a command tree by type, so no mapping name is needed. */
    private static Object dispatcherOf(Object listener) {
        if (listener == null) {
            return null;
        }
        Object typed = Reflect.fieldOfType(listener, "com.mojang.brigadier.CommandDispatcher");
        if (typed != null) {
            return typed;
        }
        for (Class<?> type = listener.getClass(); type != null && type != Object.class;
                type = type.getSuperclass()) {
            for (java.lang.reflect.Field field : type.getDeclaredFields()) {
                if (!field.getType().getName().endsWith("CommandDispatcher")) {
                    continue;
                }
                try {
                    field.setAccessible(true);
                    return field.get(listener);
                } catch (Throwable ignored) {
                    return null;
                }
            }
        }
        return null;
    }

    /** Takes the suggestion entry back out, so {@code destroy} leaves no trace. */
    public static void removeCommandEntry() {
        Object dispatcher = installedDispatcher;
        installedPlayer = null;
        installedDispatcher = null;
        scannedPlayer = null;
        if (!(dispatcher instanceof CommandDispatcher<?>)) {
            return;
        }
        try {
            @SuppressWarnings("unchecked")
            RootCommandNode<Object> root = ((CommandDispatcher<Object>) dispatcher).getRoot();
            Object node = root.getChild(NAME);
            if (node != null) {
                root.getChildren().remove(node);
            }
        } catch (Throwable ignored) {
            // Nothing to clean up if the tree was replaced already.
        }
    }

    private static void execute(String body) {
        if (body.isEmpty()) {
            help();
            return;
        }
        String[] parts = body.split("\\s+");
        String command = parts[0].toLowerCase(Locale.ROOT);
        switch (command) {
            case "help", "?" -> help();
            case "server", "plugins", "mods" -> {
                if (command.equals("server") && parts.length > 1
                        && !parts[1].equalsIgnoreCase("plugins")
                        && !parts[1].equalsIgnoreCase("mods")) {
                    Bl.chat("\u00a7cUsage: /baldclient server plugins");
                } else {
                    scanServer();
                }
            }
            case "bind" -> bind(parts);
            case "toggle", "t" -> toggle(parts);
            case "vclip" -> vclip(parts);
            case "hclip" -> hclip(parts);
            case "list", "modules" -> listModules();
            case "gui", "menu" -> {
                Bl.requestMenu();
                Bl.chat("\u00a7aOpening Bald Client menu.");
            }
            case "destroy", "kill", "unload", "panic" -> Bl.destroy();
            default -> Bl.chat("\u00a7cUnknown Bald command. Use \u00a7f/baldclient help\u00a7c.");
        }
    }

    private static void help() {
        Bl.chat("\u00a78\u00a7m--------------------------------");
        Bl.chat("\u00a7bBald Client \u00a77commands");
        Bl.chat("\u00a7f/baldclient server plugins \u00a77- scan plugins, mods and anticheats");
        Bl.chat("\u00a7f/baldclient bind <module> <key> \u00a77- bind a module");
        Bl.chat("\u00a7f/baldclient toggle <module> \u00a77- toggle a module");
        Bl.chat("\u00a7f/baldclient vclip <blocks> \u00a77- teleport vertically");
        Bl.chat("\u00a7f/baldclient hclip <blocks> \u00a77- teleport horizontally");
        Bl.chat("\u00a7f/baldclient list \u00a77- list modules");
        Bl.chat("\u00a7f/baldclient gui \u00a77- open the ClickGUI");
        Bl.chat("\u00a7f/baldclient destroy \u00a77- shut down Bald Client until restart");
        Bl.chat("\u00a78\u00a7m--------------------------------");
    }

    private static void bind(String[] parts) {
        if (parts.length < 3) {
            Bl.chat("\u00a7cUsage: /baldclient bind <module> <key>");
            return;
        }
        String keyName = parts[parts.length - 1];
        String moduleName = String.join(" ", java.util.Arrays.copyOfRange(parts, 1, parts.length - 1));
        Module module = findModule(moduleName);
        if (module == null) {
            Bl.chat("\u00a7cNo module named \u00a7f" + moduleName + "\u00a7c.");
            return;
        }
        int key = KeyNames.parse(keyName);
        if (key < 0) {
            Bl.chat("\u00a7cUnknown key \u00a7f" + keyName + "\u00a7c. Try a letter, F1-F12 or RIGHT SHIFT.");
            return;
        }
        module.keybind = key;
        Bl.saveConfiguration();
        Bl.chat("\u00a7aBound \u00a7f" + module.label() + " \u00a7ato \u00a7f"
                + KeyNames.label(key) + "\u00a7a.");
    }

    private static void toggle(String[] parts) {
        if (parts.length < 2) {
            Bl.chat("\u00a7cUsage: /baldclient toggle <module>");
            return;
        }
        String name = String.join(" ", java.util.Arrays.copyOfRange(parts, 1, parts.length));
        Module module = findModule(name);
        if (module == null) {
            Bl.chat("\u00a7cNo module named \u00a7f" + name + "\u00a7c.");
            return;
        }
        module.toggle();
        Bl.saveConfiguration();
        Bl.chat("\u00a77" + module.label() + " \u00a7f" + (module.enabled ? "enabled" : "disabled")
                + "\u00a77.");
    }

    private static void vclip(String[] parts) {
        if (parts.length < 2) {
            Bl.chat("\u00a7cUsage: /baldclient vclip <blocks>");
            return;
        }
        double blocks = number(parts[1]);
        if (!Double.isFinite(blocks) || Math.abs(blocks) > 100.0) {
            Bl.chat("\u00a7cVClip distance must be between -100 and 100.");
            return;
        }
        teleport(0.0, blocks, 0.0);
        Bl.chat("\u00a7aVClip \u00a7f" + fmt(blocks) + "\u00a7a.");
    }

    private static void hclip(String[] parts) {
        if (parts.length < 2) {
            Bl.chat("\u00a7cUsage: /baldclient hclip <blocks>");
            return;
        }
        double blocks = number(parts[1]);
        if (!Double.isFinite(blocks) || Math.abs(blocks) > 100.0) {
            Bl.chat("\u00a7cHClip distance must be between -100 and 100.");
            return;
        }
        double yaw = Math.toRadians(Reflect.yaw());
        teleport(-Math.sin(yaw) * blocks, 0.0, Math.cos(yaw) * blocks);
        Bl.chat("\u00a7aHClip \u00a7f" + fmt(blocks) + "\u00a7a.");
    }

    private static void teleport(double dx, double dy, double dz) {
        Object player = Reflect.player();
        if (player == null) {
            Bl.chat("\u00a7cNot in a world.");
            return;
        }
        double x = Worlds.coordinate(player, "getX", "x") + dx;
        double y = Worlds.coordinate(player, "getY", "y") + dy;
        double z = Worlds.coordinate(player, "getZ", "z") + dz;
        if (!Reflect.invoke(player, "setPosition", x, y, z)) {
            Reflect.invoke(player, "setPos", x, y, z);
        }
        Reflect.setField(player, "fallDistance", 0.0f);
        Object collision = Reflect.getField(player, "horizontalCollision");
        Packets.send(Packets.position(x, y, z, false,
                collision instanceof Boolean value && value));
    }

    private static void listModules() {
        StringBuilder builder = new StringBuilder("\u00a7bModules: \u00a7f");
        List<Module> modules = Bl.modules();
        for (int index = 0; index < modules.size(); index++) {
            Module module = modules.get(index);
            if (index > 0) {
                builder.append("\u00a77, \u00a7f");
            }
            builder.append(module.enabled ? "\u00a7a" : "").append(module.name);
        }
        Bl.chat(builder.toString());
    }

    private static Module findModule(String name) {
        String wanted = normalizeName(name);
        Module prefix = null;
        for (Module module : Bl.modules()) {
            String candidate = normalizeName(module.name);
            if (candidate.equals(wanted) || normalizeName(module.label()).equals(wanted)) {
                return module;
            }
            if (prefix == null && candidate.startsWith(wanted)) {
                prefix = module;
            }
        }
        return prefix;
    }

    private static String normalizeName(String name) {
        return name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    /** Server software a brand string can name. */
    private static final Map<String, String> SERVER_SOFTWARE = Map.ofEntries(
            Map.entry("purpur", "Purpur"),
            Map.entry("paper", "Paper"),
            Map.entry("spigot", "Spigot"),
            Map.entry("bukkit", "Bukkit"),
            Map.entry("craftbukkit", "CraftBukkit"),
            Map.entry("vanilla", "Vanilla"),
            Map.entry("fabric", "Fabric"),
            Map.entry("forge", "Forge"),
            Map.entry("neoforge", "NeoForge"),
            Map.entry("quilt", "Quilt"),
            Map.entry("velocity", "Velocity"),
            Map.entry("bungeecord", "BungeeCord"),
            Map.entry("waterfall", "Waterfall"));

    /**
     * Command aliases distinctive enough to name their plugin on their own. A
     * single letter is never listed: {@code /e} or {@code /w} are shared by so
     * many plugins that matching them names every plugin in the table.
     */
    private static final Map<String, String[]> COMMAND_ALIASES = Map.ofEntries(
            Map.entry("worldguard", new String[] {"wg", "rg", "region", "regions"}),
            Map.entry("worldedit", new String[] {"we", "wand"}),
            Map.entry("luckperms", new String[] {"lp", "perms", "permissions"}),
            Map.entry("citizens", new String[] {"npc", "npcs"}),
            Map.entry("shopgui", new String[] {"shopguiplus", "sgp"}),
            Map.entry("essentials", new String[] {"essentialsx", "ess", "eco", "pay"}),
            Map.entry("viaversion", new String[] {"vv"}),
            Map.entry("griefprevention", new String[] {"gp"}),
            Map.entry("mcmmo", new String[] {"mcc"}),
            Map.entry("coreprotect", new String[] {"co"}),
            Map.entry("litebans", new String[] {"lb"}),
            Map.entry("dynmap", new String[] {"dmap"}));

    private static final String[] NO_ALIASES = new String[0];

    /**
     * Reports what this server actually exposed to the client: its software
     * brand, the plugins named by the command tree, and the names the tab list
     * header/footer or chat mention. Every match needs direct evidence, so a
     * server that hides its plugins reports nothing instead of guessing.
     */
    private static void scanServer() {
        Object minecraft = Reflect.instance();
        Object listener = minecraft == null ? null : Reflect.call(minecraft, "getNetworkHandler");
        if (listener == null && minecraft != null) {
            listener = Reflect.fieldOfType(minecraft,
                    "net/minecraft/client/multiplayer/ClientPacketListener");
        }
        if (listener == null) {
            Bl.chat("\u00a7cNot connected to a server.");
            return;
        }
        Object brandValue = Reflect.getField(listener, "serverBrand");
        if (!(brandValue instanceof String)) {
            brandValue = Reflect.call(listener, "serverBrand");
        }
        String brand = text(brandValue);
        String header = text(Reflect.call(listener, "getPlayerListHeader"));
        String footer = text(Reflect.call(listener, "getPlayerListFooter"));
        List<String> commands = commandPrefixes(listener);
        AgentLog.info("[Bald Agent] Server scan: brand=" + brand + " commands=" + commands.size());

        // Only whole words count as text evidence. Substring matching is what
        // used to list every known anticheat on every server.
        Set<String> words = new LinkedHashSet<>();
        addWords(words, brand);
        addWords(words, header);
        addWords(words, footer);
        addWords(words, recentChat());

        Set<String> names = new LinkedHashSet<>();
        Set<String> spaces = new LinkedHashSet<>();
        for (String raw : commands) {
            if (raw == null) {
                continue;
            }
            String command = raw.trim().toLowerCase(Locale.ROOT);
            if (command.isEmpty()) {
                continue;
            }
            int colon = command.indexOf(':');
            if (colon > 0) {
                spaces.add(command.substring(0, colon));
                command = command.substring(colon + 1);
            }
            if (!command.isBlank()) {
                names.add(command);
            }
        }

        List<String> anticheats = detect(ANTICHEATS, words, names, spaces);
        List<String> plugins = detect(PLUGINS, words, names, spaces);
        String software = softwareOf(brand);

        Bl.chat("\u00a78\u00a7m--------------------------------");
        Bl.chat("\u00a7bBald Client \u00a77server scan");
        Bl.chat("\u00a77Software: \u00a7f" + (software == null ? "not exposed" : software));
        if (words.contains("velocity") || spaces.contains("velocity")) {
            Bl.chat("\u00a7cVelocity proxy \u00a77- the backend can hide its plugins.");
        }
        if (anticheats.isEmpty()) {
            Bl.chat("\u00a7cAnticheats: \u00a77none exposed to the client.");
        } else {
            Bl.chat("\u00a7cAnticheats: \u00a7f" + String.join(", ", anticheats));
        }
        if (plugins.isEmpty()) {
            Bl.chat("\u00a7aPlugins: \u00a77none exposed to the client.");
        } else {
            Bl.chat("\u00a7aPlugins: \u00a7f" + String.join(", ", plugins));
        }
        List<String> other = otherCommands(names);
        if (!other.isEmpty()) {
            Bl.chat("\u00a77Other plugin commands: \u00a7f" + String.join(", ", other));
        }
        Bl.chat("\u00a77Only commands, chat and tab text can reveal a plugin;"
                + " libraries like Vault never show up.");
        Bl.chat("\u00a78\u00a7m--------------------------------");
    }

    private static List<String> detect(Map<String, String> table, Set<String> words,
            Set<String> names, Set<String> spaces) {
        List<String> found = new ArrayList<>();
        Set<String> labels = new LinkedHashSet<>();
        for (Map.Entry<String, String> entry : table.entrySet()) {
            String key = entry.getKey();
            boolean text = key.length() >= 5 && words.contains(key);
            if (text || names.contains(key) || spaces.contains(key)
                    || aliased(key, names) || aliased(key, spaces)) {
                if (labels.add(entry.getValue())) {
                    found.add(entry.getValue());
                }
            }
        }
        return found;
    }

    private static boolean aliased(String key, Set<String> commands) {
        for (String alias : COMMAND_ALIASES.getOrDefault(key, NO_ALIASES)) {
            if (commands.contains(alias)) {
                return true;
            }
        }
        return false;
    }

    private static boolean knownCommand(String command) {
        if (ANTICHEATS.containsKey(command) || PLUGINS.containsKey(command)) {
            return true;
        }
        for (String[] aliases : COMMAND_ALIASES.values()) {
            for (String alias : aliases) {
                if (alias.equals(command)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Custom commands that no known plugin claims, as a hint to what else runs. */
    private static List<String> otherCommands(Set<String> names) {
        List<String> other = new ArrayList<>();
        for (String command : names) {
            if (command.length() < 3 || VANILLA.contains(command) || command.equals(NAME)
                    || knownCommand(command) || !command.matches("[a-z0-9_.-]+")) {
                continue;
            }
            other.add(command);
            if (other.size() == 12) {
                other.add("...");
                break;
            }
        }
        return other;
    }

    private static String softwareOf(String brand) {
        if (brand == null || brand.isBlank()) {
            return null;
        }
        List<String> parts = new ArrayList<>();
        for (String token : tokens(brand)) {
            String label = SERVER_SOFTWARE.get(token);
            if (label != null && !parts.contains(label)) {
                parts.add(label);
            }
        }
        return parts.isEmpty() ? brand : String.join(" + ", parts);
    }

    private static void addWords(Set<String> words, String text) {
        if (text == null) {
            return;
        }
        for (String token : tokens(text)) {
            if (token.length() >= 3) {
                words.add(token);
            }
        }
    }

    private static List<String> tokens(String text) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        String lower = text.toLowerCase(Locale.ROOT);
        for (int index = 0; index < lower.length(); index++) {
            char c = lower.charAt(index);
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) {
                current.append(c);
            } else if (current.length() > 0) {
                tokens.add(current.toString());
                current.setLength(0);
            }
        }
        if (current.length() > 0) {
            tokens.add(current.toString());
        }
        return tokens;
    }

    /**
     * Reads the client chat HUD directly so a plugin that only ever appears in
     * a join/announcement line is still recognised. A Velocity proxy can hide
     * the backend command tree, but it cannot rewrite chat that the backend
     * already sent through it.
     */
    private static String recentChat() {
        Object minecraft = Reflect.instance();
        Object hud = minecraft == null ? null
                : Reflect.fieldOfType(minecraft, "net/minecraft/client/gui/hud/InGameHud");
        Object chat = hud == null ? null : Reflect.call(hud, "getChatHud");
        Object raw = chat == null ? null : Reflect.getField(chat, "field_2061");
        if (!(raw instanceof List<?> lines)) {
            return "";
        }
        StringBuilder builder = new StringBuilder();
        int start = Math.max(0, lines.size() - 120);
        for (int index = start; index < lines.size(); index++) {
            Object line = lines.get(index);
            Object content = line == null ? null : Reflect.call(line, "content");
            Object value = content == null ? null : Reflect.call(content, "getString");
            if (value instanceof String text) {
                // The scan's own output must never feed the next scan, or one
                // run would teach the next one every name it printed.
                if (ownLine(text)) {
                    continue;
                }
                builder.append(text).append(' ');
            }
        }
        return builder.toString();
    }

    private static boolean ownLine(String text) {
        return text.contains("Bald Client")
                || text.contains("Anticheats:")
                || text.contains("Plugins:")
                || text.contains("Other plugin commands:")
                || text.contains("Velocity proxy")
                || text.contains("libraries like Vault")
                || text.contains("Software:");
    }

    /**
     * Every literal the server exposed, as the client sees them. The accessor
     * for the command tree was renamed between versions, so the dispatcher is
     * located by type and the names are read from {@code getAllPrefixes} with a
     * walk of the root's children as the fallback.
     */
    private static List<String> commandPrefixes(Object listener) {
        List<String> result = new ArrayList<>();
        Object dispatcher = dispatcherOf(listener);
        if (dispatcher == null) {
            return result;
        }
        Object prefixes = Reflect.call(dispatcher, "getAllPrefixes");
        if (prefixes instanceof Iterable<?> iterable) {
            for (Object prefix : iterable) {
                if (prefix != null) {
                    result.add(prefix.toString());
                }
            }
        }
        if (!result.isEmpty()) {
            return result;
        }
        Object root = Reflect.call(dispatcher, "getRoot");
        Object children = root == null ? null : Reflect.call(root, "getChildren");
        if (children instanceof Iterable<?> iterable) {
            for (Object child : iterable) {
                Object name = child == null ? null : Reflect.call(child, "getName");
                if (name instanceof String value && !value.isBlank()) {
                    result.add(value);
                }
            }
        }
        return result;
    }

    private static String text(Object component) {
        if (component == null) {
            return null;
        }
        Object value = Reflect.call(component, "getString");
        return value instanceof String string ? string : component.toString();
    }

    private static boolean startsWith(String value, String prefix) {
        return value.regionMatches(true, 0, prefix, 0, prefix.length());
    }

    private static double number(String value) {
        try {
            return Double.parseDouble(value);
        } catch (NumberFormatException ignored) {
            return Double.NaN;
        }
    }

    private static String fmt(double value) {
        return Math.abs(value - Math.rint(value)) < 0.0001
                ? Long.toString(Math.round(value)) : String.format(Locale.ROOT, "%.2f", value);
    }
}
