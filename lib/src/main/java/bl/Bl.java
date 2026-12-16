package bl;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

import bl.agent.Patcher;
import bl.event.EventBus;
import bl.event.events.AttackEvent;
import bl.event.events.BlockQueryEvent;
import bl.event.events.EyeHeightEvent;
import bl.event.events.FrameEvent;
import bl.event.events.Render2DEvent;
import bl.event.events.RenderLevelEvent;
import bl.event.events.ReceiveMotionEvent;
import bl.event.events.SendPacketEvent;
import bl.event.events.SendPositionEvent;
import bl.event.events.SetScreenEvent;
import bl.event.events.TickEvent;
import bl.event.events.UseItemEvent;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;
import bl.module.combat.AimAssist;
import bl.module.combat.AnchorAura;
import bl.module.combat.AttributeSwap;
import bl.module.combat.AutoKbDisplace;
import bl.module.combat.AutoShield;
import bl.module.combat.AutoStun;
import bl.module.combat.AutoStunSlam;
import bl.module.combat.AutoTrap;
import bl.module.combat.AutoWeapon;
import bl.module.combat.BowAim;
import bl.module.combat.AutoClicker;
import bl.module.combat.CrystalAura;
import bl.module.combat.CrystalOptimizer;
import bl.module.combat.Criticals;
import bl.module.combat.KillAura;
import bl.module.combat.Hitboxes;
import bl.module.combat.MaceDMG;
import bl.module.combat.MaceKill;
import bl.module.combat.Reach;
import bl.module.combat.ShieldImportance;
import bl.module.combat.TriggerBot;
import bl.module.combat.Velocity;
import bl.module.movement.Flight;
import bl.module.movement.AirJump;
import bl.module.movement.Bridger;
import bl.module.movement.ElytraSpeed;
import bl.module.movement.GhostBlock;
import bl.module.movement.InventoryMove;
import bl.module.movement.NoClip;
import bl.module.movement.Scaffold;
import bl.module.movement.AntiWeb;
import bl.module.movement.AutoSwim;
import bl.module.movement.FastLadder;
import bl.module.movement.Jesus;
import bl.module.movement.FastBreak;
import bl.module.movement.LongJump;
import bl.module.movement.NoFall;
import bl.module.movement.NoJumpDelay;
import bl.module.movement.NoSlow;
import bl.module.movement.ReverseStep;
import bl.module.movement.SafeWalk;
import bl.module.movement.Speed;
import bl.module.movement.Spider;
import bl.module.movement.Sprint;
import bl.module.movement.Step;
import bl.module.movement.Timer;
import bl.module.player.AntiHunger;
import bl.module.player.AutoRespawn;
import bl.module.player.AutoArmor;
import bl.module.player.AutoDrainBucket;
import bl.module.player.AutoDrainWeb;
import bl.module.player.AutoEat;
import bl.module.player.AutoFillHand;
import bl.module.player.ChestStealer;
import bl.module.player.AutoFish;
import bl.module.player.AutoLoot;
import bl.module.player.AutoTool;
import bl.module.player.AutoTotem;
import bl.module.player.FastEat;
import bl.module.player.KeyHoldModule;
import bl.module.player.PotionSaver;
import bl.module.render.ESP;
import bl.module.render.Freecam;
import bl.module.render.FreeLook;
import bl.module.render.GhostLog;
import bl.module.render.InventoryHud;
import bl.module.render.ItemESP;
import bl.module.render.BlockESP;
import bl.module.render.Nametags;
import bl.module.render.Tracers;
import bl.module.world.FastPlace;
import bl.module.world.AutoFarm;
import bl.module.world.AutoMine;
import bl.module.world.AutoReplant;
import bl.module.world.SpeedMine;
import bl.module.world.TreeFeller;
import bl.module.misc.AntiAfk;
import bl.module.misc.AutoChatGame;
import bl.module.misc.BotBook;
import bl.module.misc.Macros;
import bl.module.misc.PingSpoof;
import bl.mc.Reflect;
import bl.mc.Types;
import bl.render.EspOverlay;
import bl.render.EspScene;
import bl.render.GuiRecord;
import bl.rotation.RotationManager;
import bl.ui.ClickGui;

public final class Bl {

    public static volatile boolean debug = Boolean.getBoolean("lib.debug");

    /** True after {@code /baldclient destroy}: every hook becomes a vanilla no-op. */
    private static volatile boolean destroyed;

    private static Bl instance;

    private final EventBus bus = new EventBus();
    private final RotationManager rotations = new RotationManager();
    private final List<Module> modules = new ArrayList<>();
    private final ClickGui gui = new ClickGui();

    private volatile Object connection;
    private volatile Object minecraft;
    private Module active;
    private boolean configurationLoaded;
    private String activeProfile = "default";
    private boolean rightShiftDown;
    private boolean pendingForeignMenu;
    private boolean menuKeyFailureReported;
    private static Method glfwGetKey;

    private Bl() {
    }

    public static void init() {
        if (instance != null) {
            return;
        }
        Bl created = new Bl();
        instance = created;
        try {
            created.register();
        } catch (RuntimeException | Error failure) {
            instance = null;
            throw failure;
        }
    }

    public static Bl get() {
        return instance;
    }

    /** True once the client has been destroyed for this game session. */
    public static boolean isDestroyed() {
        return destroyed;
    }

    public static void attach(Patcher patcher) {
    }

    public static EventBus bus() {
        return instance.bus;
    }

    public static RotationManager rotations() {
        return instance.rotations;
    }

    public static ClickGui gui() {
        return instance.gui;
    }

    public static List<Module> modules() {
        return instance.modules;
    }

    /** True while the Nametags module replaces the vanilla player name tags. */
    public static boolean hideVanillaNametags() {
        Bl bl = instance;
        if (bl == null) {
            return false;
        }
        for (Module module : bl.modules) {
            if (module instanceof Nametags nametags) {
                return nametags.enabled;
            }
        }
        return false;
    }

    public static Object connection() {
        return instance == null ? null : instance.connection;
    }

    public static Object minecraft() {
        return instance == null ? null : instance.minecraft;
    }

    public static void fault(Throwable throwable) {
        Module module = instance == null ? null : instance.active;
        if (module != null && module.enabled) {
            module.fail(throwable);
            return;
        }
        reportFailure("Agent", throwable);
    }

    /** Prints a client-side chat line; no packet is sent for it. */
    public static void chat(String message) {
        try {
            Object minecraft = Reflect.instance();
            if (minecraft == null) {
                return;
            }
            Object hud = Reflect.fieldOfType(minecraft, "net/minecraft/client/gui/hud/InGameHud");
            if (hud == null) {
                hud = Reflect.getField(minecraft, "inGameHud");
            }
            Object chat = hud == null ? null : Reflect.call(hud, "getChatHud");
            Class<?> text = Types.find("net/minecraft/text/Text");
            Object component = text == null ? null : Reflect.call(text, "literal", message);
            if (chat != null && component != null) {
                Reflect.invoke(chat, "addMessage", component);
            }
        } catch (Throwable t) {
            reportFailure("Client chat output", t);
        }
    }

    /**
     * Entry point for the outgoing-chat hook. Returning true cancels the packet.
     * {@code command} is true when the message came from ChatScreen's slash path,
     * which has already stripped the leading slash; it is restored here so
     * {@link ClientCommands} sees the same text a player typed.
     */
    public static boolean handleChatCommand(String message, boolean command) {
        String text = command && message != null && !message.startsWith("/")
                ? "/" + message
                : message;
        try {
            return ClientCommands.handle(text);
        } catch (Throwable t) {
            reportFailure("Client chat command", t);
            return text != null
                    && text.trim().toLowerCase(Locale.ROOT).startsWith("/baldclient");
        }
    }

    /** Entry point for the position-correction hook; true drops the setback. */
    public static boolean cancelPositionSetback() {
        if (destroyed) {
            return false;
        }
        try {
            bl.module.movement.NoClip noClip = bl.module.movement.NoClip.INSTANCE;
            return noClip != null && noClip.enabled && noClip.ignoresSetbacks();
        } catch (Throwable t) {
            return false;
        }
    }

    /** Entry point for the keep-alive handler hook; true cancels the vanilla reply. */
    public static boolean onKeepAlive(Object listener, Object packet) {
        if (destroyed) {
            return false;
        }
        try {
            ClientCommands.observeKeepAlive(listener, packet);
            PingSpoof spoof = PingSpoof.INSTANCE;
            return spoof != null && spoof.enabled && spoof.onKeepAlive(listener, packet);
        } catch (Throwable t) {
            reportFailure("PingSpoof keep-alive", t);
            return false;
        }
    }

    /** Entry point for the DeltaTracker$Timer.advanceTime return hook. */
    public static int scaleTimerTicks(int ticks) {
        if (destroyed) {
            return ticks;
        }
        Timer timer = Timer.INSTANCE;
        return timer == null ? ticks : timer.scaleTicks(ticks);
    }

    /** Right Shift is consumed by the agent before any other key handler sees it. */
    public static boolean isMenuKey(int key) {
        return !destroyed && key == 344;
    }

    /**
     * Entry point for the keyboard hook. While AutoChatGame types an answer it
     * owns the chat field, so player key presses must not edit or close it.
     */
    public static boolean blockAutoChatKey(int key) {
        return !destroyed && AutoChatGame.isTypingProtected();
    }

    /**
     * Raw GLFW key state. Movement keys are normally cleared while a screen is
     * open, so InventoryMove reads the physical key instead of the binding.
     */
    public static boolean isPhysicalKeyDown(int keyCode) {
        if (destroyed || keyCode < 0) {
            return false;
        }
        try {
            Object minecraft = Reflect.instance();
            Object window = minecraft == null ? null : Reflect.call(minecraft, "getWindow");
            if (window == null) {
                return false;
            }
            long handle = findWindowHandle(window);
            if (glfwGetKey == null) {
                Class<?> glfw = Class.forName("org.lwjgl.glfw.GLFW", true,
                        minecraft.getClass().getClassLoader());
                glfwGetKey = glfw.getMethod("glfwGetKey", long.class, int.class);
            }
            Object state = glfwGetKey.invoke(null, handle, keyCode);
            return state instanceof Number number && number.intValue() == 1;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Entry point for the Minecraft.setScreen parameter hook. Publishes the
     * screen event vanilla code would have missed and swaps a foreign ClickGui
     * for nothing, so Bald's dashboard opens instead of Meteor's or
     * OneClient's.
     */
    public static Object redirectScreen(Object screen) {
        if (!destroyed && instance != null) {
            try {
                instance.bus.post(new SetScreenEvent(screen));
            } catch (Throwable t) {
                fault(t);
            }
        }
        return interceptScreen(screen) ? null : screen;
    }

    /**
     * Called before Minecraft applies a new screen. A Meteor/OneClient ClickGui
     * is swallowed and Bald's dashboard is requested instead, so their menu
     * button or Right Shift binding can never cover the Bald menu.
     */
    public static boolean interceptScreen(Object screen) {
        if (destroyed || instance == null || screen == null) {
            return false;
        }
        try {
            String name = screen.getClass().getName().toLowerCase(Locale.ROOT);
            if (name.startsWith("bl.")) {
                return false;
            }
            boolean foreign = name.contains("meteor") || name.contains("oneclient");
            boolean menu = name.contains("gui") || name.contains("screen")
                    || name.contains("click");
            if (!foreign || !menu) {
                return false;
            }
            instance.pendingForeignMenu = true;
            AgentLog.info("[Bald Agent] Foreign ClickGUI blocked, opening Bald menu: " + name);
            return true;
        } catch (Throwable t) {
            reportFailure("ClickGUI priority", t);
            return false;
        }
    }

    /** Defers opening the dashboard to the next tick, after the chat screen closes. */
    public static void requestMenu() {
        if (!destroyed && instance != null) {
            instance.pendingForeignMenu = true;
        }
    }

    private void openPendingMenu() {
        if (destroyed || !pendingForeignMenu) {
            return;
        }
        if (gui.isWorldLoading()) {
            // A screen opened during the world-load hand-off pauses the
            // integrated server and leaves the player in unloaded chunks.
            // Keep the request pending until the loading screen is gone.
            return;
        }
        pendingForeignMenu = false;
        if (gui.isOpen() || minecraft == null) {
            return;
        }
        try {
            gui.toggle(minecraft, bl.mc.RuntimeMappings.namespace());
        } catch (Throwable t) {
            fault(t);
        }
    }

    private static final java.util.Map<String, Integer> traceBudget =
            new java.util.concurrent.ConcurrentHashMap<>();

    public static void reportFailure(String source, Throwable throwable) {
        AgentLog.error("[Bald Agent] " + source + " failed: " + throwable);
        if (debug) {
            AgentLog.printStackTrace(throwable);
            return;
        }
        // Enough of a trace to locate a fault without flooding the log when a
        // per-frame path fails every frame.
        int printed = traceBudget.merge(source, 1, Integer::sum);
        if (printed <= 3) {
            AgentLog.printStackTrace(throwable);
        }
    }

    /**
     * Identifies the jar actually loaded into the game, so a launch that picked
     * up an older agent can be told apart from a code fault.
     */
    public static String buildStamp() {
        try (java.io.InputStream source = Bl.class.getProtectionDomain()
                .getCodeSource().getLocation().openStream()) {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[8192];
            int read;
            while ((read = source.read(buffer)) > 0) {
                digest.update(buffer, 0, read);
            }
            StringBuilder hex = new StringBuilder();
            for (byte value : digest.digest()) {
                hex.append(String.format("%02x", value));
            }
            return hex.substring(0, 12);
        } catch (Throwable unavailable) {
            return "unknown";
        }
    }

    public static Module activate(Module module) {
        if (instance == null) {
            return null;
        }
        Module previous = instance.active;
        instance.active = module;
        return previous;
    }

    public static void restoreActive(Module previous) {
        if (instance != null) {
            instance.active = previous;
        }
    }

    private void register() {
        add(new KillAura(), new Reach(), new Hitboxes(), new MaceKill(), new MaceDMG(), new Velocity(),
                new AutoClicker(), new Criticals(), new TriggerBot(),
                new AimAssist(), new AutoWeapon(), new AutoShield(), new ShieldImportance(), new BowAim(),
                new AttributeSwap(), new AutoStun(), new AutoStunSlam(), new AutoKbDisplace(),
                new CrystalAura(), new CrystalOptimizer(), new AnchorAura(), new AutoTrap());
        add(new Sprint(), new Step(), new NoFall(), new Speed(), new Flight(), new LongJump(), new SafeWalk(),
                new Timer(), new AirJump(), new NoJumpDelay(), new Spider(), new ReverseStep(),
                new NoSlow(), new AutoSwim(), new FastLadder(), new AntiWeb(), new Jesus(),
                new Scaffold(), new Bridger(), new InventoryMove(), new GhostBlock(), new NoClip(), new ElytraSpeed());
        add(new AutoRespawn(), new FastPlace());
        add(new AntiHunger(), new AutoDrainBucket(), new AutoDrainWeb(), new AutoEat(), new FastEat(),
                new AutoTool(), new AutoArmor(), new AutoTotem(),
                new AutoFish(), new AutoLoot(), new ChestStealer(), new AutoFillHand(), new PotionSaver());
        add(new FastBreak(), new SpeedMine(), new AutoMine(), new AutoFarm(), new TreeFeller(), new AutoReplant(),
                new KeyHoldModule("AutoWalk", "keyUp"),
                new KeyHoldModule("AutoJump", "keyJump"), new KeyHoldModule("HoldSneak", "keyShift"),
                new KeyHoldModule("HoldSprint", "keySprint"), new KeyHoldModule("HoldUse", "keyUse"));
        add(new ESP(), new Tracers(), new Nametags(), new Freecam(), new FreeLook(), new ItemESP(),
                new BlockESP(), new GhostLog(), new InventoryHud());
        add(new Macros(), new AutoChatGame(), new BotBook(), new PingSpoof(), new AntiAfk());

        bus.subscribe(SetScreenEvent.class, event -> {
            if (event.screen == null) {
                rotations.reset();
            }
        });
    }

    private void add(Module... entries) {
        for (Module module : entries) {
            modules.add(module);
        }
    }

    public static void tick() {
        if (destroyed) {
            return;
        }
        try {
            if (instance == null) {
                init();
                AgentLog.info("[Bald Agent] Initialized " + instance.modules.size()
                        + " modules in the game classloader from build " + buildStamp());
            }
            instance.minecraft = bl.mc.Reflect.instance();
            if (!instance.configurationLoaded) {
                instance.loadConfiguration();
            }
            instance.pollMenuKey();
            instance.rotations.tick();
            instance.gui.tick();
            bl.render.ChatStyle.tick();
            bl.render.ChatCompletions.tick();
            ClientCommands.installCommandEntry();
            ClientCommands.tickServerProbe();
            instance.openPendingMenu();
            for (Module module : new ArrayList<>(instance.modules)) {
                if (!module.enabled) {
                    continue;
                }
                instance.active = module;
                try {
                    module.tick();
                } catch (Throwable t) {
                    fault(t);
                } finally {
                    instance.active = null;
                }
            }
        } catch (Throwable t) {
            fault(t);
        }
    }

    public static void postTick() {
        if (destroyed || instance == null) {
            return;
        }
        for (Module module : new ArrayList<>(instance.modules)) {
            if (!module.enabled) {
                continue;
            }
            instance.active = module;
            try {
                module.tickPost();
            } catch (Throwable t) {
                fault(t);
            } finally {
                instance.active = null;
            }
        }
    }

    public static void setScreen(Object screen) {
        if (destroyed || instance == null) {
            return;
        }
        try {
            instance.bus.post(new SetScreenEvent(screen));
        } catch (Throwable t) {
            fault(t);
        }
    }

    public static void attack(Object player, Object target) {
        if (destroyed) {
            return;
        }
        try {
            instance.bus.post(new AttackEvent(target));
        } catch (Throwable t) {
            fault(t);
        }
    }

    public static void attackIntercept(Object gameMode, Object player, Object target) {
        if (destroyed) {
            if (gameMode == null
                    || !bl.mc.Reflect.invoke(gameMode, "bald$originalAttack", player, target)) {
                throw new IllegalStateException("Could not invoke original Minecraft attack method");
            }
            return;
        }
        if (instance != null) {
            // AntiHunger keeps the server from seeing a sprint. A hit the player
            // really makes while sprinting must still be a sprint hit, so show
            // the hidden sprint once, before the attack packet.
            AntiHunger.showSprintToServer();
            boolean queuedCritical = false;
            AutoStun autoStun = AutoStun.INSTANCE;
            if (autoStun != null && autoStun.isDelegatingClick()) {
                // AutoStun Super Real is sending its own normal click. Let the
                // vanilla attack run without another module taking it over.
                if (gameMode == null
                        || !bl.mc.Reflect.invoke(gameMode, "bald$originalAttack", player, target)) {
                    throw new IllegalStateException("Could not invoke original Minecraft attack method");
                }
                return;
            }
            for (Module module : instance.modules) {
                if (module instanceof Criticals criticals) {
                    if (criticals.isExecutingQueuedAttack()) {
                        queuedCritical = true;
                    }
                    if (module.enabled && criticals.interceptAttack(gameMode, player, target)) {
                        return;
                    }
                }
            }
            // A critical hit is already airborne; deferring it here would lose the crit.
            Reach reach = Reach.INSTANCE;
            if (!queuedCritical && reach != null && reach.enabled
                    && reach.onAttack(target instanceof net.minecraft.entity.Entity entity ? entity : null)) {
                return;
            }
            net.minecraft.entity.Entity maceTarget = target instanceof net.minecraft.entity.Entity entity
                    ? entity : null;
            AutoKbDisplace kbDisplace = AutoKbDisplace.INSTANCE;
            boolean kbBusy = kbDisplace != null && kbDisplace.isTurning();
            // Do not swap items while a deferred hit is waiting for its attack
            // bar: a main-hand change resets the charge and turns the hit into
            // a weak, non-sprint hit.
            AttributeSwap attributeSwap = AttributeSwap.INSTANCE;
            boolean attributeSwapped = !kbBusy && attributeSwap != null
                    && attributeSwap.beforeAttack(player, maceTarget);
            // AutoStun runs first so its axe swap does not reset the charge
            // behind a deferred AutoKbDisplace hit. When AutoStun has prepared
            // this click, its own first attack goes out now.
            boolean stunArmed = false;
            if (!kbBusy && autoStun != null) {
                autoStun.beforeAttack(player, maceTarget);
                stunArmed = autoStun.isHandlingClick();
            }
            boolean skipKb = !kbBusy && (stunArmed || attributeSwapped);
            boolean deferredKb = kbDisplace != null && !skipKb
                    && kbDisplace.beforeAttack(player, maceTarget);
            if (deferredKb) {
                // AutoKbDisplace owns the hit now. Packet mode sends it on the
                // next tick after the normal movement packet carried the side
                // yaw; Real mode sends it after the visible turn settles.
                return;
            }
            MaceKill maceKill = MaceKill.INSTANCE;
            MaceDMG maceDmg = MaceDMG.INSTANCE;
            boolean killEnabled = maceKill != null && maceKill.enabled;
            boolean damageEnabled = maceDmg != null && maceDmg.enabled;
            // Both modules spoof the same fall distance, so the taller of the
            // two wins and the climb is sent once. MaceDMG used to be skipped
            // whenever MaceKill was on, which made its multiplier do nothing.
            if (maceTarget != null && (killEnabled || damageEnabled)) {
                int height = 0;
                if (killEnabled) {
                    height = Math.max(height, maceKill.spoofHeight(player));
                }
                if (damageEnabled) {
                    height = Math.max(height, maceDmg.spoofHeight(player));
                }
                if (height > 0) {
                    MaceKill.spoofFall(player, height);
                }
            }
        }
        try {
            if (gameMode == null
                    || !bl.mc.Reflect.invoke(gameMode, "bald$originalAttack", player, target)) {
                throw new IllegalStateException("Could not invoke original Minecraft attack method");
            }
        } finally {
            AutoStun stunAfter = AutoStun.INSTANCE;
            if (stunAfter != null) {
                stunAfter.afterAttack(player);
            }
        }
    }

    /**
     * Entry point for the use-item hook. A main-hand trident is sent as an
     * offhand use while ShieldImportance is on, so the shield comes up and the
     * throw never starts; the use packet is sent inside the call it replaces.
     */
    public static Object useItemIntercept(Object gameMode, Object player, Object hand) {
        try {
            ShieldImportance shield = ShieldImportance.INSTANCE;
            if (!destroyed && shield != null && shield.takesPriority(player, hand)) {
                Class<?> hands = Types.find("net/minecraft/world/InteractionHand");
                Object offHand = hands == null ? null : Reflect.call(hands, "valueOf", "OFF_HAND");
                Object result = offHand == null ? null
                        : Reflect.call(gameMode, "bald$originalUseItem", player, offHand);
                if (result != null) {
                    return result;
                }
            }
        } catch (Throwable t) {
            reportFailure("ShieldImportance", t);
        }
        return Reflect.call(gameMode, "bald$originalUseItem", player, hand);
    }

    public static void useItemOn(Object mode, Object player, Object hand, Object hit) {
        if (destroyed) {
            return;
        }
        try {
            instance.bus.post(new UseItemEvent(hand, hit));
        } catch (Throwable t) {
            fault(t);
        }
    }

    public static boolean onSendFromListener(Object listener, Object packet) {
        if (destroyed) {
            return false;
        }
        try {
            instance.connection = bl.mc.Reflect.connectionOf(listener);
            AutoKbDisplace kbDisplace = AutoKbDisplace.INSTANCE;
            if (kbDisplace != null && kbDisplace.shouldSuppressSwing(packet)) {
                return true;
            }
            AntiHunger antiHunger = AntiHunger.INSTANCE;
            if (antiHunger != null && antiHunger.onSend(packet)) {
                return true;
            }
            if (nudgeNoFall(packet)) {
                return true;
            }
            Reach reach = Reach.INSTANCE;
            if (reach != null
                    && Types.isInstanceOf(packet,
                            "net/minecraft/network/packet/c2s/play/PlayerMoveC2SPacket")
                    && Boolean.TRUE.equals(bl.mc.Reflect.call(packet, "changesPosition"))) {
                reach.onPositionSent();
            }
            return false;
        } catch (Throwable t) {
            fault(t);
            return false;
        }
    }

    private static boolean nudgeNoFall(Object packet) throws ReflectiveOperationException {
        NoFall noFall = NoFall.INSTANCE;
        if (noFall == null || !Types.isInstanceOf(packet,
                "net/minecraft/network/packet/c2s/play/PlayerMoveC2SPacket") || !noFall.intercept()) {
            return false;
        }
        Object player = bl.mc.Reflect.player();
        Object minecraft = bl.mc.Reflect.instance();
        Object networkHandler = bl.mc.Reflect.call(minecraft, "getNetworkHandler");
        if (player == null || networkHandler == null) {
            throw new IllegalStateException("Could not access the client network handler for NoFall");
        }
        Class<?> positionPacket = Types.find(
                "net/minecraft/network/packet/c2s/play/PlayerMoveC2SPacket$PositionAndOnGround");
        if (positionPacket == null) {
            throw new IllegalStateException("Could not locate the position movement packet");
        }
        Constructor<?> constructor = positionPacket.getDeclaredConstructor(
                double.class, double.class, double.class, boolean.class, boolean.class);
        constructor.setAccessible(true);
        Object horizontalCollision = bl.mc.Reflect.getField(player, "horizontalCollision");
        if (!(horizontalCollision instanceof Boolean collided)) {
            throw new IllegalStateException("Could not read player collision state");
        }
        Object replacement = constructor.newInstance(
                number(bl.mc.Reflect.call(player, "getX")),
                number(bl.mc.Reflect.call(player, "getY")) + 9.0E-8,
                number(bl.mc.Reflect.call(player, "getZ")),
                false,
                collided);
        if (!NoFall.beginReplacementPacket()) {
            return false;
        }
        try {
            if (!bl.mc.Reflect.invoke(networkHandler, "sendPacket", replacement)) {
                throw new IllegalStateException("Could not send the NoFall movement packet");
            }
        } finally {
            NoFall.endReplacementPacket();
        }
        return true;
    }

    public static void onPositionSetback() {
        if (destroyed) {
            return;
        }
        try {
            NoFall noFall = NoFall.INSTANCE;
            Object player = bl.mc.Reflect.player();
            if (noFall == null || player == null) {
                return;
            }
            noFall.onSetback(
                    number(bl.mc.Reflect.call(player, "getX")),
                    number(bl.mc.Reflect.call(player, "getY")),
                    number(bl.mc.Reflect.call(player, "getZ")));
        } catch (Throwable t) {
            fault(t);
        }
    }

    private static double number(Object value) {
        if (!(value instanceof Number number)) {
            throw new IllegalStateException("Could not read a numeric player movement value");
        }
        return number.doubleValue();
    }

    public static boolean onSendFromConnection(Object connection, Object packet) {
        if (destroyed) {
            return false;
        }
        try {
            AutoKbDisplace kbDisplace = AutoKbDisplace.INSTANCE;
            if (kbDisplace != null && kbDisplace.shouldSuppressSwing(packet)) {
                return true;
            }
            SendPacketEvent event = new SendPacketEvent(connection, packet);
            instance.bus.post(event);
            return event.cancelled;
        } catch (Throwable t) {
            fault(t);
            return false;
        }
    }

    public static void onReceiveMotion(Object packet) {
        try {
            if (!destroyed && instance != null && packet != null) {
                instance.bus.post(new ReceiveMotionEvent(packet));
            }
        } catch (Throwable t) {
            fault(t);
        }
    }

    /**
     * Entry point for incoming game/config packets the server probe watches.
     * The vanilla handler still runs afterwards; nothing is cancelled here.
     */
    public static void onIncomingPacket(Object listener, Object packet) {
        if (destroyed || packet == null) {
            return;
        }
        try {
            ClientCommands.observePacket(listener, packet);
        } catch (Throwable t) {
            reportFailure("Server probe", t);
        }
        try {
            Velocity velocity = Velocity.INSTANCE;
            if (velocity != null) {
                velocity.onIncomingPacket(packet);
            }
        } catch (Throwable t) {
            reportFailure("Velocity swing cue", t);
        }
    }

    public static void onSendPosition() {
        if (destroyed) {
            return;
        }
        try {
            SendPositionEvent event = new SendPositionEvent();
            instance.bus.post(event);
        } catch (Throwable t) {
            fault(t);
        }
    }

    /** Called from the end of Camera#update, before the view matrices are built. */
    public static void cameraUpdate(Object camera) {
        if (destroyed) {
            return;
        }
        try {
            bl.mc.Cameras.apply(camera);
        } catch (Throwable t) {
            reportFailure("Camera", t);
        }
    }

    /** Called from Entity#changeLookDirection; true consumes the mouse delta. */
    public static boolean cameraLook(Object entity, double dx, double dy) {
        if (destroyed) {
            return false;
        }
        try {
            if (entity != null && entity == bl.mc.Reflect.player()
                    && bl.mc.Cameras.look(dx, dy)) {
                return true;
            }
        } catch (Throwable t) {
            reportFailure("Camera look", t);
        }
        return false;
    }

    public static void renderLevel(Object renderer, Object tickCounter, Object camera,
            Object positionMatrix, Object projectionMatrix) {
        if (destroyed || instance == null || renderer == null) {
            return;
        }
        try {
            EspScene.get().begin(renderer, tickCounter, camera, positionMatrix, projectionMatrix);
        } catch (Throwable t) {
            fault(t);
        }
        try {
            instance.bus.post(new RenderLevelEvent(renderer));
        } catch (Throwable t) {
            fault(t);
        } finally {
            EspScene.get().end();
        }
    }

    public static void onFrame() {
        if (destroyed || instance == null) {
            return;
        }
        try {
            instance.bus.post(new FrameEvent(System.nanoTime()));
        } catch (Throwable t) {
            fault(t);
        }
    }

    public static void renderScreen(Object renderer) {
        if (destroyed || instance == null) {
            return;
        }
        try {
            instance.bus.post(new Render2DEvent(renderer));
        } catch (Throwable t) {
            fault(t);
        }
    }

    /**
     * Return-value hook for {@code Entity#getBoundingBox}. Called from the ASM
     * hitbox hook with the returned box first and the owning entity second.
     */
    public static Object hitbox(Object box, Object entity) {
        try {
            Hitboxes hitboxes = Hitboxes.INSTANCE;
            if (destroyed || hitboxes == null || box == null) {
                return box;
            }
            return hitboxes.expand(box, entity);
        } catch (Throwable t) {
            reportFailure("Hitbox expansion", t);
            return box;
        }
    }

    public static boolean scrollMenu(Object screen, double mouseX, double mouseY,
            double horizontal, double vertical) {
        if (destroyed || instance == null) {
            return false;
        }
        try {
            return instance.gui.scroll(screen, mouseX, mouseY, vertical);
        } catch (Throwable t) {
            fault(t);
            return false;
        }
    }

    /**
     * True while a Minecraft screen owns the keyboard: chat, the pause menu, an
     * inventory, a sign, the agent's own dashboard. Movement is cancelled on
     * those screens, so a key press there is text or a menu action and must not
     * reach the module keybinds. A missing screen field reads as "no screen"
     * rather than blocking every keybind forever.
     */
    private static boolean screenOpen() {
        Object game = Reflect.instance();
        if (game == null) {
            return false;
        }
        // Resolve the Screen field by type. Its runtime name is not the Yarn
        // name, so a name lookup can return null and let keybinds fire while
        // the player is typing in chat.
        return bl.mc.Reflect.fieldOfType(game, "net/minecraft/client/gui/screens/Screen") != null;
    }

    public static void onKey(Object source, int keyCode, int action, int namespace) {
        try {
            if (destroyed || instance == null || action != 1) {
                return;
            }
            if (keyCode == 344) {
                return;
            }
            // Chat, the pause menu, an inventory, a sign: every screen that
            // owns the keyboard also cancels movement, so a key press there is
            // text or a menu action and must never toggle a module. This also
            // covers the agent's own dashboard, which is a screen too.
            if (screenOpen()) {
                return;
            }
            if (keyCode == OVERLAY_TOGGLE_KEY) {
                toggleOverlay();
                return;
            }
            for (Module module : instance.modules) {
                if (module.keybind != 0 && module.keybind == keyCode) {
                    module.toggle();
                    saveConfiguration();
                }
            }
            for (Module module : instance.modules) {
                if (module.onKeyPressed(keyCode)) {
                    return;
                }
            }
            Macros macros = Macros.INSTANCE;
            if (macros != null) {
                macros.onKeyPressed(keyCode);
            }
        } catch (Throwable t) {
            fault(t);
        }
    }

    /** GLFW key code for F6, the single ESP overlay toggle. */
    private static final int OVERLAY_TOGGLE_KEY = 295;

    private static void toggleOverlay() {
        try {
            EspScene.get().toggleOverlay();
            String status = EspScene.get().overlayStatus();
            AgentLog.info("[Bald Agent] ESP " + status);
            Object minecraft = Reflect.instance();
            Object hud = minecraft == null ? null : Reflect.getField(minecraft, "inGameHud");
            Class<?> text = Types.find("net/minecraft/text/Text");
            Object component = text == null ? null : Reflect.call(text, "literal", "ESP " + status);
            if (hud != null && component != null) {
                Reflect.invoke(hud, "setOverlayMessage", component, false);
            }
        } catch (Throwable t) {
            reportFailure("ESP overlay toggle", t);
        }
    }

    private void pollMenuKey() {
        if (destroyed) {
            return;
        }
        try {
            Object window = bl.mc.Reflect.call(minecraft, "getWindow");
            if (window == null) {
                throw new IllegalStateException("Could not access the Minecraft window");
            }
            long windowHandle = findWindowHandle(window);
            if (glfwGetKey == null) {
                Class<?> glfw = Class.forName("org.lwjgl.glfw.GLFW", true, minecraft.getClass().getClassLoader());
                glfwGetKey = glfw.getMethod("glfwGetKey", long.class, int.class);
            }
            Object state = glfwGetKey.invoke(null, windowHandle, 344);
            if (!(state instanceof Number keyState)) {
                throw new IllegalStateException("GLFW did not return the Right Shift key state");
            }
            boolean pressed = keyState.intValue() == 1;
            Object currentScreen = bl.mc.Reflect.fieldOfType(minecraft,
                    "net/minecraft/client/gui/screens/Screen");
            // Right Shift may close the agent's own dashboard, but it must not
            // open over chat, the pause menu, or any other player screen.
            if (pressed && !rightShiftDown && !gui.isWorldLoading()
                    && (currentScreen == null || gui.isOpen())) {
                AgentLog.info("[Bald Agent] Right Shift received by agent");
                gui.toggle(minecraft, bl.mc.RuntimeMappings.namespace());
            }
            rightShiftDown = pressed;
        } catch (ReflectiveOperationException | LinkageError | IllegalStateException error) {
            if (!menuKeyFailureReported) {
                menuKeyFailureReported = true;
                reportFailure("Agent menu key polling", error);
            }
        }
    }

    private static long findWindowHandle(Object window) throws IllegalAccessException {
        for (Class<?> type = window.getClass(); type != null; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (field.getType() != long.class || java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                field.setAccessible(true);
                long handle = field.getLong(window);
                if (handle != 0L) {
                    return handle;
                }
            }
        }
        throw new IllegalStateException("Could not read the Minecraft GLFW window handle");
    }

    public static int moduleCount() {
        return instance == null ? 0 : instance.modules.size();
    }

    public static String menuRow(int index) {
        if (instance == null || index < 0 || index >= instance.modules.size()) {
            return "";
        }
        Module module = instance.modules.get(index);
        return (module.enabled ? "[ON]  " : "[OFF] ") + module.name;
    }

    /**
     * Draws the ClickGui into the click-through overlay window when that window
     * exists, so no part of the GUI reaches Minecraft's framebuffer (and thus no
     * window capture). Returns false to let the caller draw it normally.
     */
    public static boolean renderMenuOverlay(Object screen, Object graphics,
            int mouseX, int mouseY, float delta) {
        if (destroyed || instance == null) {
            return false;
        }
        EspOverlay overlay = EspOverlay.get();
        if (!overlay.canHost()) {
            return false;
        }
        if (!overlay.passthroughSupported()) {
            // The window is created on the game thread, the thread this runs on.
            // Creating it here means the very first dashboard frame is hosted
            // by the overlay instead of being drawn in Minecraft's framebuffer,
            // which is the one-frame flash seen when the menu opens.
            overlay.start();
            if (!overlay.passthroughSupported()) {
                return false;
            }
        }
        int[] size = instance.gui.screenSize(screen);
        if (size[0] <= 0 || size[1] <= 0) {
            return false;
        }
        GuiRecord record = GuiRecord.get();
        record.begin(size[0], size[1]);
        try {
            instance.gui.setRecording(true);
            try {
                instance.gui.render(screen, graphics, mouseX, mouseY, delta);
            } finally {
                instance.gui.setRecording(false);
            }
            overlay.submitGui(record.end());
            // Always suppress the framebuffer while the overlay can host the
            // GUI: a single in-game frame of the dashboard is a frame Discord
            // and Medal record. The screen keeps receiving every mouse and key
            // event because the overlay window is click-through.
            return overlay.externalPreferred();
        } catch (Throwable t) {
            record.end();
            fault(t);
            return false;
        }
    }

    /**
     * Called at the head of the vanilla suggestion-list render. True means the
     * list was handed to the capture-excluded overlay and the vanilla drawing
     * must be skipped; false means Minecraft draws it normally.
     */
    public static boolean suggestionList(Object list, Object graphics, int mouseX, int mouseY) {
        if (destroyed || instance == null) {
            return false;
        }
        return bl.render.ChatCompletions.render(list, graphics, mouseX, mouseY);
    }

    public static void renderMenu(Object screen, Object graphics, int mouseX, int mouseY, float delta) {
        if (!destroyed && instance != null) {
            instance.gui.render(screen, graphics, mouseX, mouseY, delta);
        }
    }

    public static void clickMenu(Object screen, Object event) {
        if (!destroyed && instance != null) {
            instance.gui.click(screen, event);
        }
    }

    public static boolean dragMenu(Object screen, Object event) {
        return !destroyed && instance != null && instance.gui.mouseDragged(event);
    }

    public static boolean releaseMenu(Object screen, Object event) {
        return !destroyed && instance != null && instance.gui.mouseReleased();
    }

    public static boolean keyMenu(Object screen, Object event) {
        return !destroyed && instance != null && instance.gui.keyPressed(event);
    }

    public static void saveConfiguration() {
        if (!destroyed && instance != null) {
            instance.persistConfiguration();
        }
    }

    public static void disableAllModules() {
        if (instance == null) {
            return;
        }
        for (Module module : new ArrayList<>(instance.modules)) {
            module.disable();
        }
        instance.rotations.reset();
    }

    /**
     * Permanently shuts the client down for this game session. Every hook entry
     * point becomes a vanilla no-op, all modules are disabled, keybinds are
     * cleared and the dashboard and ESP overlay windows are closed, so nothing
     * can open, draw or send until Minecraft is restarted.
     */
    public static synchronized void destroy() {
        if (destroyed) {
            return;
        }
        Bl current = instance;
        if (current != null) {
            for (Module module : new ArrayList<>(current.modules)) {
                try {
                    module.disable();
                } catch (Throwable error) {
                    AgentLog.error("[Bald Agent] Could not disable " + module.name + " during destroy");
                    AgentLog.printStackTrace(error);
                }
                module.keybind = 0;
            }
            current.active = null;
            current.pendingForeignMenu = false;
            current.rightShiftDown = false;
            current.rotations.reset();
            try {
                current.gui.close();
            } catch (Throwable error) {
                AgentLog.error("[Bald Agent] Could not close the module dashboard during destroy");
                AgentLog.printStackTrace(error);
            }
            AgentLog.info("[Bald Agent] Destroyed for this session; all hooks are inert");
        }
        try {
            EspOverlay.get().submitGui(null);
            EspOverlay.get().shutdown();
        } catch (Throwable error) {
            AgentLog.error("[Bald Agent] Could not close the ESP overlay during destroy");
            AgentLog.printStackTrace(error);
        }
        ClientCommands.removeCommandEntry();
        destroyed = true;
        actionBar("\u00a7cBald Client off until restart");
    }

    /** Short action-bar status that cannot linger in chat after a destroy. */
    private static void actionBar(String message) {
        try {
            Object minecraft = Reflect.instance();
            Object hud = minecraft == null ? null : Reflect.getField(minecraft, "inGameHud");
            Class<?> text = Types.find("net/minecraft/text/Text");
            Object component = text == null ? null : Reflect.call(text, "literal", message);
            if (hud != null && component != null) {
                Reflect.invoke(hud, "setOverlayMessage", component, false);
            }
        } catch (Throwable ignored) {
            // The client is already inert; a missing action bar must not revive it.
        }
    }

    public static void reloadConfiguration() {
        if (instance != null) {
            instance.loadConfiguration();
        }
    }

    public static String currentProfile() {
        return instance == null ? "default" : instance.activeProfile;
    }

    public static List<String> profiles() {
        return instance == null ? List.of("default") : instance.listProfiles();
    }

    public static void cycleProfile() {
        if (instance == null) {
            return;
        }
        List<String> profiles = instance.listProfiles();
        int current = profiles.indexOf(instance.activeProfile);
        instance.activeProfile = profiles.get((current + 1 + profiles.size()) % profiles.size());
        instance.loadConfiguration();
    }

    public static void createProfile() {
        if (instance != null) {
            instance.createProfileInternal();
        }
    }

    private Path profilesDirectory() {
        return Path.of(System.getProperty("user.home"), ".bald-agent", "profiles");
    }

    private Path configurationFile(String profile) {
        return profilesDirectory().resolve(profile + ".properties");
    }

    private List<String> listProfiles() {
        Set<String> names = new TreeSet<>();
        names.add("default");
        Path directory = profilesDirectory();
        if (!Files.isDirectory(directory)) {
            return new ArrayList<>(names);
        }
        try (var files = Files.list(directory)) {
            files.filter(Files::isRegularFile)
                    .map(path -> path.getFileName().toString())
                    .filter(name -> name.endsWith(".properties"))
                    .map(name -> name.substring(0, name.length() - ".properties".length()))
                    .filter(Bl::validProfileName)
                    .forEach(names::add);
        } catch (IOException error) {
            reportFailure("List configuration profiles in " + directory, error);
        }
        return new ArrayList<>(names);
    }

    private static boolean validProfileName(String profile) {
        return profile != null && profile.matches("[A-Za-z0-9_-]{1,32}");
    }

    private void createProfileInternal() {
        List<String> profiles = listProfiles();
        int suffix = 1;
        String profile;
        do {
            profile = "profile-" + suffix++;
        } while (profiles.contains(profile));
        activeProfile = profile;
        persistConfiguration();
    }

    private void persistConfiguration() {
        Properties properties = new Properties();
        for (Module module : modules) {
            String prefix = "module." + module.name + ".";
            properties.setProperty(prefix + "enabled", Boolean.toString(module.enabled));
            properties.setProperty(prefix + "keybind", Integer.toString(module.keybind));
            for (Setting setting : module.settings) {
                properties.setProperty(prefix + "setting." + setting.name, settingValue(setting));
            }
        }
        Path file = configurationFile(activeProfile);
        Path temporary = null;
        try {
            Files.createDirectories(file.getParent());
            temporary = Files.createTempFile(file.getParent(), activeProfile + "-", ".tmp");
            try (var output = Files.newOutputStream(temporary)) {
                properties.store(output, "Bald Agent module configuration");
            }
            try {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException error) {
            reportFailure("Save configuration profile to " + file, error);
        } finally {
            if (temporary != null) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (IOException error) {
                    reportFailure("Remove temporary configuration file " + temporary, error);
                }
            }
        }
    }

    private void loadConfiguration() {
        Path file = configurationFile(activeProfile);
        if (!Files.isRegularFile(file) && activeProfile.equals("default")) {
            Path legacyFile = Path.of(System.getProperty("user.home"), ".bald-agent", "default.properties");
            if (Files.isRegularFile(legacyFile)) {
                file = legacyFile;
            }
        }
        if (!Files.isRegularFile(file)) {
            configurationLoaded = true;
            return;
        }
        Properties properties = new Properties();
        try (var input = Files.newInputStream(file)) {
            properties.load(input);
        } catch (IOException error) {
            reportFailure("Load configuration profile from " + file, error);
            configurationLoaded = true;
            return;
        }
        for (Module module : modules) {
            module.disable();
        }
        for (Module module : modules) {
            String prefix = "module." + module.name + ".";
            String keybind = properties.getProperty(prefix + "keybind");
            if (keybind != null) {
                try {
                    module.keybind = Integer.parseInt(keybind);
                } catch (NumberFormatException error) {
                    reportInvalidSetting(prefix + "keybind", keybind, error);
                }
            }
            for (Setting setting : module.settings) {
                String key = prefix + "setting." + setting.name;
                String value = properties.getProperty(key);
                if (value != null) {
                    applySetting(setting, key, value);
                }
            }
        }
        for (Module module : modules) {
            String enabledValue = properties.getProperty("module." + module.name + ".enabled");
            if (enabledValue != null) {
                try {
                    if (parseBoolean(enabledValue)) {
                        module.enable();
                    }
                } catch (IllegalArgumentException error) {
                    reportInvalidSetting("module." + module.name + ".enabled", enabledValue, error);
                }
            }
        }
        configurationLoaded = true;
    }

    private String settingValue(Setting setting) {
        return switch (setting.type) {
            case BOOL -> Boolean.toString(setting.getBool());
            case INT -> Integer.toString(setting.getInt());
            case DOUBLE -> Double.toString(setting.getDouble());
            case ENUM -> setting.getEnum();
            case COLOR -> Integer.toString(setting.getColor());
            case KEY -> Integer.toString(setting.getKey());
            case TEXT -> setting.getText();
            case LIST -> String.join(",", setting.getSelection());
        };
    }

    private void applySetting(Setting setting, String key, String value) {
        try {
            switch (setting.type) {
                case BOOL -> setting.setBool(parseBoolean(value));
                case INT -> setting.setInt(Integer.parseInt(value));
                case DOUBLE -> setting.setDouble(Double.parseDouble(value));
                case ENUM -> setting.setEnum(value);
                case COLOR -> setting.setColor(Integer.parseInt(value));
                case KEY -> setting.setKey(Integer.parseInt(value));
                case TEXT -> setting.setText(value);
                case LIST -> setting.setSelection(Arrays.stream(value.split(","))
                        .filter(part -> !part.isBlank())
                        .toList());
            }
        } catch (IllegalArgumentException error) {
            reportInvalidSetting(key, value, error);
        }
    }

    private void reportInvalidSetting(String key, String value, IllegalArgumentException error) {
        AgentLog.error("[Bald Agent] Ignoring invalid config value for " + key + ": " + value);
        if (debug) {
            AgentLog.printStackTrace(error);
        }
    }

    private boolean parseBoolean(String value) {
        if (value.equalsIgnoreCase("true")) {
            return true;
        }
        if (value.equalsIgnoreCase("false")) {
            return false;
        }
        throw new IllegalArgumentException("Expected true or false, got " + value);
    }

    public static void toggleModule(int index) {
        try {
            if (!destroyed && instance != null && index >= 0 && index < instance.modules.size()) {
                instance.modules.get(index).toggle();
                saveConfiguration();
            }
        } catch (Throwable t) {
            fault(t);
        }
    }

    public static void closeMenu() {
        EspOverlay.get().submitGui(null);
        if (instance != null) {
            instance.gui.close();
        }
    }

    public static void blockQuery(Object level, Object pos) {
        if (destroyed) {
            return;
        }
        try {
            instance.bus.post(new BlockQueryEvent(level, pos));
        } catch (Throwable t) {
            fault(t);
        }
    }

    /**
     * Hook target for Player#makeStuckInBlock. Runs while the vanilla tick is
     * still executing, before Entity#move consumes the cobweb multiplier.
     */
    public static void stuckInBlock(Object entity, Object state) {
        if (destroyed) {
            return;
        }
        AntiWeb antiWeb = AntiWeb.INSTANCE;
        if (antiWeb == null || !antiWeb.enabled) {
            return;
        }
        try {
            antiWeb.onStuckInBlock(entity, state);
        } catch (Throwable t) {
            antiWeb.fail(t);
        }
    }

    public static void eyeHeight(Object entity) {
        if (destroyed) {
            return;
        }
        try {
            instance.bus.post(new EyeHeightEvent(entity));
        } catch (Throwable t) {
            fault(t);
        }
    }

    /** Entry point for the title/subtitle hook. */
    public static void titleMessage(Object text) {
        if (destroyed) {
            return;
        }
        try {
            Object content = Reflect.call(text, "getString");
            if (content instanceof String value) {
                AutoChatGame.observeOverlay(value);
            }
        } catch (Throwable t) {
            fault(t);
        }
    }

    public static void overlayMessage(Object gui, Object text, boolean animate) {
        if (destroyed) {
            return;
        }
        try {
            Object content = Reflect.call(text, "getString");
            if (content instanceof String value) {
                AutoChatGame.observeOverlay(value);
            }
            instance.gui.overlayMessage();
        } catch (Throwable t) {
            fault(t);
        }
    }

    public static List<Module> byCategory(Category category) {
        List<Module> out = new ArrayList<>();
        for (Module module : instance.modules) {
            if (module.category == category) {
                out.add(module);
            }
        }
        return out;
    }
}
