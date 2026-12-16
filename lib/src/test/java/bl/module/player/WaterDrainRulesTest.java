package bl.module.player;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class WaterDrainRulesTest {

    @Test
    void naturalFiniteWaterIsNotEligible() {
        assertFalse(WaterDrainRules.eligible(false, false, true, 0, true));
        assertFalse(WaterDrainRules.eligible(false, false, true, 1, true));
    }

    @Test
    void playerPlacedFiniteWaterIsEligible() {
        assertTrue(WaterDrainRules.eligible(true, false, true, 0, true));
        assertTrue(WaterDrainRules.eligible(true, false, true, 1, true));
    }

    @Test
    void playerPlacedInfiniteWaterIsSkipped() {
        assertFalse(WaterDrainRules.eligible(true, false, true, 2, true));
        assertFalse(WaterDrainRules.eligible(true, false, true, 4, true));
    }

    @Test
    void floatingTwoByTwoIsNotInfiniteWithoutSupportBelow() {
        assertFalse(WaterDrainRules.infiniteSource(2, false));
        assertTrue(WaterDrainRules.infiniteSource(2, true));
        assertTrue(WaterDrainRules.eligible(true, false, true, 2, false));
    }

    @Test
    void infiniteSourceNeedsTwoHorizontalSourceNeighbours() {
        assertFalse(WaterDrainRules.infiniteSource(0, true));
        assertFalse(WaterDrainRules.infiniteSource(1, true));
        assertTrue(WaterDrainRules.infiniteSource(2, true));
        assertTrue(WaterDrainRules.infiniteSource(3, true));
        assertTrue(WaterDrainRules.infiniteSource(4, true));
    }

    @Test
    void selfPlacedWaterFollowsIgnoreSetting() {
        assertFalse(WaterDrainRules.eligible(true, true, true, 0, true));
        assertTrue(WaterDrainRules.eligible(true, true, false, 0, true));
        assertFalse(WaterDrainRules.eligible(true, true, false, 2, true));
    }

    @Test
    void movingPlayerOnlyTracksWaterInsideDrainRange() {
        assertTrue(WaterDrainRules.trackAsPlaced(4.49, false, false));
        assertTrue(WaterDrainRules.trackAsPlaced(4.5, false, false));
        assertFalse(WaterDrainRules.trackAsPlaced(4.51, false, false));
        assertFalse(WaterDrainRules.trackAsPlaced(5.2, false, false));
    }

    @Test
    void stationaryPlayerTracksNearbyWaterUpToSnapshotRadius() {
        assertTrue(WaterDrainRules.trackAsPlaced(5.2, false, true));
        assertFalse(WaterDrainRules.trackAsPlaced(5.6, false, true));
        assertTrue(WaterDrainRules.trackAsPlaced(5.2, true, false));
    }
}
