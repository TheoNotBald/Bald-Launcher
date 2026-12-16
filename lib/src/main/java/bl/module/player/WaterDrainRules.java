package bl.module.player;

/** Pure targeting rules shared by the bucket and cobweb water drains. */
final class WaterDrainRules {

    static final int INFINITE_NEIGHBORS = 2;
    static final double MAX_TRACK_RANGE = 4.5;
    static final double TRACK_RADIUS = 5.5;
    static final double STATIONARY_MOVE = 0.1;

    private WaterDrainRules() {
    }

    /**
     * A water source is infinite when two or more horizontal neighbours are
     * sources and the block below can support source regeneration.
     */
    static boolean infiniteSource(int horizontalSourceNeighbors, boolean supportedBelow) {
        return horizontalSourceNeighbors >= INFINITE_NEIGHBORS && supportedBelow;
    }

    static boolean eligible(boolean playerPlaced, boolean selfPlaced, boolean ignoreSelfPlaced,
            int horizontalSourceNeighbors, boolean supportedBelow) {
        if (!playerPlaced || infiniteSource(horizontalSourceNeighbors, supportedBelow)) {
            return false;
        }
        return !(ignoreSelfPlaced && selfPlaced);
    }

    /**
     * New water inside the drain range is a player placement. Fresh water first
     * seen at the outer edge of the snapshot while moving is natural terrain
     * revealed by walking and is only added to the baseline.
     */
    static boolean trackAsPlaced(double eyeDistance, boolean selfPlacement, boolean stationary) {
        return selfPlacement
                || eyeDistance <= (stationary ? TRACK_RADIUS : MAX_TRACK_RANGE);
    }
}
