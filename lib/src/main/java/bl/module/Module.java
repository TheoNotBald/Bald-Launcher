package bl.module;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import bl.Bl;
import bl.rotation.RotationManager;

public abstract class Module {

    public final String name;
    public final String title;
    public final String description;
    public final Category category;
    public final boolean singleplayerOnly;
    public final List<Setting> settings = new ArrayList<>();
    public boolean enabled;
    public int keybind;

    protected Module(String name, Category category) {
        this(name, category, false);
    }

    protected Module(String name, Category category, boolean singleplayerOnly) {
        this.name = name;
        this.title = titleOf(name);
        this.description = DESCRIPTIONS.getOrDefault(name, "");
        this.category = category;
        this.singleplayerOnly = singleplayerOnly;
    }

    protected Setting setting(Setting setting) {
        settings.add(setting);
        return setting;
    }

    public void toggle() {
        if (enabled) {
            disable();
        } else {
            enable();
        }
    }

    public void enable() {
        if (enabled) {
            return;
        }
        enabled = true;
        Module previous = Bl.activate(this);
        try {
            onEnable();
        } catch (Throwable t) {
            fail(t);
        } finally {
            Bl.restoreActive(previous);
        }
    }

    public void disable() {
        if (!enabled) {
            return;
        }
        enabled = false;
        Module previous = Bl.activate(this);
        try {
            onDisable();
        } catch (Throwable t) {
            Bl.reportFailure(name + " disable", t);
        } finally {
            Bl.restoreActive(previous);
        }
    }

    public void fail(Throwable error) {
        if (!enabled) {
            Bl.reportFailure(name, error);
            return;
        }
        enabled = false;
        Module previous = Bl.activate(this);
        try {
            onDisable();
        } catch (Throwable cleanupError) {
            error.addSuppressed(cleanupError);
        } finally {
            Bl.restoreActive(previous);
        }
        Bl.reportFailure(name, error);
    }

    @Deprecated
    public void disableQuietly() {
        enabled = false;
    }

    public void tick() {
        if (enabled && !runsAfterVanillaTick()) {
            onTick();
        }
    }

    public void tickPost() {
        if (enabled && runsAfterVanillaTick()) {
            onTick();
        }
    }

    /**
     * A raw key press with no screen open. Modules that bind their own action
     * key (not the module on/off key) return true so the press is consumed.
     */
    public boolean onKeyPressed(int key) {
        return false;
    }

    public final boolean isAvailable() {
        return true;
    }

    protected void onEnable() {
    }

    protected void onDisable() {
    }

    protected void onUnavailable() {
    }

    protected boolean runsAfterVanillaTick() {
        return false;
    }

    protected abstract void onTick();

    protected RotationManager rotations() {
        return Bl.rotations();
    }

    public String label() {
        return title;
    }

    private static String titleOf(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        StringBuilder result = new StringBuilder(value.length() + 4);
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (index > 0 && Character.isUpperCase(character)) {
                char previous = value.charAt(index - 1);
                if (Character.isLowerCase(previous) || Character.isDigit(previous)) {
                    result.append(' ');
                }
            }
            result.append(character);
        }
        return result.toString();
    }

    private static final Map<String, String> DESCRIPTIONS = Map.ofEntries(
            Map.entry("AimAssist", "Automatically aims at entities."),
            Map.entry("AutoClicker", "Automatically clicks while you hold attack."),
            Map.entry("AutoShield", "Automatically raises your shield."),
            Map.entry("ShieldImportance", "Gives the offhand shield priority over selected main-hand items."),
            Map.entry("AttributeSwap", "Swaps hotbar items around an attack so their attributes apply, with a two-slot key swap and spear dash."),
            Map.entry("AutoStun", "Double-hits a raised shield with an axe. Super Real aims, clicks and places the web like a player."),
            Map.entry("AutoStunSlam", "Axe shield-break followed by a falling mace smash."),
            Map.entry("AutoKbDisplace", "Turns your own sprint hit's knockback to the side with a mouse flick."),
            Map.entry("CrystalAura", "Places and detonates end crystals with vanilla damage estimates."),
            Map.entry("AutoTrap", "Builds a block trap around a nearby target."),
            Map.entry("CrystalOptimizer", "Attacks crystals instantly and clears the place delay."),
            Map.entry("AnchorAura", "Places, charges and detonates respawn anchors."),
            Map.entry("AutoWeapon", "Finds the best weapon in your hotbar."),
            Map.entry("BowAim", "Automatically aims your bow."),
            Map.entry("Criticals", "Performs critical attacks."),
            Map.entry("GhostLog", "Marks the exact spot where a player disconnects."),
            Map.entry("Hitboxes", "Expands entity hitboxes within the reach budget."),
            Map.entry("KillAura", "Attacks entities around you."),
            Map.entry("MaceKill", "Spoofs a high fall for a one-shot mace hit."),
            Map.entry("MaceDMG", "Multiplies the spoofed mace fall damage."),
            Map.entry("Reach", "Extends your reach, including through walls."),
            Map.entry("TriggerBot", "Attacks the entity you are looking at."),
            Map.entry("Velocity", "Reduces or removes knockback."),
            Map.entry("AutoArmor", "Automatically equips the best armor."),
            Map.entry("AutoTotem", "Automatically equips a totem in your offhand."),
            Map.entry("AirJump", "Lets you jump in mid-air."),
            Map.entry("AntiWeb", "Prevents cobwebs from slowing you down."),
            Map.entry("AutoSwim", "Automatically swims."),
            Map.entry("FastLadder", "Climbs ladders faster."),
            Map.entry("Flight", "Allows you to fly."),
            Map.entry("Jesus", "Keeps you on the surface of water."),
            Map.entry("LongJump", "Jumps farther."),
            Map.entry("NoFall", "Prevents fall damage."),
            Map.entry("NoJumpDelay", "Removes the jump cooldown."),
            Map.entry("NoSlow", "Prevents items from slowing you down."),
            Map.entry("NoClip", "Lets you move through blocks client-side."),
            Map.entry("ElytraSpeed", "Flies faster while gliding."),
            Map.entry("Scaffold", "Places blocks under your feet while walking."),
            Map.entry("Bridger", "Places blocks ahead while you bridge and stops at edges."),
            Map.entry("InventoryMove", "Lets you move while an inventory or container is open."),
            Map.entry("GhostBlock", "Places a client-side block that vanishes after a moment."),
            Map.entry("ReverseStep", "Pulls you down quickly."),
            Map.entry("SafeWalk", "Prevents you from walking off edges."),
            Map.entry("Speed", "Makes you move faster."),
            Map.entry("Spider", "Climbs walls."),
            Map.entry("Sprint", "Automatically sprints."),
            Map.entry("Step", "Allows you to step up blocks."),
            Map.entry("AutoDrainBucket", "Drains finite water that players place by filling an empty bucket; ignores natural and infinite water."),
            Map.entry("AutoDrainWeb", "Drains finite water that players place by replacing the source with a cobweb; ignores natural and infinite water."),
            Map.entry("AntiHunger", "Slows hunger loss by hiding your sprint and ground state from the server; best on vanilla servers."),
            Map.entry("AutoEat", "Automatically eats food."),
            Map.entry("FastEat", "Eats food faster with extra movement packets."),
            Map.entry("AutoFish", "Automatically fishes."),
            Map.entry("PotionSaver", "Pauses the client effect timer while standing still."),
            Map.entry("AutoLoot", "Automatically collects loot."),
            Map.entry("ChestStealer", "Takes items out of open chests with optional filters."),
            Map.entry("AutoFillHand", "Refills your held stack from your inventory."),
            Map.entry("AutoRespawn", "Automatically respawns."),
            Map.entry("AutoTool", "Automatically selects the best tool."),
            Map.entry("BlockESP", "Highlights blocks."),
            Map.entry("ESP", "Highlights entities."),
            Map.entry("ItemESP", "Highlights items."),
            Map.entry("InventoryHud", "Shows other players' held, armor and offhand items above their heads."),
            Map.entry("Nametags", "Renders better nametags."),
            Map.entry("Freecam", "Detaches the camera and flies it with WASD, Space and Shift; the player stays put."),
            Map.entry("FreeLook", "Turns the camera without turning the player; aim and movement stay unchanged."),
            Map.entry("Tracers", "Draws lines to entities."),
            Map.entry("AutoFarm", "Automatically farms crops."),
            Map.entry("AutoMine", "Automatically mines blocks."),
            Map.entry("AutoReplant", "Replants crops."),
            Map.entry("FastPlace", "Places blocks faster."),
            Map.entry("SpeedMine", "Mines blocks faster."),
            Map.entry("TreeFeller", "Breaks entire trees."),
            Map.entry("FastBreak", "Breaks blocks faster."),
            Map.entry("Macros", "Sends your own chat commands from configurable keys."),
            Map.entry("AutoChatGame", "Answers math, typing, word, fill-in, decode, trivia and multiple-choice chat games, and types the answer in chat like a player."),
            Map.entry("BotBook", "Fills and signs books in your hotbar."),
            Map.entry("PingSpoof", "Adds delay to keep-alive replies to raise ping."),
            Map.entry("AntiAfk", "Moves slightly to avoid AFK timeouts and rejoins after a disconnect."),
            Map.entry("Timer", "Changes the game speed."),
            Map.entry("AutoWalk", "Automatically walks forward."),
            Map.entry("AutoJump", "Automatically jumps."),
            Map.entry("HoldSneak", "Holds the sneak key."),
            Map.entry("HoldSprint", "Holds the sprint key."),
            Map.entry("HoldUse", "Holds the use key."));
}
