package bl.module.movement;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import bl.module.Setting;

class TimerTest {

    @Test
    void doublesTheTickBudget() {
        Timer timer = timer(2.0);

        assertEquals(0, timer.scaleTicks(0));
        assertEquals(2, timer.scaleTicks(1));
        assertEquals(2, timer.scaleTicks(1));
    }

    @Test
    void halvesTheTickBudgetWithoutRoundingEveryRawTickUp() {
        Timer timer = timer(0.5);
        int total = 0;
        for (int tick = 0; tick < 20; tick++) {
            total += timer.scaleTicks(1);
        }

        assertEquals(10, total);
    }

    @Test
    void vanillaSpeedIsExactAndLeavesNoResidual() {
        Timer timer = timer(1.0);

        assertEquals(0, timer.scaleTicks(0));
        assertEquals(1, timer.scaleTicks(1));
        assertEquals(1, timer.scaleTicks(1));
    }

    private static Timer timer(double speed) {
        Timer timer = new Timer();
        timer.enabled = true;
        Setting setting = timer.settings.get(0);
        setting.setDouble(speed);
        return timer;
    }
}
