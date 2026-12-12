package bl.module.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class VelocityTest {

    @Test
    void varianceMovesAroundTheBaseScale() {
        assertEquals(0.6, Velocity.vary(0.7, 0.1, 0.0), 1.0E-9);
        assertEquals(0.7, Velocity.vary(0.7, 0.1, 0.5), 1.0E-9);
        assertEquals(0.8, Velocity.vary(0.7, 0.1, 1.0), 1.0E-9);
    }

    @Test
    void varianceNeverLeavesTheZeroToOneRange() {
        assertEquals(0.0, Velocity.vary(0.05, 0.2, 0.0), 1.0E-9);
        assertEquals(1.0, Velocity.vary(0.95, 0.2, 1.0), 1.0E-9);
    }
}
