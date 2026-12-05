package bl.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class EspPaletteTest {

    @Test
    void keepsFullOpacityUntilTheLastThirdOfTheRange() {
        int color = 0xFF3FA9F5;

        assertEquals(0xFF, (EspPalette.fade(color, 0.0, 512.0, 1.0f) >>> 24) & 0xFF);
        assertEquals(0xFF, (EspPalette.fade(color, 300.0, 512.0, 1.0f) >>> 24) & 0xFF);

        int fading = (EspPalette.fade(color, 430.0, 512.0, 1.0f) >>> 24) & 0xFF;
        assertTrue(fading > 0 && fading < 0xFF, "Expected a partial fade, got " + fading);
        assertEquals(0, EspPalette.fade(color, 512.0, 512.0, 1.0f));
    }

    @Test
    void zeroRangeStaysFullyOpaque() {
        int color = 0xFF3FA9F5;

        assertEquals(0xFF, (EspPalette.fade(color, 100.0, 0.0, 1.0f) >>> 24) & 0xFF);
    }
}
