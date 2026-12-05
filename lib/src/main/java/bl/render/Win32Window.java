package bl.render;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

import org.lwjgl.system.JNI;
import org.lwjgl.system.Library;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.SharedLibrary;
import org.lwjgl.system.windows.Kernel32;
import org.lwjgl.system.windows.POINT;
import org.lwjgl.system.windows.User32;

/**
 * Win32 queries for the game's own window.
 *
 * <p>Deliberately avoids GLFW here: GLFW is not thread-safe, and the overlay
 * thread must read the window geometry while the game thread keeps running.
 * {@code GetClientRect} plus {@code ClientToScreen} return the exact client
 * area in physical screen pixels, which is also the size Minecraft renders to.
 * That makes the overlay follow the game through moves, resizes, DPI changes
 * and borderless fullscreen instead of trusting a cached window size.</p>
 */
public final class Win32Window {

    /** Kept so the native library is never unloaded while this class is live. */
    private static final SharedLibrary USER32;
    private static final long GET_CLIENT_RECT;
    private static final long IS_WINDOW;
    private static final long FIND_WINDOW_EX;
    private static final long WINDOW_PROCESS_ID;
    private static final long GET_FOREGROUND_WINDOW;

    static {
        long clientRect = 0L;
        long isWindow = 0L;
        long findWindowEx = 0L;
        long windowProcessId = 0L;
        long foreground = 0L;
        SharedLibrary library = null;
        try {
            library = Library.loadNative(Win32Window.class, "user32", "user32.dll", false);
            if (library != null) {
                clientRect = library.getFunctionAddress("GetClientRect");
                isWindow = library.getFunctionAddress("IsWindow");
                findWindowEx = library.getFunctionAddress("FindWindowExW");
                windowProcessId = library.getFunctionAddress("GetWindowThreadProcessId");
                foreground = library.getFunctionAddress("GetForegroundWindow");
            }
        } catch (Throwable ignored) {
            clientRect = 0L;
            isWindow = 0L;
            findWindowEx = 0L;
            windowProcessId = 0L;
        }
        USER32 = library;
        GET_CLIENT_RECT = clientRect;
        IS_WINDOW = isWindow;
        FIND_WINDOW_EX = findWindowEx;
        WINDOW_PROCESS_ID = windowProcessId;
        GET_FOREGROUND_WINDOW = foreground;
    }

    /** Last HWND found by {@link #gameWindow()}; revalidated on every call. */
    private static volatile long cachedGameWindow;

    private Win32Window() {
    }

    public static boolean supported() {
        return GET_CLIENT_RECT != 0L;
    }

    /**
     * Reads the client area of {@code hwnd}: {@code out = {x, y, width, height}}
     * with x/y in physical screen pixels. Returns false when the window is gone
     * or has no drawable client area (minimised windows report 0x0).
     */
    public static boolean clientBounds(long hwnd, int[] out) {
        if (hwnd == 0L || GET_CLIENT_RECT == 0L || out == null || out.length < 4) {
            return false;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            long rect = stack.nmalloc(16);
            MemoryUtil.memSet(rect, 0, 16);
            if (JNI.callPPI(hwnd, rect, GET_CLIENT_RECT) == 0) {
                return false;
            }
            int left = MemoryUtil.memGetInt(rect);
            int top = MemoryUtil.memGetInt(rect + 4);
            int width = MemoryUtil.memGetInt(rect + 8) - left;
            int height = MemoryUtil.memGetInt(rect + 12) - top;
            if (width <= 0 || height <= 0) {
                return false;
            }
            POINT origin = POINT.malloc(stack);
            origin.x(left);
            origin.y(top);
            if (!User32.ClientToScreen(hwnd, origin)) {
                return false;
            }
            out[0] = origin.x();
            out[1] = origin.y();
            out[2] = width;
            out[3] = height;
            return true;
        }
    }

    public static boolean visible(long hwnd) {
        return hwnd != 0L && User32.IsWindowVisible(hwnd);
    }

    /**
     * True while {@code hwnd} is the window the user is actually in.
     *
     * <p>Read from Win32 rather than GLFW: on the Vulkan backend GLFW reports no
     * window at all, and an "unknown counts as focused" fallback left the
     * overlay floating over other applications after Alt-Tab.</p>
     */
    public static boolean inForeground(long hwnd) {
        if (hwnd == 0L) {
            return false;
        }
        if (GET_FOREGROUND_WINDOW == 0L) {
            return true;
        }
        long current = JNI.callP(GET_FOREGROUND_WINDOW);
        // Zero means the desktop is switching; do not flicker on that.
        return current == 0L || current == hwnd;
    }

    /** True when {@code hwnd} still names a live window. */
    public static boolean exists(long hwnd) {
        return hwnd != 0L && IS_WINDOW != 0L && JNI.callPI(hwnd, IS_WINDOW) != 0;
    }

    public static boolean minimized(long hwnd) {
        return hwnd != 0L && User32.IsIconic(hwnd);
    }

    /**
     * HWND of the game's own GLFW window, found by window class and owning
     * process rather than by reflection or GLFW.
     *
     * <p>Reflection needs a live class mapping, and GLFW's Win32 accessor needs
     * a current GL context, which a Vulkan backend does not have. Both returned
     * nothing on that launch, so the overlay never appeared and the game
     * framebuffer was suppressed at the same time. Every GLFW window in this
     * process is registered under the {@code GLFW30} window class, so walking
     * that class and keeping the visible window owned by this process finds the
     * game window on every renderer.</p>
     */
    public static long gameWindow() {
        long cached = cachedGameWindow;
        if (cached != 0L && exists(cached) && visible(cached)) {
            return cached;
        }
        cachedGameWindow = 0L;
        if (FIND_WINDOW_EX == 0L || WINDOW_PROCESS_ID == 0L) {
            return 0L;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            int self = Kernel32.GetCurrentProcessId();
            long className = MemoryUtil.memAddress(stack.UTF16("GLFW30"));
            long after = 0L;
            for (int attempt = 0; attempt < 64; attempt++) {
                long hwnd = JNI.callPPPPP(0L, after, className, 0L, FIND_WINDOW_EX);
                if (hwnd == 0L) {
                    return 0L;
                }
                after = hwnd;
                // Another GLFW application owns this window, keep looking.
                if (self != 0 && processId(hwnd) != self) {
                    continue;
                }
                if (!visible(hwnd)) {
                    continue;
                }
                int[] client = new int[4];
                if (clientBounds(hwnd, client)) {
                    cachedGameWindow = hwnd;
                    return hwnd;
                }
            }
        } catch (Throwable ignored) {
            // No game window yet; the caller retries on its next frame.
        }
        return 0L;
    }

    /** Owning process of {@code hwnd}, or 0 when it cannot be read. */
    private static int processId(long hwnd) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            long out = stack.nmalloc(4);
            JNI.callPPI(hwnd, out, WINDOW_PROCESS_ID);
            return MemoryUtil.memGetInt(out);
        }
    }

    /**
     * Finds the GLFW window handle owned by {@code window} without relying on a
     * mapping name that changes between Minecraft versions. The window keeps its
     * native handle in a single {@code long} field; this is the same probe the
     * menu-key poller has always used.
     */
    public static long resolveHandle(Object window) {
        if (window == null) {
            return 0L;
        }
        for (Class<?> type = window.getClass(); type != null; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (field.getType() != long.class || Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                try {
                    field.setAccessible(true);
                    long handle = field.getLong(window);
                    if (handle != 0L && visible(handle)) {
                        return handle;
                    }
                } catch (Throwable ignored) {
                    // A field we may not read; try the next one.
                }
            }
        }
        return 0L;
    }
}
