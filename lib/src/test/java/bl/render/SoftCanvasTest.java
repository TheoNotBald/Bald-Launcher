package bl.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class SoftCanvasTest {

    private static int alpha(int pixel) {
        return (pixel >>> 24) & 0xFF;
    }

    @Test
    void clearLeavesEveryPixelTransparent() {
        SoftCanvas canvas = new SoftCanvas();
        canvas.resize(4, 4);
        canvas.fillRect(0.0f, 0.0f, 4.0f, 4.0f, 0xFFFFFFFF);
        canvas.clear();
        for (int pixel : canvas.pixels()) {
            assertEquals(0, pixel);
        }
    }

    @Test
    void fillRectBlendsAnOpaqueColourIntoItsPixels() {
        SoftCanvas canvas = new SoftCanvas();
        canvas.resize(5, 5);
        canvas.clear();
        canvas.fillRect(1.0f, 1.0f, 3.0f, 3.0f, 0xFFFF0000);
        assertEquals(0, canvas.pixels()[0]);
        assertEquals(0xFFFF0000, canvas.pixels()[1 * 5 + 1]);
        assertEquals(0xFFFF0000, canvas.pixels()[2 * 5 + 2]);
        assertEquals(0, canvas.pixels()[3 * 5 + 3]);
    }

    @Test
    void fillRectStoresPremultipliedColour() {
        SoftCanvas canvas = new SoftCanvas();
        canvas.resize(2, 2);
        canvas.clear();
        canvas.fillRect(0.0f, 0.0f, 2.0f, 2.0f, 0x80FFFFFF);
        int pixel = canvas.pixels()[0];
        assertEquals(0x80808080, pixel);
    }

    @Test
    void clipStopsDrawingOutsideItsRectangle() {
        SoftCanvas canvas = new SoftCanvas();
        canvas.resize(6, 6);
        canvas.clear();
        canvas.setClip(1.0f, 1.0f, 3.0f, 3.0f);
        canvas.fillRect(0.0f, 0.0f, 6.0f, 6.0f, 0xFFFFFFFF);
        assertEquals(0, alpha(canvas.pixels()[0]));
        assertEquals(255, alpha(canvas.pixels()[1 * 6 + 1]));
        assertEquals(255, alpha(canvas.pixels()[2 * 6 + 2]));
        assertEquals(0, alpha(canvas.pixels()[3 * 6 + 3]));
        canvas.clearClip();
        canvas.fillRect(0.0f, 0.0f, 6.0f, 6.0f, 0xFFFFFFFF);
        assertEquals(255, alpha(canvas.pixels()[0]));
    }

    @Test
    void gradientRectRunsFromTopToBottom() {
        SoftCanvas canvas = new SoftCanvas();
        canvas.resize(2, 4);
        canvas.clear();
        canvas.gradientRect(0.0f, 0.0f, 2.0f, 4.0f, 0xFFFF0000, 0xFF0000FF);
        int top = canvas.pixels()[0];
        int bottom = canvas.pixels()[3 * 2];
        assertTrue(((top >>> 16) & 0xFF) > 200);
        assertTrue((top & 0xFF) < 60);
        assertTrue((bottom & 0xFF) > 200);
        assertTrue(((bottom >>> 16) & 0xFF) < 60);
    }

    @Test
    void triangleFillCoversItsInterior() {
        SoftCanvas canvas = new SoftCanvas();
        canvas.resize(8, 8);
        canvas.clear();
        canvas.fillTriangle(0.0f, 0.0f, 8.0f, 0.0f, 0.0f, 8.0f, 0xFFFFFFFF);
        assertEquals(255, alpha(canvas.pixels()[1 * 8 + 1]));
        assertEquals(0, alpha(canvas.pixels()[7 * 8 + 7]));
    }

    @Test
    void lineCoversTheSegmentOnly() {
        SoftCanvas canvas = new SoftCanvas();
        canvas.resize(12, 12);
        canvas.clear();
        canvas.line(2.0f, 2.0f, 10.0f, 10.0f, 1.0f, 0xFFFFFFFF);
        assertEquals(255, alpha(canvas.pixels()[6 * 12 + 6]));
        assertEquals(0, alpha(canvas.pixels()[0]));
        assertEquals(0, alpha(canvas.pixels()[11 * 12 + 0]));
    }

    @Test
    void textDrawsGlyphPixelsButNotBeyondTheGlyph() {
        SoftCanvas canvas = new SoftCanvas();
        canvas.resize(32, 16);
        canvas.clear();
        canvas.text("A", 0.0f, 0.0f, 1.0f, 0xFFFFFFFF);
        boolean drew = false;
        for (int y = 0; y < BitmapFont.GLYPH_HEIGHT; y++) {
            for (int x = 0; x < BitmapFont.GLYPH_WIDTH; x++) {
                if (alpha(canvas.pixels()[y * 32 + x]) != 0) {
                    drew = true;
                }
            }
        }
        assertTrue(drew);
        assertEquals(0, alpha(canvas.pixels()[BitmapFont.GLYPH_HEIGHT * 32]));
    }

    @Test
    void iconBlitsItsNearestNeighbourSamples() {
        int[] icon = new int[16 * 16];
        icon[0] = 0xFFFF00FF;
        SoftCanvas canvas = new SoftCanvas();
        canvas.resize(16, 16);
        canvas.clear();
        canvas.icon(icon, 0.0f, 0.0f, 16.0f);
        assertEquals(0xFFFF00FF, canvas.pixels()[0]);
        assertEquals(0, canvas.pixels()[15 * 16 + 15]);
    }

    @Test
    void resizeClearsAndKeepsClipInsideTheBuffer() {
        SoftCanvas canvas = new SoftCanvas();
        canvas.resize(3, 3);
        canvas.fillRect(0.0f, 0.0f, 3.0f, 3.0f, 0xFFFFFFFF);
        canvas.resize(2, 2);
        assertEquals(2, canvas.width());
        assertEquals(2, canvas.height());
        assertEquals(4, canvas.pixels().length);
        canvas.setClip(0.0f, 0.0f, 10.0f, 10.0f);
        canvas.fillRect(0.0f, 0.0f, 10.0f, 10.0f, 0xFFFFFFFF);
        assertEquals(0xFFFFFFFF, canvas.pixels()[3]);
        assertNotEquals(0, canvas.pixels()[0]);
    }
}
