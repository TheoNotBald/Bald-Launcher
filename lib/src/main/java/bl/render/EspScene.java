package bl.render;

import bl.AgentLog;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;
import java.util.UUID;

import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWNativeWin32;

import bl.Bl;
import bl.mc.GizmoDraw;
import bl.mc.Reflect;
import bl.mc.Worlds;

/**
 * Game-thread entry point for every ESP module.
 *
 * <p>Modules push world-space primitives during {@code RenderLevelEvent}; this
 * class either projects them into a screen-space snapshot for the overlay
 * window, or draws them in the world pass when the overlay is switched off.
 * Entity boxes come from a per-entity previous/current tick cache so moving
 * targets interpolate instead of jittering, and entries that stop being seen
 * (kill, despawn, chunk unload, dimension change, world unload) are dropped at
 * the end of the frame.</p>
 */
public final class EspScene {

    private static final EspScene INSTANCE = new EspScene();

    /**
     * How often a projected frame is handed to the overlay. The layer can only
     * present tens of images per second, so rebuilding and fingerprinting the
     * whole frame for every game frame is pure waste on a 200+ FPS client.
     */
    private static final long SUBMIT_INTERVAL_NANOS = 10_000_000L;
    /** Slack around the viewport used by {@link #blockOnScreen}. */
    private static final float SCREEN_MARGIN = 160.0f;

    private static final class Track {
        float[] previous;
        float[] current;
        long tick;
        int stamp;
    }

    private final EspFrame frame = new EspFrame();
    private final Map<Integer, Track> tracks = new HashMap<>();
    private final Set<Integer> drawn = new HashSet<>();
    private final float[] screenPoint = new float[4];
    private final List<Object> entities = new ArrayList<>();
    private final Map<Object, Integer> idCache = new IdentityHashMap<>();
    private final Map<Integer, float[]> boxCache = new HashMap<>();
    private final Set<Integer> boxFailures = new HashSet<>();
    private final Map<Integer, Double> distanceCache = new HashMap<>();
    private final Map<Integer, Boolean> spectatorCache = new HashMap<>();
    private final Map<Integer, Boolean> vanishedCache = new HashMap<>();
    private final Set<Integer> presentIds = new HashSet<>();
    private final EntityMemory memory = new EntityMemory();
    private final Set<UUID> listedPlayers = new HashSet<>();
    private final Map<UUID, String> listedNames = new HashMap<>();
    private int listedPlayersStamp = -1;
    private String lastTabProbe = "";
    private long lastTabProbeMillis;
    private Object player;
    private double playerX;
    private double playerY;
    private double playerZ;
    private boolean listedPlayersKnown;

    private Object world;
    private Object renderer;
    private Object camera;
    private float[] viewMatrix;
    private float[] projectionMatrix;
    private float tickDelta;
    private double worldTick;
    private int stamp;
    private int framebufferWidth;
    private int framebufferHeight;
    private long gameHandle;
    private double cameraX;
    private double cameraY;
    private double cameraZ;
    private boolean blocked;
    private boolean overlayEnabled = true;
    private boolean frameSuppressed;
    private long lastSubmitNanos;
    private EspProjector frameProjector;
    private boolean frameProjectorResolved;
    private final double[] eye = new double[3];

    private EspScene() {
    }

    public static EspScene get() {
        return INSTANCE;
    }

    /** Called once per frame before the module render pass. */
    public void begin(Object levelRenderer, Object tickCounter, Object renderCamera,
            Object positionMatrix, Object projectionMatrix) {
        this.renderer = levelRenderer;
        this.camera = renderCamera;
        this.frame.clear();
        this.frameProjector = null;
        this.frameProjectorResolved = false;
        this.drawn.clear();
        this.idCache.clear();
        this.boxCache.clear();
        this.boxFailures.clear();
        this.distanceCache.clear();
        this.spectatorCache.clear();
        this.vanishedCache.clear();
        this.entities.clear();
        this.presentIds.clear();
        this.stamp++;
        this.viewMatrix = EspMath.fromMinecraft(positionMatrix);
        this.projectionMatrix = EspMath.fromMinecraft(projectionMatrix);
        Object progress = Reflect.call(tickCounter, "getTickProgress", false);
        this.tickDelta = progress instanceof Number number ? number.floatValue() : 1.0f;

        Object resolvedWorld = Reflect.world();
        if (resolvedWorld != world) {
            // Dimension change or world unload: nothing may survive the old world.
            tracks.clear();
            memory.clear();
            world = resolvedWorld;
        }
        Object time = world == null ? null : Reflect.call(world, "getTime");
        this.worldTick = time instanceof Number number ? number.longValue() : 0L;
        this.player = Reflect.player();
        if (player != null) {
            this.playerX = Worlds.coordinate(player, "getX", "x");
            this.playerY = Worlds.coordinate(player, "getY", "y");
            this.playerZ = Worlds.coordinate(player, "getZ", "z");
        }
        for (Object entity : Worlds.entitiesView()) {
            entities.add(entity);
            presentIds.add(entityId(entity));
        }
        // The model-view matrix the game passes is camera-relative, so every
        // projected world coordinate has to be shifted by the same camera
        // position. Without it the whole ESP projects to one far-off patch of
        // sky instead of onto the entities.
        if (!EspMath.readVec(Reflect.call(renderCamera, "getCameraPos"), eye)) {
            eye[0] = playerX;
            eye[1] = playerY + 1.62;
            eye[2] = playerZ;
        }
        this.cameraX = eye[0];
        this.cameraY = eye[1];
        this.cameraZ = eye[2];

        // Screens no longer gate drawing. A single bad screen probe used to
        // silence every ESP module for a whole session, which is worse than
        // drawing over a menu.
        this.blocked = false;
        Object window = Reflect.call(Reflect.instance(), "getWindow");
        // The Window class is not part of the generated mapping table (it moved
        // packages in 1.21.9), so its width accessors cannot be reflected.
        this.framebufferWidth = intOf(Reflect.call(window, "getFramebufferWidth"),
                Reflect.call(window, "getWidth"));
        this.framebufferHeight = intOf(Reflect.call(window, "getFramebufferHeight"),
                Reflect.call(window, "getHeight"));
        // GLFW and Win32 take different handles. Window.handle is a GLFW window
        // pointer, not an HWND: handing it to GetClientRect made every
        // client-area query fail, so the overlay hid itself for the whole
        // session. The native handle is resolved from the real GLFW context; the
        // overlay reads focus from Win32 itself.
        long glfwHandle = currentGlfwWindow();
        long handle = hwndOf(glfwHandle, window);
        if (handle != 0L) {
            this.gameHandle = handle;
            EspOverlay.get().attachGameWindow(handle);
            EspOverlay.get().attachGameWindow(window);
        }
        // VulkanMod reports a 0x0 framebuffer on some builds, and a 0x0 size
        // silently disables the whole overlay projection. Fall back to the real
        // client area, which is the size the game actually renders to.
        if (framebufferWidth <= 0 || framebufferHeight <= 0) {
            int[] first = new int[1];
            int[] second = new int[1];
            if (glfwHandle != 0L) {
                GLFW.glfwGetFramebufferSize(glfwHandle, first, second);
                this.framebufferWidth = first[0];
                this.framebufferHeight = second[0];
            }
            if (framebufferWidth <= 0 || framebufferHeight <= 0) {
                int[] client = new int[4];
                if (handle != 0L && Win32Window.clientBounds(handle, client)) {
                    this.framebufferWidth = client[2];
                    this.framebufferHeight = client[3];
                }
            }
            if ((framebufferWidth <= 0 || framebufferHeight <= 0) && glfwHandle != 0L) {
                GLFW.glfwGetWindowSize(glfwHandle, first, second);
                this.framebufferWidth = first[0];
                this.framebufferHeight = second[0];
            }
        }
        EspOverlay.get().start();
        // Frames that fall between two overlay presents are skipped outright:
        // the modules collect nothing for them and the layer keeps showing the
        // snapshot it already painted, so a long ESP box list is not projected
        // and hashed many times for a single visible image.
        this.frameSuppressed = false;
        if (overlayEnabled && EspOverlay.get().externalPreferred()
                && lastSubmitNanos != 0L
                && System.nanoTime() - lastSubmitNanos < SUBMIT_INTERVAL_NANOS) {
            this.frameSuppressed = true;
            this.blocked = true;
        }
    }

    /**
     * True while a screen, the chat, the inventory or the debug HUD is open.
     * Nothing is drawn in any of those states.
     */
    private boolean isBlocked() {
        Object minecraft = Reflect.instance();
        if (minecraft == null) {
            return true;
        }
        if (Reflect.getField(minecraft, "currentScreen") != null) {
            return true;
        }
        // Deliberately no debug-HUD check here. An unknown or always-true
        // debug-HUD probe would gate every ESP module off for the whole session
        // with no visible cause; a screen is the only state worth hiding for.
        return false;
    }

    public boolean blocked() {
        return blocked;
    }

    private static int intOf(Object primary, Object fallback) {
        if (primary instanceof Number number && number.intValue() > 0) {
            return number.intValue();
        }
        return fallback instanceof Number number ? number.intValue() : 0;
    }

    /** The GLFW window whose context is current on the game thread. */
    private static long currentGlfwWindow() {
        try {
            return GLFW.glfwGetCurrentContext();
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    /**
     * Native HWND of the game window. {@code Window.handle} is a GLFW pointer, so
     * it is converted with GLFW's own Win32 accessor instead of being passed to
     * User32 unchanged.
     */
    private static long hwndOf(long glfwHandle, Object window) {
        if (glfwHandle != 0L) {
            try {
                long nativeHandle = GLFWNativeWin32.glfwGetWin32Window(glfwHandle);
                if (nativeHandle != 0L) {
                    return nativeHandle;
                }
            } catch (Throwable ignored) {
                // Fall through to the structural probe below.
            }
        }
        // A Vulkan backend has no GL context, so GLFW gives out no window here.
        // The GLFW window class of this process still names the real HWND.
        long byClass = Win32Window.gameWindow();
        if (byClass != 0L) {
            return byClass;
        }
        return Win32Window.resolveHandle(window);
    }

    public float tickDelta() {
        return tickDelta;
    }

    /** The frame's entity list, read from the world once instead of per module. */
    public List<Object> entities() {
        return entities;
    }

    public int entityId(Object entity) {
        Integer cached = idCache.get(entity);
        if (cached != null) {
            return cached;
        }
        Object id = Reflect.call(entity, "getId");
        int value = id instanceof Number number ? number.intValue() : System.identityHashCode(entity);
        idCache.put(entity, value);
        return value;
    }

    /** Squared player distance, cached once per entity per frame. */
    public double distanceSquared(Object entity) {
        int id = entityId(entity);
        Double cached = distanceCache.get(id);
        if (cached != null) {
            return cached;
        }
        double value = player == null ? Double.POSITIVE_INFINITY
                : Worlds.distanceSquaredFrom(playerX, playerY, playerZ, entity);
        distanceCache.put(id, value);
        return value;
    }

    /**
     * Applies the spectator and vanish toggles to one player. Listing the tab
     * players once per frame keeps the check cheap even with long ESP reach.
     * Unknown tab data never hides anybody.
     */
    public boolean includePlayer(Object entity, boolean showSpectators, boolean showVanished) {
        if (!Worlds.isPlayer(entity)) {
            return true;
        }
        int id = entityId(entity);
        if (!showSpectators) {
            boolean spectator = spectatorCache.computeIfAbsent(id,
                    ignored -> Worlds.isSpectator(entity));
            if (spectator) {
                return false;
            }
        }
        if (!showVanished) {
            // Only touch the tab list when a module actually filters vanish.
            ensureListedPlayers();
            if (listedPlayersKnown) {
                Object uuid = uuidOf(entity);
                if (uuid != null) {
                    boolean vanished = vanishedCache.computeIfAbsent(id,
                            ignored -> !listedPlayers.contains(uuid));
                    if (vanished) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private Object uuidOf(Object entity) {
        // The table's Entity#getUuid row carries the official name rather than
        // the intermediary one, so name lookup misses. Resolve by signature.
        Object byType = Reflect.callReturning(entity, "java/util/UUID", "getUuid");
        if (byType != null) {
            return byType;
        }
        Object text = Reflect.call(entity, "getUuidAsString");
        if (text instanceof String value) {
            try {
                return UUID.fromString(value);
            } catch (IllegalArgumentException ignored) {
                // Fall through to the direct accessors.
            }
        }
        Object uuid = Reflect.call(entity, "getUuid");
        if (uuid == null) {
            uuid = Reflect.call(entity, "getUUID");
        }
        return uuid;
    }

    /** Refreshes the tab list at most once per frame, however many callers ask. */
    private void ensureListedPlayers() {
        if (listedPlayersStamp != stamp) {
            listedPlayersStamp = stamp;
            readListedPlayers();
        }
    }

    /** UUID-to-name snapshot of the tab list for the current frame. */
    public Map<UUID, String> listedPlayerNames() {
        ensureListedPlayers();
        return listedNames;
    }

    /** False when the tab list is empty or hidden, so callers never guess. */
    public boolean listedPlayersKnown() {
        ensureListedPlayers();
        return listedPlayersKnown;
    }

    /** UUID of a tracked player entity, or null when it cannot be read. */
    public UUID playerUuid(Object entity) {
        Object uuid = uuidOf(entity);
        return uuid instanceof UUID value ? value : null;
    }

    /** Identity of the current client world; changes on every dimension change. */
    public Object worldRef() {
        return world;
    }

    private void readListedPlayers() {
        listedPlayers.clear();
        listedNames.clear();
        listedPlayersKnown = false;
        Object minecraft = Reflect.instance();
        if (minecraft == null) {
            probeTabList("no minecraft instance");
            return;
        }
        Object listener = null;
        String source = "none";
        for (String type : new String[] {
                "net/minecraft/client/multiplayer/ClientPacketListener",
                "net/minecraft/client/network/ClientPlayNetworkHandler" }) {
            listener = Reflect.fieldOfType(minecraft, type);
            if (listener != null) {
                source = "field";
                break;
            }
        }
        if (listener == null) {
            listener = Reflect.call(minecraft, "getNetworkHandler");
            if (listener != null) {
                source = "getNetworkHandler";
            }
        }
        if (listener == null) {
            probeTabList("no connection object");
            return;
        }

        Collection<?> entries = null;
        String method = "none";
        for (String candidate : new String[] { "getOnlinePlayers", "getListedPlayers", "getPlayerList" }) {
            Object value = Reflect.call(listener, candidate);
            if (value instanceof Collection<?> collection) {
                entries = collection;
                method = candidate;
                if (!collection.isEmpty()) {
                    break;
                }
            }
        }
        if (entries == null) {
            probeTabList("source=" + source + " no player collection on "
                    + listener.getClass().getName());
            return;
        }

        String sample = "";
        for (Object entry : entries) {
            Object profile = Reflect.call(entry, "getProfile");
            Object id = profile == null ? null : Reflect.call(profile, "getId");
            if (id == null && profile != null) {
                id = Reflect.call(profile, "id");
            }
            Object name = profile == null ? null : Reflect.call(profile, "getName");
            if (name == null && profile != null) {
                name = Reflect.call(profile, "name");
            }
            if (sample.isEmpty()) {
                sample = " entry=" + entry.getClass().getName()
                        + " profile=" + (profile == null ? "null" : profile.getClass().getName())
                        + " id=" + (id == null ? "null" : id.getClass().getSimpleName());
            }
            if (id instanceof UUID uuid) {
                listedPlayers.add(uuid);
                listedNames.put(uuid, name instanceof String string ? string : "");
            }
        }
        // A completely hidden tab list is not reliable vanish evidence; one
        // visible entry (usually our own) is enough to trust the rest.
        listedPlayersKnown = !listedPlayers.isEmpty();
        probeTabList("source=" + source + " method=" + method + " size=" + entries.size()
                + " known=" + listedPlayersKnown + sample);
    }

    /** Logs the tab-list read whenever it changes, and every 30 s while it is broken. */
    private void probeTabList(String summary) {
        long now = System.currentTimeMillis();
        if (summary.equals(lastTabProbe) && now - lastTabProbeMillis < 30_000L) {
            return;
        }
        lastTabProbe = summary;
        lastTabProbeMillis = now;
        AgentLog.info("[Bald ESP] tablist " + summary);
    }

    /**
     * Interpolated, de-duplicated box for one entity. Returns null when the
     * entity cannot be read.
     */
    public float[] entityBox(Object entity) {
        int boxId = entityId(entity);
        float[] cachedBox = boxCache.get(boxId);
        if (cachedBox != null) {
            return cachedBox;
        }
        if (boxFailures.contains(boxId)) {
            return null;
        }
        Object bounds = Reflect.call(entity, "getBoundingBox");
        if (bounds == null) {
            bounds = Reflect.callReturning(entity, "net/minecraft/world/phys/AABB", "getBoundingBox");
        }
        float[] current = readBox(bounds);
        if (current == null) {
            current = boxFromPosition(entity);
        }
        if (current == null) {
            boxFailures.add(boxId);
            return null;
        }
        int id = boxId;
        Track track = tracks.get(id);
        if (track == null) {
            track = new Track();
            track.previous = current;
            track.current = current;
            track.tick = (long) worldTick;
            tracks.put(id, track);
        } else if (track.tick != (long) worldTick) {
            track.previous = track.current;
            track.current = current;
            track.tick = (long) worldTick;
        } else {
            track.current = current;
        }
        track.stamp = stamp;
        float delta = Math.max(0.0f, Math.min(1.5f, tickDelta));
        float[] result = new float[6];
        for (int index = 0; index < 6; index++) {
            result[index] = track.previous[index] + (track.current[index] - track.previous[index]) * delta;
        }
        boxCache.put(id, result);
        return result;
    }

    /**
     * Fallback box from the entity position and hitbox size, used when the
     * bounding-box accessor cannot be resolved on this runtime. Without it a
     * single lookup miss hides every entity in the game.
     */
    private static float[] boxFromPosition(Object entity) {
        double x = Worlds.coordinate(entity, "getX", "x");
        double y = Worlds.coordinate(entity, "getY", "y");
        double z = Worlds.coordinate(entity, "getZ", "z");
        Object widthValue = Reflect.call(entity, "getWidth");
        Object heightValue = Reflect.call(entity, "getHeight");
        if (!(widthValue instanceof Number width) || !(heightValue instanceof Number height)
                || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            return null;
        }
        double half = Math.max(0.05, width.doubleValue() * 0.5);
        double tall = Math.max(0.1, height.doubleValue());
        return new float[] { (float) (x - half), (float) y, (float) (z - half),
                (float) (x + half), (float) (y + tall), (float) (z + half) };
    }

    private static float[] readBox(Object box) {
        if (box == null) {
            return null;
        }
        float[] result = new float[6];
        String[] names = { "minX", "minY", "minZ", "maxX", "maxY", "maxZ" };
        for (int index = 0; index < names.length; index++) {
            Object value = Reflect.getField(box, names[index]);
            if (!(value instanceof Number number)) {
                return null;
            }
            result[index] = number.floatValue();
        }
        return result;
    }

    /** Adds an entity box unless another module already drew that entity. */
    public void box(int id, float[] bounds, int color, boolean throughWalls) {
        if (bounds == null || color == 0) {
            return;
        }
        if (!drawn.add(id)) {
            return;
        }
        // Lift the stroke a hair off neighbouring surfaces so coplanar edges do
        // not z-fight against flat ground or blocks.
        float epsilon = 0.002f;
        frame.box(bounds[0] - epsilon, bounds[1] - epsilon, bounds[2] - epsilon,
                bounds[3] + epsilon, bounds[4] + epsilon, bounds[5] + epsilon, color, throughWalls);
    }

    /** Translucent filled box for logout spots and any future fill marker. */
    public void filledBox(float[] bounds, int fill, boolean throughWalls) {
        if (bounds == null || fill == 0) {
            return;
        }
        frame.filledBox(bounds[0], bounds[1], bounds[2], bounds[3], bounds[4], bounds[5],
                fill, throughWalls);
    }

    /** Remembers the box an entity was just drawn at, for stale markers. */
    public void remember(Object entity, float[] bounds) {
        if (bounds == null) {
            return;
        }
        String label = Worlds.isPlayer(entity) ? Worlds.displayName(entity)
                : Worlds.entityTypeId(entity);
        memory.remember(entityId(entity), bounds, label, System.currentTimeMillis());
    }

    /**
     * Last-known markers for entities the server stopped sending, excluding
     * anything currently tracked. These are explicitly not live positions.
     */
    public List<EntityMemory.Marker> staleMarkers(double lifetimeSeconds) {
        long lifetime = (long) (Math.max(1.0, lifetimeSeconds) * 1000.0);
        return memory.stale(presentIds, System.currentTimeMillis(), lifetime);
    }

    public void blockBox(float minX, float minY, float minZ, float maxX, float maxY, float maxZ,
            int color, boolean throughWalls) {
        frame.box(minX, minY, minZ, maxX, maxY, maxZ, color, throughWalls);
    }

    public void label(Object entity, int yOffset, float x, float y, float z,
            String text, int color, int background, float scale) {
        frame.label(entity, yOffset, x, y, z, text, color, background, scale);
    }

    public void tracer(float x, float y, float z, int color, float width) {
        frame.tracer(x, y, z, color, width);
    }

    public void line(float x1, float y1, float z1, float x2, float y2, float z2,
            int color, float width, boolean throughWalls) {
        frame.line(x1, y1, z1, x2, y2, z2, color, width, throughWalls);
    }

    /**
     * Ends the frame: publishes the projected snapshot to the overlay, or draws
     * the same primitives in Minecraft's world pass when the overlay is off.
     */
    public void end() {
        try {
            if (frameSuppressed) {
                frameSuppressed = false;
                return;
            }
            purge();
            reportFrame();
            if (blocked || frame.isEmpty()) {
                EspOverlay.get().submit(EspSnapshot.EMPTY);
                return;
            }
            EspOverlay overlay = EspOverlay.get();
            if (overlayEnabled && overlay.externalPreferred()) {
                EspProjector projector = projector();
                // The world pass is Minecraft's own framebuffer, exactly what a
                // screen capture records, so it is never used while the overlay
                // can host the ESP. Any in-game copy left on screen is a copy
                // Discord and Medal can see, so the overlay is the only place
                // the ESP is drawn. F6 switches the overlay off on purpose and
                // brings the in-game drawing back.
                overlay.submit(projector == null ? EspSnapshot.EMPTY : frame.snapshot(projector));
                lastSubmitNanos = System.nanoTime();
                return;
            }
            drawInGame();
        } catch (Throwable t) {
            Bl.reportFailure("ESP render", t);
        } finally {
            frame.clear();
        }
    }

    private long lastReportMillis;

    /**
     * Periodic one-line status so a launch that draws nothing can be told
     * apart from one whose modules never produced geometry.
     */
    private void reportFrame() {
        long now = System.currentTimeMillis();
        if (now - lastReportMillis < 3000L) {
            return;
        }
        lastReportMillis = now;
        AgentLog.info("[Bald ESP] frame boxes=" + frame.boxes().size()
                + " lines=" + frame.lines().size()
                                + " labels=" + frame.labels().size()
                + " fills=" + frame.fills().size() + " tracers=" + frame.tracers().size()
                + " ents=" + entities.size()
                + " player=" + (player == null ? "none" : !Double.isFinite(playerX)
                        || !Double.isFinite(playerY) || !Double.isFinite(playerZ) ? "unreadable"
                        : Math.round(playerX) + "," + Math.round(playerY) + "," + Math.round(playerZ))
                + " eye=" + Math.round(cameraX) + "," + Math.round(cameraY) + ","
                        + Math.round(cameraZ)
                + " mc=" + (Reflect.instance() == null ? "none" : "ok")
                + " blocked=" + blocked
                + " stale=" + memory.size()
                + ", nearest=" + nearest()
                + " overlayActive=" + EspOverlay.get().isActive()
                + " overlayEnabled=" + overlayEnabled
                + " fb=" + framebufferWidth + "x" + framebufferHeight
                + " " + EspOverlay.get().diagnostics());
    }

    /** Nearest entity of the frame, so an empty ESP can be told from an empty world. */
    private String nearest() {
        Object best = null;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (Object entity : entities) {
            if (entity == player) {
                continue;
            }
            double distance = distanceSquared(entity);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = entity;
            }
        }
        if (best == null) {
            return "none";
        }
        String range = Double.isFinite(bestDistance) ? Long.toString(Math.round(Math.sqrt(bestDistance)))
                : "inf";
        return best.getClass().getSimpleName() + "@" + range;
    }

    private EspProjector projector() {
        if (frameProjectorResolved) {
            return frameProjector;
        }
        frameProjectorResolved = true;
        if (viewMatrix == null || projectionMatrix == null
                || framebufferWidth <= 0 || framebufferHeight <= 0) {
            return null;
        }
        frameProjector = new EspProjector(viewMatrix, projectionMatrix, framebufferWidth,
                framebufferHeight, cameraX, cameraY, cameraZ);
        return frameProjector;
    }

    /**
     * True when a block centre is in front of the camera and near the viewport.
     * BlockESP spends its box budget on these, so highlights that are behind the
     * player no longer crowd out the rest of the configured range.
     */
    public boolean blockOnScreen(float x, float y, float z) {
        EspProjector current = projector();
        if (current == null) {
            return true;
        }
        if (!current.point(x, y, z, screenPoint)) {
            return false;
        }
        // A block that is only just off screen can still have an edge in view,
        // so the margin is generous rather than exact.
        float marginX = Math.max(SCREEN_MARGIN, current.width() * 0.15f);
        float marginY = Math.max(SCREEN_MARGIN, current.height() * 0.15f);
        return screenPoint[0] >= -marginX && screenPoint[1] >= -marginY
                && screenPoint[0] <= current.width() + marginX
                && screenPoint[1] <= current.height() + marginY;
    }

    /** Width of the framebuffer the current snapshot is projected into. */
    public int frameWidth() {
        return framebufferWidth;
    }

    /** Height of the framebuffer the current snapshot is projected into. */
    public int frameHeight() {
        return framebufferHeight;
    }

    /**
     * Projects one world point into the framebuffer pixels of this frame, using
     * the same matrices the ESP boxes use. Modules that draw screen-space HUD
     * elements anchored to entities (the inventory cards) call this during the
     * render pass; false means the point is behind the camera.
     */
    public boolean projectPoint(double x, double y, double z, float[] out) {
        EspProjector current = projector();
        return current != null && current.point(x, y, z, out);
    }

    private void purge() {
        Iterator<Map.Entry<Integer, Track>> iterator = tracks.entrySet().iterator();
        while (iterator.hasNext()) {
            if (iterator.next().getValue().stamp != stamp) {
                iterator.remove();
            }
        }
    }

    private void drawInGame() {
        Object levelRenderer = renderer;
        if (levelRenderer == null) {
            return;
        }
        GizmoDraw.inScope(levelRenderer, ignored -> {
            for (EspFrame.FillPrim fill : frame.fills()) {
                GizmoDraw.filledBox(fill.bounds, fill.fill, fill.throughWalls);
            }
            for (EspFrame.BoxPrim box : frame.boxes()) {
                GizmoDraw.box(box.bounds, box.color, EspPalette.LINE_WIDTH, box.throughWalls);
            }
            for (EspFrame.LinePrim line : frame.lines()) {
                GizmoDraw.line(line.points, line.color, line.width, line.throughWalls);
            }
            double[] origin = tracerOrigin();
            for (EspFrame.TracerPrim tracer : frame.tracers()) {
                GizmoDraw.line(origin[0], origin[1], origin[2],
                        tracer.target[0], tracer.target[1], tracer.target[2],
                        tracer.color, tracer.width, true);
            }
            for (EspFrame.LabelPrim label : frame.labels()) {
                if (label.entity == null) {
                    continue;
                }
                GizmoDraw.entityLabel(label.entity, label.yOffset, label.text,
                        label.color, label.scale, EspPalette.LABEL_BACKGROUND);
            }
        });
    }

    /** Eye position nudged forward, so the tracer start is not inside the near plane. */
    private double[] tracerOrigin() {
        double x = 0.0;
        double y = 0.0;
        double z = 0.0;
        if (EspMath.readVec(Reflect.call(camera, "getCameraPos"), eye)) {
            x = eye[0];
            y = eye[1];
            z = eye[2];
        }
        Object yawValue = Reflect.call(camera, "getYaw");
        Object pitchValue = Reflect.call(camera, "getPitch");
        float yaw = yawValue instanceof Number number ? number.floatValue() : Reflect.yaw();
        float pitch = pitchValue instanceof Number number ? number.floatValue() : Reflect.pitch();
        double yawRadians = Math.toRadians(yaw);
        double pitchRadians = Math.toRadians(pitch);
        double forwardX = -Math.sin(yawRadians) * Math.cos(pitchRadians);
        double forwardY = -Math.sin(pitchRadians);
        double forwardZ = Math.cos(yawRadians) * Math.cos(pitchRadians);
        return new double[] { x + forwardX * 1.2, y + forwardY * 1.2, z + forwardZ * 1.2 };
    }

    /** One in-game switch for the overlay; the modules keep rendering either way. */
    public void toggleOverlay() {
        overlayEnabled = EspOverlay.get().toggle();
        if (overlayEnabled) {
            EspOverlay.get().start();
        } else {
            EspOverlay.get().submit(EspSnapshot.EMPTY);
        }
    }

    public boolean overlayEnabled() {
        return overlayEnabled;
    }

    public String overlayStatus() {
        if (EspOverlay.get().unavailable()) {
            return "in-game (layered overlay unsupported)";
        }
        if (!overlayEnabled) {
            return "overlay off";
        }
        if (!EspOverlay.get().isActive()) {
            return "overlay unavailable";
        }
        return "overlay on (" + EspOverlay.get().passthroughPath()
                + ", capture " + EspOverlay.get().captureExclusion() + ")";
    }

    /** Debug helper used by the projection tests. */
    EspFrame frame() {
        return frame;
    }

    List<EspFrame.BoxPrim> boxes() {
        return frame.boxes();
    }
}
