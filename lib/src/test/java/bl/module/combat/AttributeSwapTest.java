package bl.module.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class AttributeSwapTest {

    @Test
    void slotAKeyAlwaysEndsOnSlotB() {
        assertEquals(8, AttributeSwap.keyTarget(0, 1, 9, false));
        assertEquals(8, AttributeSwap.keyTarget(8, 1, 9, false));
    }

    @Test
    void swapKeyTogglesBetweenTheTwoSlots() {
        assertEquals(8, AttributeSwap.keyTarget(0, 1, 9, true));
        assertEquals(0, AttributeSwap.keyTarget(8, 1, 9, true));
    }

    @Test
    void worksWithAnyPairOfSlots() {
        assertEquals(4, AttributeSwap.keyTarget(2, 3, 5, false));
        assertEquals(4, AttributeSwap.keyTarget(2, 3, 5, true));
    }
}
