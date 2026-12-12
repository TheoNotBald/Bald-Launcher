package bl.render;

import bl.AgentLog;

import bl.Bl;

/**
 * Transparent, click-through, always-on-top Win32 layered window that draws the
 * ESP and ClickGui outside Minecraft's framebuffer and outside every screen
 * capture.
 *
 * <p>No OpenGL context is created here. Doing that inside a VulkanMod process
 * loses the Vulkan device (VK_ERROR_DEVICE_LOST), which is why an earlier build
 * of this overlay crashed the game. Instead the overlay thread rasterises the
 * frame in software and hands the bitmap to {@code UpdateLayeredWindowIndirect};
 * GDI does the compositing. The window is marked
 * {@code WDA_EXCLUDEFROMCAPTURE}, so Discord screen share and Medal clips do not
 * contain it while the player still sees it.</p>
 *
 * <p>The overlay tracks the game window through Win32 directly
 * ({@code GetClientRect} + {@code ClientToScreen}), never through GLFW, so it
 * follows moves, resizes, DPI changes and borderless fullscreen and can read the
 * geometry from its own thread. It is hidden whenever the game is minimised,
 * unfocused or has no client area, so nothing ever floats over other apps.</p>
 *
 * <p>The game thread only ever calls {@link #submit(EspSnapshot)} with an
 * immutable snapshot; it never rasterises. The window itself is created and
 * destroyed on the game thread, because that thread already runs the Win32
 * message pump through GLFW.</p>
 */
public final class EspOverlay {

    private static final EspOverlay INSTANCE = new EspOverlay();

    public static EspOverlay get() {
        return INSTANCE;
    }

    private volatile EspSnapshot pending = EspSnapshot.EMPTY;
    /**
     * When the last world snapshot arrived. The game submits one per rendered
     * world frame, so an old snapshot means the player has left the world (title
     * screen, disconnect, closing) and the ESP must go away instead of freezing
     * on the desktop.
     */
    private volatile long snapshotStamp;
    private volatile GuiSnapshot gui = null;
    private volatile long guiStamp = 0L;
    private volatile GuiSnapshot hud = null;
    private volatile long hudStamp = 0L;
    private volatile GuiSnapshot completions = null;
    private volatile long completionsStamp = 0L;
    private volatile boolean enabled = true;
    private volatile boolean running;
    private volatile boolean ready;
    private volatile boolean failed;
    private volatile long gameWindow;
    private volatile Object gameWindowObject;
    private volatile String passthrough = "not probed";
    private volatile boolean reportedUnsupported;
    private volatile long lastWaitLog;

    private Thread thread;
    private volatile Win32LayeredWindow window;
    private boolean installedShutdownHook;
    private final SoftCanvas canvas = new SoftCanvas();
    /** Band views over the canvas pixels, one per raster thread. */
    private volatile SoftCanvas[] bands;
    private final int[] bounds = new int[4];

    /** Written by the overlay thread once the ClickGui is actually painted. */
    private volatile boolean guiShowing;
    private boolean paintedOnce;
    private int presentFailures;
    private int frameErrors;
    /** When the window first failed to show itself with content waiting. */
    private long showGraceNanos;
    private volatile long paints;
    /** Last time a frame was confirmed on screen and the last real upload. */
    private volatile long lastPaintNanos;
    private volatile long lastGuiPaintNanos;
    private long lastPresentNanos;
    /** Minimum gap between uploads: one per monitor refresh. */
    private long presentIntervalNanos = 8_000_000L;
    /** Fingerprint of the pixels already on screen. */
    private long lastSignature;
    /** Set when the bitmap on screen cannot be trusted (show, move, resize). */
    private boolean repaintNeeded = true;
    private volatile int presentRate;
    private long rateStartNanos;
    private long rateStartPaints;
    private int lastX = Integer.MIN_VALUE;
    private int lastY = Integer.MIN_VALUE;
    private int lastWidth = Integer.MIN_VALUE;
    private int lastHeight = Integer.MIN_VALUE;

    private EspOverlay() {
    }

    public boolean isEnabled() {
        return enabled;
    }

    public boolean isActive() {
        return enabled && ready && !failed && window != null;
    }

    /**
     * True when the overlay can and should host the ESP and the ClickGui. The
     * game thread checks this before falling back to its own framebuffer, which
     * is exactly the drawing a screen capture would see.
     */
    public boolean externalPreferred() {
        return enabled && !failed && !unavailable() && window != null;
    }

    /**
     * True when this runtime cannot host the layered window at all. There is no
     * VulkanMod exclusion any more: the overlay never touches OpenGL, so it runs
     * on the Vulkan backend too.
     */
    public boolean unavailable() {
        return !Win32LayeredWindow.supported() || !Win32Window.supported();
    }

    public String passthroughPath() {
        return passthrough;
    }

    /** Result of hiding this window from Discord, Medal and other captures. */
    public String captureExclusion() {
        Win32LayeredWindow layered = window;
        return layered != null ? layered.affinity() : "window missing";
    }

    /** True when the window itself is excluded from display capture. */
    public boolean captureExcluded() {
        return "excluded".equals(captureExclusion());
    }

    /** True when the overlay window cannot take mouse focus from the game. */
    public boolean passthroughSupported() {
        return "layered-transparent".equals(passthrough);
    }

    /**
     * True when this runtime should host the ESP and the dashboard. The window
     * may not be created yet; {@link #start()} creates it on the game thread,
     * which is what keeps the first dashboard frame out of the game window.
     */
    public boolean canHost() {
        return enabled && !failed && !unavailable();
    }

    /**
     * True when the overlay has actually put a frame on screen in the last
     * quarter second. The game thread owns its own framebuffer and only stops
     * drawing there while this is true, so a window that exists but never paints
     * can no longer hide the ESP and the ClickGui from the player.
     */
    public boolean painting() {
        long last = lastPaintNanos;
        return enabled && !failed && last != 0L && System.nanoTime() - last < PAINT_GRACE_NANOS;
    }

    /** True when the ClickGui itself is on screen in the overlay right now. */
    public boolean guiPainting() {
        long last = lastGuiPaintNanos;
        return enabled && !failed && guiShowing && last != 0L
                && System.nanoTime() - last < PAINT_GRACE_NANOS;
    }

    /**
     * How long the game thread trusts the last present before drawing itself.
     * A single slow frame must not flash the captured copy back onto the screen
     * while the overlay is still alive, so the grace covers several frames; a
     * window that is really gone stops being trusted by {@link #fail()} at once.
     */
    private static final long PAINT_GRACE_NANOS = 2_000_000_000L;

    /** How long the last world snapshot stays valid after the world pass stops. */
    private static final long SNAPSHOT_STALE_NANOS = 1_000_000_000L;

    /**
     * True once this window has actually painted a ClickGui frame. The game
     * thread uses this only for diagnostics; suppression of the framebuffer no
     * longer depends on it, because a late first frame must not leak the GUI.
     */
    public boolean guiShowing() {
        Win32LayeredWindow layered = window;
        return guiShowing && layered != null && layered.isShown();
    }

    /**
     * One-line state for the periodic agent log: whether the window is really
     * shown, whether the GUI is painted there, and the exact rectangle it
     * follows. This is what tells a working overlay apart from a silent
     * fallback into Minecraft's own framebuffer.
     */
    public String diagnostics() {
        Win32LayeredWindow layered = window;
        String rect = lastWidth == Integer.MIN_VALUE ? "none"
                : lastWidth + "x" + lastHeight + "@" + lastX + "," + lastY;
        return "overlayShown=" + (layered != null && layered.isShown())
                + " overlayGui=" + guiShowing()
                + " overlayRect=" + rect
                + " painting=" + painting()
                + " capture=" + captureExclusion()
                + " hwnd=0x" + Long.toHexString(gameWindow)
                + " focused=" + Win32Window.inForeground(gameWindow)
                + " paints=" + paints
                + " hz=" + presentRate
                + " mode=" + (failed ? "in-game" : "overlay");
    }

    /** Draws the ClickGui in the overlay; null returns to the game's framebuffer. */
    public void submitGui(GuiSnapshot snapshot) {
        gui = snapshot == null || snapshot.isEmpty() ? null : snapshot;
        guiStamp = System.nanoTime();
    }

    /** Draws a HUD display list over the world/ESP, without opening a screen. */
    public void submitHud(GuiSnapshot snapshot) {
        hud = snapshot == null || snapshot.isEmpty() ? null : snapshot;
        hudStamp = System.nanoTime();
    }

    /** Draws the chat command list in the overlay, outside every capture. */
    public void submitCompletions(GuiSnapshot snapshot) {
        completions = snapshot == null || snapshot.isEmpty() ? null : snapshot;
        completionsStamp = System.nanoTime();
    }

    public void attachGameWindow(long handle) {
        if (handle != 0L) {
            gameWindow = handle;
        }
    }

    /** Attaches the game's {@code Window} object; the handle is resolved lazily. */
    public void attachGameWindow(Object window) {
        if (window != null) {
            gameWindowObject = window;
            long handle = Win32Window.resolveHandle(window);
            if (handle != 0L) {
                gameWindow = handle;
            }
        }
    }

    public void submit(EspSnapshot snapshot) {
        pending = snapshot == null ? EspSnapshot.EMPTY : snapshot;
        snapshotStamp = System.nanoTime();
    }

    public boolean toggle() {
        enabled = !enabled;
        if (enabled) {
            start();
        }
        return enabled;
    }

    /**
     * Creates the window on the calling thread (the game thread, which already
     * pumps Win32 messages) and starts the raster thread.
     */
    public synchronized void start() {
        if (running || failed) {
            return;
        }
        if (unavailable()) {
            if (!reportedUnsupported) {
                reportedUnsupported = true;
                AgentLog.info("[Bald ESP] layered window APIs unavailable; drawing in-game");
            }
            return;
        }
        if (window == null) {
            Win32LayeredWindow layered = new Win32LayeredWindow();
            if (!layered.create(320, 240)) {
                failed = true;
                AgentLog.error("[Bald ESP] Windows refused to create the layered overlay window");
                return;
            }
            // WS_EX_TRANSPARENT makes the window click-through, so mouse input,
            // the cursor grab and the ClickGui's own input handling stay in-game.
            passthrough = "layered-transparent";
            window = layered;
            AgentLog.info("[Bald ESP] window capture exclusion: " + layered.excludeFromCapture());
        }
        running = true;
        if (!installedShutdownHook) {
            installedShutdownHook = true;
            try {
                Runtime.getRuntime().addShutdownHook(new Thread(this::shutdown, "Bald ESP overlay shutdown"));
            } catch (Throwable t) {
                Bl.reportFailure("ESP overlay shutdown hook", t);
            }
        }
        Win32LayeredWindow active = window;
        int hz = Math.max(30, Math.min(500, active == null ? 60 : active.refreshRate()));
        presentIntervalNanos = Math.max(2_000_000L, 1_000_000_000L / hz);
        repaintNeeded = true;
        thread = new Thread(this::run, "Bald ESP overlay");
        thread.setDaemon(true);
        thread.start();
        AgentLog.info("[Bald ESP] overlay window ready (software layered, no GL), passthrough: "
                + passthrough + ", capture: " + captureExclusion() + ", present<=" + hz + "Hz");
    }

    public synchronized void shutdown() {
        if (!running && window == null) {
            return;
        }
        running = false;
        pending = EspSnapshot.EMPTY;
        gui = null;
        hud = null;
        completions = null;
        guiShowing = false;
        Thread worker = thread;
        thread = null;
        if (worker != null && worker != Thread.currentThread()) {
            try {
                worker.join(1500L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        destroy();
    }

    private void run() {
        ready = true;
        try {
            while (running) {
                int wait = 2;
                try {
                    wait = frame();
                    frameErrors = 0;
                } catch (Throwable t) {
                    // One failed frame must not hand the ESP and the ClickGui
                    // back to Minecraft's framebuffer, where every capture sees
                    // them, for the rest of the session.
                    if (++frameErrors == 1) {
                        Bl.reportFailure("ESP overlay frame", t);
                    } else if (frameErrors >= 180) {
                        fail("the overlay keeps failing to draw");
                        break;
                    }
                }
                try {
                    // A skipped tick is cheap: the loop wakes again in a few
                    // milliseconds, which is enough to follow the camera without
                    // spinning while nothing on screen has changed.
                    Thread.sleep(Math.max(1, Math.min(8, wait)));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        } catch (Throwable t) {
            failed = true;
            Bl.reportFailure("ESP overlay", t);
        } finally {
            ready = false;
            running = false;
        }
    }

    private int frame() {
        Win32LayeredWindow layered = window;
        if (layered == null || failed) {
            return 8;
        }
        EspSnapshot snapshot = pending;
        GuiSnapshot guiSnapshot = gui;
        GuiSnapshot hudSnapshot = hud;
        GuiSnapshot completionsSnapshot = completions;
        long stampNow = System.nanoTime();
        // A screen that closes without going through Bl.closeMenu would otherwise
        // leave its last frame on the desktop, so the snapshot has to stay fresh.
        boolean guiMode = guiSnapshot != null && stampNow - guiStamp < 400_000_000L;
        // The world pass stops when the player leaves the world, and then the
        // last snapshot is the only thing left for the overlay to draw. It is
        // expired instead of staying on screen over the title screen.
        boolean worldMode = !guiMode && snapshot != null && !snapshot.isEmpty()
                && stampNow - snapshotStamp < SNAPSHOT_STALE_NANOS;
        boolean hudMode = !guiMode && hudSnapshot != null
                && stampNow - hudStamp < 400_000_000L;
        boolean completionsMode = !guiMode && completionsSnapshot != null
                && stampNow - completionsStamp < 400_000_000L;
        if (!guiMode && !worldMode && !hudMode && !completionsMode) {
            hide();
            showGraceNanos = 0L;
            return 4;
        }

        long game = gameWindow;
        if (game != 0L && !Win32Window.exists(game)) {
            gameWindow = 0L;
            game = 0L;
        }
        if (game == 0L) {
            // Class-based lookup first: it needs no GL context, so it also works
            // on the Vulkan backend where GLFW hands out no window at all.
            game = Win32Window.gameWindow();
            if (game == 0L) {
                game = Win32Window.resolveHandle(gameWindowObject);
            }
            if (game != 0L) {
                gameWindow = game;
                AgentLog.info("[Bald ESP] game window resolved: 0x" + Long.toHexString(game));
            }
        }
        if (game == 0L) {
            hide();
            waitFor("no Minecraft window handle");
            stall("the game window handle could not be resolved");
            return 8;
        }
        if (!Win32Window.clientBounds(game, bounds)) {
            hide();
            waitFor("no client area (minimised or hidden)");
            if (Win32Window.visible(game) && !Win32Window.minimized(game)) {
                // Visible, not minimised, yet no client area: the handle is a
                // GLFW pointer rather than an HWND, and User32 cannot read it.
                stall("the game window reports no client area");
            } else {
                showGraceNanos = 0L;
            }
            return 8;
        }
        // The game window must be the one the user is actually in, read live from
        // Win32. GLFW focus is unreliable on the Vulkan backend and could report
        // "focused" forever, which left the ClickGui and the ESP hanging over
        // other applications after Alt-Tab.
        if (!Win32Window.inForeground(game) || Win32Window.minimized(game)
                || !Win32Window.visible(game)) {
            hide();
            showGraceNanos = 0L;
            return 4;
        }

        int gameX = bounds[0];
        int gameY = bounds[1];
        int gameWidth = bounds[2];
        int gameHeight = bounds[3];

        if (gameX != lastX || gameY != lastY || gameWidth != lastWidth || gameHeight != lastHeight) {
            layered.move(gameX, gameY, gameWidth, gameHeight);
            lastX = gameX;
            lastY = gameY;
            lastWidth = gameWidth;
            lastHeight = gameHeight;
            repaintNeeded = true;
        }
        if (!layered.ensureSize(gameWidth, gameHeight)) {
            hide();
            stall("the overlay bitmap could not be allocated");
            return 8;
        }

        long now = System.nanoTime();
        boolean shown = layered.isShown();
        if (shown && now - lastPresentNanos < presentIntervalNanos) {
            // The monitor cannot show more than one upload per refresh, so a
            // newer frame waits here instead of being uploaded and never seen.
            touch(now, guiMode);
            return 1;
        }

        // Fingerprint before touching any pixels: a frame identical to the one
        // already on screen is left alone. Re-uploading a full-screen surface
        // that has not changed is pure desktop-compositor work, and it was what
        // kept the window manager busy while the player stood still.
        long signature = signatureOf(snapshot, guiSnapshot, guiMode,
                hudSnapshot, hudMode, completionsSnapshot, completionsMode,
                gameX, gameY, gameWidth, gameHeight);
        if (!repaintNeeded && shown && signature == lastSignature) {
            touch(now, guiMode);
            // Nothing new to show, so hold the next comparison until a whole
            // refresh has passed rather than hashing thousands of coordinates
            // hundreds of times a second.
            lastPresentNanos = now;
            return 4;
        }

        prepareCanvas(gameWidth, gameHeight);
        if (guiMode) {
            paintBands(target -> paintGui(target, guiSnapshot, gameWidth, gameHeight));
        } else {
            paintBands(target -> {
                if (worldMode) {
                    paintEsp(target, snapshot, gameWidth, gameHeight);
                }
                if (hudMode) {
                    paintGui(target, hudSnapshot, gameWidth, gameHeight);
                }
                if (completionsMode) {
                    paintGui(target, completionsSnapshot, gameWidth, gameHeight);
                }
            });
        }
        boolean painted = layered.present(canvas.pixels());
        guiShowing = guiMode && painted;
        if (painted) {
            long paintedAt = System.nanoTime();
            lastPaintNanos = paintedAt;
            lastPresentNanos = paintedAt;
            lastSignature = signature;
            repaintNeeded = false;
            if (guiMode) {
                lastGuiPaintNanos = paintedAt;
            }
            presentFailures = 0;
            paints++;
            if (rateStartNanos == 0L) {
                rateStartNanos = paintedAt;
                rateStartPaints = paints;
            } else if (paintedAt - rateStartNanos >= 1_000_000_000L) {
                presentRate = (int) ((paints - rateStartPaints) * 1_000_000_000L
                        / (paintedAt - rateStartNanos));
                rateStartNanos = paintedAt;
                rateStartPaints = paints;
            }
            // Re-assert top-most rarely: every SetWindowPos makes the desktop
            // window manager recompose the surface, which showed up as a small
            // jump of the whole overlay.
            if (paints % 600L == 0L) {
                layered.raise();
            }
            if (!paintedOnce) {
                paintedOnce = true;
                AgentLog.info("[Bald ESP] overlay painting " + gameWidth + "x" + gameHeight
                        + " at " + gameX + "," + gameY + ", hwnd=0x" + Long.toHexString(game)
                        + ", capture " + layered.affinity());
            }
        } else if (++presentFailures >= 20) {
            fail("the layered window keeps refusing frames");
            return 8;
        }
        // SetWindowPos asked Windows to show the window. If it is still not
        // visible it would swallow the ESP and the ClickGui, so the framebuffer
        // path takes the drawing back after two seconds.
        if (Win32Window.visible(layered.handle())) {
            showGraceNanos = 0L;
        } else {
            stall("the overlay window never became visible");
        }
        return 2;
    }

    /**
     * Keeps the "a frame is on screen" timestamps fresh without uploading
     * anything. Without this a static overlay would look dead after two seconds
     * and the game thread would start drawing the ESP in its own framebuffer,
     * where every screen capture sees it.
     */
    private void touch(long now, boolean guiMode) {
        lastPaintNanos = now;
        if (guiMode) {
            lastGuiPaintNanos = now;
            guiShowing = true;
        }
    }

    /** Counts continuous failure to show the overlay, then gives up on it. */
    private void stall(String reason) {
        long now = System.nanoTime();
        if (showGraceNanos == 0L) {
            showGraceNanos = now;
        } else if (now - showGraceNanos > 2_000_000_000L) {
            fail(reason);
        }
    }

    /**
     * Gives the drawing back to Minecraft's own framebuffer. An ESP or ClickGui
     * the player cannot see at all is worse than one a capture can see, so this
     * is the last resort when the window cannot be shown or fed.
     */
    private void fail(String reason) {
        if (failed) {
            return;
        }
        failed = true;
        running = false;
        lastPaintNanos = 0L;
        lastGuiPaintNanos = 0L;
        hide();
        AgentLog.error("[Bald ESP] " + reason
                + "; drawing in-game again so the ESP and ClickGui stay visible");
    }

    private void waitFor(String reason) {
        long now = System.currentTimeMillis();
        if (now - lastWaitLog < 5000L) {
            return;
        }
        lastWaitLog = now;
        AgentLog.info("[Bald ESP] overlay waiting: " + reason);
    }

    private void hide() {
        guiShowing = false;
        lastGuiPaintNanos = 0L;
        repaintNeeded = true;
        Win32LayeredWindow layered = window;
        if (layered != null && layered.isShown()) {
            layered.hide();
        }
        lastX = Integer.MIN_VALUE;
        lastY = Integer.MIN_VALUE;
        lastWidth = Integer.MIN_VALUE;
        lastHeight = Integer.MIN_VALUE;
    }

    /** Owns the pixel buffer and splits it into one band per raster thread. */
    private void prepareCanvas(int width, int height) {
        if (width != canvas.width() || height != canvas.height() || bands == null) {
            canvas.resize(width, height);
            rebuildBands(width, height);
        }
        canvas.clear();
    }

    private void rebuildBands(int width, int height) {
        int threads = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() - 1));
        if (width < 256 || height < 256) {
            threads = 1;
        }
        SoftCanvas[] group = new SoftCanvas[threads];
        int rows = (height + threads - 1) / threads;
        for (int index = 0; index < threads; index++) {
            int top = index * rows;
            int bottom = Math.min(height, top + rows);
            group[index] = new SoftCanvas(canvas.pixels(), width, height, top, bottom);
        }
        bands = group;
    }

    private void paintBands(java.util.function.Consumer<SoftCanvas> job) {
        SoftCanvas[] group = bands;
        if (group == null || group.length <= 1) {
            job.accept(canvas);
            return;
        }
        java.util.stream.IntStream.range(0, group.length).parallel()
                .forEach(index -> job.accept(group[index]));
    }

    private static final long HASH_SEED = 0xcbf29ce484222325L;
    private static final long HASH_PRIME = 0x100000001b3L;

    private static long mix(long hash, int value) {
        hash ^= value & 0xFFFFFFFFL;
        return hash * HASH_PRIME;
    }

    private static long mixFloats(long hash, float[] values) {
        for (int index = 0; index < values.length; index++) {
            hash = mix(hash, Float.floatToIntBits(values[index]));
        }
        return hash;
    }

    private static long mixInts(long hash, int[] values) {
        for (int index = 0; index < values.length; index++) {
            hash = mix(hash, values[index]);
        }
        return hash;
    }

    /**
     * Fingerprint of exactly what would be rasterised. A frame identical to the
     * one already on screen is not cleared, rasterised or uploaded again: the
     * desktop compositor keeps showing the bitmap it already has. Uploading an
     * unchanged full-screen surface was what kept the window manager busy, and
     * it cost the game frames for nothing.
     */
    private long signatureOf(EspSnapshot snapshot, GuiSnapshot guiSnapshot, boolean guiMode,
            GuiSnapshot hudSnapshot, boolean hudMode,
            GuiSnapshot completionsSnapshot, boolean completionsMode,
            int x, int y, int width, int height) {
        long hash = HASH_SEED;
        hash = mix(hash, x);
        hash = mix(hash, y);
        hash = mix(hash, width);
        hash = mix(hash, height);
        hash = mix(hash, guiMode ? 1 : 2);
        if (guiMode) {
            return hashGui(hash, guiSnapshot);
        }
        hash = mix(hash, snapshot.width);
        hash = mix(hash, snapshot.height);
        hash = mixFloats(hash, snapshot.segments);
        hash = mixFloats(hash, snapshot.solids);
        hash = mixInts(hash, snapshot.colors);
        hash = mixInts(hash, snapshot.solidColors);
        hash = mix(hash, snapshot.labels.length);
        for (EspSnapshot.Label label : snapshot.labels) {
            hash = mix(hash, Float.floatToIntBits(label.x()));
            hash = mix(hash, Float.floatToIntBits(label.y()));
            hash = mix(hash, Float.floatToIntBits(label.scale()));
            hash = mix(hash, label.color());
            hash = mix(hash, label.background());
            hash = mix(hash, label.text().hashCode());
        }
        if (hudMode) {
            hash = hashGui(hash, hudSnapshot);
        }
        if (completionsMode) {
            hash = hashGui(hash, completionsSnapshot);
        }
        return hash;
    }

    private static long hashGui(long hash, GuiSnapshot snapshot) {
        hash = mix(hash, snapshot.width);
        hash = mix(hash, snapshot.height);
        hash = mix(hash, snapshot.primitives.length);
        for (GuiSnapshot.Primitive primitive : snapshot.primitives) {
            hash = mix(hash, Float.floatToIntBits(primitive.clipX0()));
            hash = mix(hash, Float.floatToIntBits(primitive.clipY0()));
            hash = mix(hash, Float.floatToIntBits(primitive.clipX1()));
            hash = mix(hash, Float.floatToIntBits(primitive.clipY1()));
            if (primitive instanceof GuiSnapshot.Rect rect) {
                hash = mix(hash, Float.floatToIntBits(rect.x0()));
                hash = mix(hash, Float.floatToIntBits(rect.y0()));
                hash = mix(hash, Float.floatToIntBits(rect.x1()));
                hash = mix(hash, Float.floatToIntBits(rect.y1()));
                hash = mix(hash, rect.top());
                hash = mix(hash, rect.bottom());
            } else if (primitive instanceof GuiSnapshot.Text text) {
                hash = mix(hash, Float.floatToIntBits(text.x()));
                hash = mix(hash, Float.floatToIntBits(text.y()));
                hash = mix(hash, Float.floatToIntBits(text.scale()));
                hash = mix(hash, text.color());
                hash = mix(hash, text.value().hashCode());
            } else if (primitive instanceof GuiSnapshot.Icon icon) {
                hash = mix(hash, Float.floatToIntBits(icon.x()));
                hash = mix(hash, Float.floatToIntBits(icon.y()));
                hash = mix(hash, Float.floatToIntBits(icon.size()));
                hash = mix(hash, icon.key().hashCode());
            }
        }
        return hash;
    }

    private void paintEsp(SoftCanvas target, EspSnapshot snapshot, int width, int height) {
        if (snapshot.width <= 0 || snapshot.height <= 0) {
            return;
        }
        float scaleX = width / (float) snapshot.width;
        float scaleY = height / (float) snapshot.height;

        // Translucent fills go down first so the stroked outlines stay on top.
        float[] solids = snapshot.solids;
        int[] solidColors = snapshot.solidColors;
        for (int index = 0, colorIndex = 0; index + 7 < solids.length
                && colorIndex < solidColors.length; index += 8, colorIndex++) {
            target.fillQuad(solids[index] * scaleX, solids[index + 1] * scaleY,
                    solids[index + 2] * scaleX, solids[index + 3] * scaleY,
                    solids[index + 4] * scaleX, solids[index + 5] * scaleY,
                    solids[index + 6] * scaleX, solids[index + 7] * scaleY,
                    solidColors[colorIndex]);
        }

        float[] segments = snapshot.segments;
        int[] colors = snapshot.colors;
        for (int index = 0; index + 4 < segments.length; index += 5) {
            target.line(segments[index] * scaleX, segments[index + 1] * scaleY,
                    segments[index + 2] * scaleX, segments[index + 3] * scaleY,
                    segments[index + 4], colors[index / 5]);
        }

        for (EspSnapshot.Label label : snapshot.labels) {
            float textWidth = BitmapFont.width(label.text(), label.scale()) * scaleX;
            float textHeight = BitmapFont.height(label.scale()) * scaleY;
            float centerX = label.x() * scaleX;
            float top = label.y() * scaleY;
            int background = label.background();
            if (((background >>> 24) & 0xFF) > 0) {
                target.fillRect(centerX - textWidth * 0.5f - 3.0f, top - 1.0f,
                        centerX + textWidth * 0.5f + 3.0f, top + textHeight + 1.0f, background);
            }
            target.text(label.text(), centerX - textWidth * 0.5f, top, label.scale() * scaleY,
                    label.color());
        }
    }

    /** Paints a recorded ClickGui display list, honouring each primitive's clip. */
    private void paintGui(SoftCanvas target, GuiSnapshot snapshot, int width, int height) {
        float scaleX = width / (float) Math.max(1, snapshot.width);
        float scaleY = height / (float) Math.max(1, snapshot.height);
        for (GuiSnapshot.Primitive primitive : snapshot.primitives) {
            target.setClip(primitive.clipX0() * scaleX, primitive.clipY0() * scaleY,
                    primitive.clipX1() * scaleX, primitive.clipY1() * scaleY);
            if (primitive instanceof GuiSnapshot.Rect box) {
                target.gradientRect(box.x0() * scaleX, box.y0() * scaleY,
                        box.x1() * scaleX, box.y1() * scaleY, box.top(), box.bottom());
            } else if (primitive instanceof GuiSnapshot.Text text) {
                target.text(text.value(), text.x() * scaleX, text.y() * scaleY,
                        text.scale() * scaleY, text.color());
            } else if (primitive instanceof GuiSnapshot.Icon icon) {
                target.icon(icon.pixels(), icon.x() * scaleX, icon.y() * scaleY,
                        icon.size() * scaleX);
            }
        }
        target.clearClip();
    }

    /** Runs on the game thread, the thread that created the window. */
    private void destroy() {
        try {
            Win32LayeredWindow layered = window;
            window = null;
            if (layered != null) {
                layered.destroy();
            }
        } catch (Throwable t) {
            Bl.reportFailure("ESP overlay teardown", t);
        } finally {
            guiShowing = false;
            AgentLog.info("[Bald ESP] overlay window destroyed");
        }
    }
}
