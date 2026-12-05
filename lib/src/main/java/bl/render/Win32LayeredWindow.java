package bl.render;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;

import org.lwjgl.BufferUtils;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWNativeWin32;
import org.lwjgl.system.JNI;
import org.lwjgl.system.Library;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.SharedLibrary;
import org.lwjgl.system.windows.User32;

/**
 * Transparent, click-through, always-on-top Win32 window that draws a
 * pre-rasterised ARGB bitmap with {@code UpdateLayeredWindowIndirect}.
 *
 * <p>Deliberately creates no OpenGL context: doing that inside a VulkanMod
 * process loses the Vulkan device (VK_ERROR_DEVICE_LOST). A layered window is
 * composited by the desktop and marked with WDA_EXCLUDEFROMCAPTURE, so Discord
 * and Medal cannot record it while the player still sees it.</p>
 */
public final class Win32LayeredWindow {

    private static final int GWL_EXSTYLE = -20;
    private static final long WS_EX_LAYERED = 0x00080000L;
    private static final long WS_EX_TRANSPARENT = 0x00000020L;
    private static final long WS_EX_TOOLWINDOW = 0x00000080L;
    private static final long WS_EX_TOPMOST = 0x00000008L;
    private static final long WS_EX_NOACTIVATE = 0x08000000L;
    private static final long HWND_TOPMOST = -1L;
    private static final int SWP_NOSIZE = 0x0001;
    private static final int SWP_NOMOVE = 0x0002;
    private static final int SWP_NOACTIVATE = 0x0010;
    private static final int SWP_SHOWWINDOW = 0x0040;
    private static final long WDA_EXCLUDEFROMCAPTURE = 0x00000011L;
    private static final int ULW_ALPHA = 0x00000002;
    /** Size of UPDATELAYEREDWINDOWINFO with 64-bit pointers. */
    private static final int UPDATE_INFO_SIZE = 80;

    private static final boolean SUPPORTED;
    private static final long CREATE_COMPATIBLE_DC;
    private static final long CREATE_DIB_SECTION;
    private static final long SELECT_OBJECT;
    private static final long DELETE_OBJECT;
    private static final long DELETE_DC;
    private static final long UPDATE_LAYERED_INDIRECT;
    private static final long SET_WINDOW_DISPLAY_AFFINITY;
    private static final long GET_DEVICE_CAPS;

    static {
        long compatibleDc = 0L;
        long dibSection = 0L;
        long selectObject = 0L;
        long deleteObject = 0L;
        long deleteDc = 0L;
        long updateLayered = 0L;
        long displayAffinity = 0L;
        long deviceCaps = 0L;
        boolean supported = false;
        try {
            SharedLibrary gdi32 = Library.loadNative(Win32LayeredWindow.class, "gdi32", "gdi32.dll", false);
            SharedLibrary user32 = Library.loadNative(Win32LayeredWindow.class, "user32", "user32.dll", false);
            if (gdi32 != null && user32 != null) {
                compatibleDc = gdi32.getFunctionAddress("CreateCompatibleDC");
                dibSection = gdi32.getFunctionAddress("CreateDIBSection");
                selectObject = gdi32.getFunctionAddress("SelectObject");
                deleteObject = gdi32.getFunctionAddress("DeleteObject");
                deleteDc = gdi32.getFunctionAddress("DeleteDC");
                updateLayered = user32.getFunctionAddress("UpdateLayeredWindowIndirect");
                displayAffinity = user32.getFunctionAddress("SetWindowDisplayAffinity");
                deviceCaps = gdi32.getFunctionAddress("GetDeviceCaps");
                supported = compatibleDc != 0L && dibSection != 0L && selectObject != 0L
                        && updateLayered != 0L && displayAffinity != 0L;
            }
        } catch (Throwable ignored) {
            supported = false;
        }
        SUPPORTED = supported;
        CREATE_COMPATIBLE_DC = compatibleDc;
        CREATE_DIB_SECTION = dibSection;
        SELECT_OBJECT = selectObject;
        DELETE_OBJECT = deleteObject;
        DELETE_DC = deleteDc;
        UPDATE_LAYERED_INDIRECT = updateLayered;
        SET_WINDOW_DISPLAY_AFFINITY = displayAffinity;
        GET_DEVICE_CAPS = deviceCaps;
    }

    private long window;
    private long handle;
    private long screenDc;
    private long memoryDc;
    private long bitmap;
    private long previousBitmap;
    private long bits;
    private IntBuffer destination;
    private int width;
    private int height;
    /** Desktop refresh in Hz; the overlay never uploads faster than this. */
    private int refreshHz = 60;
    private boolean shown;
    private boolean presentFailureLogged;
    private Thread owner;
    private volatile String affinity = "not applied";

    private final ByteBuffer bitmapInfo = BufferUtils.createByteBuffer(44);
    private final ByteBuffer bitsPointer = BufferUtils.createByteBuffer(8);
    private final ByteBuffer updateInfo = BufferUtils.createByteBuffer(UPDATE_INFO_SIZE);
    private final ByteBuffer blend = BufferUtils.createByteBuffer(4);
    private final ByteBuffer point = BufferUtils.createByteBuffer(8);
    private final ByteBuffer size = BufferUtils.createByteBuffer(8);

    public static boolean supported() {
        return SUPPORTED;
    }

    /** Refresh rate of the desktop the overlay is drawn on, in Hz. */
    public int refreshRate() {
        return refreshHz;
    }

    /** Creates the hidden window and its backing bitmap. Returns false on failure. */
    public boolean create(int initialWidth, int initialHeight) {
        if (!SUPPORTED) {
            return false;
        }
        owner = Thread.currentThread();
        GLFW.glfwDefaultWindowHints();
        GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_FALSE);
        GLFW.glfwWindowHint(GLFW.GLFW_CLIENT_API, GLFW.GLFW_NO_API);
        window = GLFW.glfwCreateWindow(Math.max(1, initialWidth), Math.max(1, initialHeight),
                "Bald overlay", 0L, 0L);
        if (window == 0L) {
            return false;
        }
        handle = GLFWNativeWin32.glfwGetWin32Window(window);
        if (handle == 0L) {
            return false;
        }
        long style = User32.GetWindowLongPtr(handle, GWL_EXSTYLE);
        style |= WS_EX_LAYERED | WS_EX_TRANSPARENT | WS_EX_TOOLWINDOW | WS_EX_TOPMOST | WS_EX_NOACTIVATE;
        User32.SetWindowLongPtr(handle, GWL_EXSTYLE, style);

        screenDc = User32.GetDC(0L);
        if (screenDc == 0L) {
            return false;
        }
        if (GET_DEVICE_CAPS != 0L) {
            int hertz = JNI.invokePI(screenDc, 116 /* VREFRESH */, GET_DEVICE_CAPS);
            if (hertz >= 24 && hertz <= 500) {
                refreshHz = hertz;
            }
        }
        memoryDc = JNI.callPP(screenDc, CREATE_COMPATIBLE_DC);
        if (memoryDc == 0L) {
            return false;
        }
        blend.put(0, (byte) 0);          // AC_SRC_OVER
        blend.put(1, (byte) 0);          // flags
        blend.put(2, (byte) 0xFF);       // source constant alpha
        blend.put(3, (byte) 1);          // AC_SRC_ALPHA
        return ensureSize(initialWidth, initialHeight);
    }

    /** (Re)creates the DIB when the requested size changed. */
    public boolean ensureSize(int nextWidth, int nextHeight) {
        int safeWidth = Math.max(1, nextWidth);
        int safeHeight = Math.max(1, nextHeight);
        if (safeWidth == width && safeHeight == height && bits != 0L) {
            return true;
        }
        releaseBitmap();
        bitmapInfo.putInt(0, 40);                 // biSize
        bitmapInfo.putInt(4, safeWidth);          // biWidth
        bitmapInfo.putInt(8, -safeHeight);        // biHeight (top-down)
        bitmapInfo.putShort(12, (short) 1);       // biPlanes
        bitmapInfo.putShort(14, (short) 32);      // biBitCount
        bitmapInfo.putInt(16, 0);                 // BI_RGB
        bitmapInfo.putInt(20, 0);                 // biSizeImage
        bitmapInfo.putInt(24, 0);
        bitmapInfo.putInt(28, 0);
        bitmapInfo.putInt(32, 0);
        bitmapInfo.putInt(36, 0);
        bitsPointer.putLong(0, 0L);
        bitmap = JNI.invokePPPPPPP(screenDc, MemoryUtil.memAddress(bitmapInfo), 0L,
                MemoryUtil.memAddress(bitsPointer), 0L, 0L, CREATE_DIB_SECTION);
        if (bitmap == 0L) {
            return false;
        }
        bits = bitsPointer.getLong(0);
        if (bits == 0L) {
            releaseBitmap();
            return false;
        }
        previousBitmap = JNI.callPPP(memoryDc, bitmap, SELECT_OBJECT);
        width = safeWidth;
        height = safeHeight;
        destination = MemoryUtil.memByteBuffer(bits, width * height * 4).asIntBuffer();
        size.putInt(0, width);
        size.putInt(4, height);
        point.putInt(0, 0);
        point.putInt(4, 0);
        return true;
    }

    /** Copies premultiplied ARGB pixels into the window and presents them. */
    public boolean present(int[] pixels) {
        if (bits == 0L || pixels == null || pixels.length < width * height) {
            return false;
        }
        IntBuffer target = destination;
        if (target == null) {
            return false;
        }
        target.clear();
        target.put(pixels, 0, width * height);

        updateInfo.putInt(0, UPDATE_INFO_SIZE);           // cbSize
        updateInfo.putLong(8, 0L);                        // hdcDst (screen)
        updateInfo.putLong(16, 0L);                       // pptDst (keep position)
        updateInfo.putLong(24, MemoryUtil.memAddress(size));
        updateInfo.putLong(32, memoryDc);                 // hdcSrc
        updateInfo.putLong(40, MemoryUtil.memAddress(point));
        updateInfo.putInt(48, 0);                         // crKey
        updateInfo.putLong(56, MemoryUtil.memAddress(blend));
        updateInfo.putInt(64, ULW_ALPHA);
        updateInfo.putLong(72, 0L);                       // prcDirty
        int result = JNI.callPPI(handle, MemoryUtil.memAddress(updateInfo), UPDATE_LAYERED_INDIRECT);
        if (result == 0 && !presentFailureLogged) {
            presentFailureLogged = true;
            bl.AgentLog.error("[Bald ESP] layered window present failed");
        }
        return result != 0;
    }

    /** Positions the window over the game window, in screen pixels. */
    public void move(int x, int y, int nextWidth, int nextHeight) {
        if (handle == 0L) {
            return;
        }
        boolean wasShown = shown;
        User32.SetWindowPos(handle, HWND_TOPMOST, x, y, Math.max(1, nextWidth), Math.max(1, nextHeight),
                SWP_NOACTIVATE | (wasShown ? 0 : SWP_SHOWWINDOW));
        shown = true;
        if (!wasShown) {
            // Applied again on every show: Windows keeps the affinity for the
            // life of the window, but a fresh SetWindowPos(SWP_SHOWWINDOW) is
            // the only moment where a stale value would matter.
            excludeFromCapture();
        }
    }

    /**
     * Re-asserts top-most z-order without moving, resizing or activating. Called
     * periodically so a later always-on-top window cannot bury the overlay.
     */
    public void raise() {
        if (handle == 0L) {
            return;
        }
        User32.SetWindowPos(handle, HWND_TOPMOST, 0, 0, 0, 0,
                SWP_NOMOVE | SWP_NOSIZE | SWP_NOACTIVATE);
    }

    public void hide() {
        if (handle != 0L && shown) {
            User32.ShowWindow(handle, 0 /* SW_HIDE */);
            shown = false;
        }
    }

    /** Marks the window as invisible to screen capture. */
    public String excludeFromCapture() {
        if (handle == 0L || SET_WINDOW_DISPLAY_AFFINITY == 0L) {
            affinity = "no window handle";
            return affinity;
        }
        try {
            int applied = JNI.callPPI(handle, WDA_EXCLUDEFROMCAPTURE, SET_WINDOW_DISPLAY_AFFINITY);
            affinity = applied != 0 ? "excluded" : "refused by Windows";
        } catch (Throwable t) {
            affinity = "unavailable (" + t.getClass().getSimpleName() + ")";
        }
        return affinity;
    }

    /** Last result of {@link #excludeFromCapture()}. */
    public String affinity() {
        return affinity;
    }

    public boolean isShown() {
        return shown;
    }

    /** Native window handle, so callers can confirm it is really visible. */
    public long handle() {
        return handle;
    }

    public void destroy() {
        try {
            hide();
            affinity = "destroyed";
            releaseBitmap();
            if (memoryDc != 0L && DELETE_DC != 0L) {
                JNI.callPI(memoryDc, DELETE_DC);
                memoryDc = 0L;
            }
            if (screenDc != 0L) {
                User32.ReleaseDC(0L, screenDc);
                screenDc = 0L;
            }
            // GLFW may only be touched from the thread that created the
            // window. A JVM shutdown hook is the one caller that is not the
            // game thread; there the window is left for process exit.
            if (window != 0L && Thread.currentThread() == owner) {
                GLFW.glfwDestroyWindow(window);
            }
            window = 0L;
            handle = 0L;
        } catch (Throwable ignored) {
            // Shutting down; nothing left to clean up.
        }
    }

    private void releaseBitmap() {
        if (bitmap != 0L && DELETE_OBJECT != 0L) {
            if (memoryDc != 0L && previousBitmap != 0L && SELECT_OBJECT != 0L) {
                JNI.callPPP(memoryDc, previousBitmap, SELECT_OBJECT);
            }
            JNI.callPI(bitmap, DELETE_OBJECT);
        }
        bitmap = 0L;
        previousBitmap = 0L;
        bits = 0L;
        destination = null;
        width = 0;
        height = 0;
    }
}
