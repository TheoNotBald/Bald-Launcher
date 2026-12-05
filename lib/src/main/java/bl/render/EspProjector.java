package bl.render;

/**
 * Projects world positions into framebuffer pixels using the exact
 * view/projection pair the game used for the frame.
 *
 * <p>Clipping happens in homogeneous space: segments that cross the near plane
 * are shortened instead of producing inverted, screen-covering lines, which is
 * what a naive divide by {@code w} does for geometry behind the camera.</p>
 */
public final class EspProjector {

    /** Geometry closer than this in front of the camera is clipped away. */
    public static final float NEAR_PLANE = 0.05f;
    /** Clipped endpoints land exactly on the near plane, so rejection uses a smaller value. */
    private static final float MIN_VISIBLE = NEAR_PLANE * 0.5f;

    private final float[] matrix;
    private final int width;
    private final int height;
    /**
     * Camera position. Minecraft's model-view matrix is camera-relative: it
     * maps coordinates already shifted by the camera position, so absolute
     * world coordinates have to be shifted by the same amount before the
     * multiply. Projecting world coordinates unshifted put every box and tracer
     * in one far-off patch of sky.
     */
    private final double eyeX;
    private final double eyeY;
    private final double eyeZ;

    private final float[] clipA = new float[4];
    private final float[] clipB = new float[4];
    private final float[] clipped = new float[4];
    /** Reused by {@link #visible}, which is called for every box of a frame. */
    private final float[] cornerClip = new float[4];
    private final float[] screenA = new float[2];
    private final float[] screenB = new float[2];

    /** Clip-space planes a segment is trimmed against, in this order. */
    private static final int PLANES = 5;

    public EspProjector(float[] viewMatrix, float[] projectionMatrix, int width, int height) {
        this(viewMatrix, projectionMatrix, width, height, 0.0, 0.0, 0.0);
    }

    public EspProjector(float[] viewMatrix, float[] projectionMatrix, int width, int height,
            double eyeX, double eyeY, double eyeZ) {
        this.matrix = EspMath.multiply(projectionMatrix, viewMatrix);
        this.width = width;
        this.height = height;
        this.eyeX = eyeX;
        this.eyeY = eyeY;
        this.eyeZ = eyeZ;
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }

    private void clip(double x, double y, double z, float[] out) {
        float localX = (float) (x - eyeX);
        float localY = (float) (y - eyeY);
        float localZ = (float) (z - eyeZ);
        out[0] = matrix[0] * localX + matrix[1] * localY + matrix[2] * localZ + matrix[3];
        out[1] = matrix[4] * localX + matrix[5] * localY + matrix[6] * localZ + matrix[7];
        out[2] = matrix[8] * localX + matrix[9] * localY + matrix[10] * localZ + matrix[11];
        out[3] = matrix[12] * localX + matrix[13] * localY + matrix[14] * localZ + matrix[15];
    }

    private boolean toScreen(float[] clip, float[] out) {
        float w = clip[3];
        if (w < MIN_VISIBLE) {
            return false;
        }
        out[0] = (clip[0] / w * 0.5f + 0.5f) * width;
        out[1] = (0.5f - clip[1] / w * 0.5f) * height;
        return true;
    }

    /** Projects a single point. Returns false when the point is behind the camera. */
    public boolean point(double x, double y, double z, float[] out) {
        clip(x, y, z, clipA);
        return toScreen(clipA, out);
    }

    /**
     * Projects a segment, clipped against the near plane and the four side
     * planes of the frustum.
     *
     * <p>Clipping only at the near plane left the endpoints of a segment that
     * passes close to the camera several screens outside the viewport. Those
     * points are correct on the near plane but not inside the frustum, so a box
     * edge became a long streak across the sky as soon as the camera pitched
     * far enough for geometry to fall behind it. Trimming against the side
     * planes keeps every projected endpoint on screen and removes the streaks.</p>
     */
    public boolean segment(double x1, double y1, double z1,
            double x2, double y2, double z2, float[] out) {
        clip(x1, y1, z1, clipA);
        clip(x2, y2, z2, clipB);
        System.arraycopy(clipA, 0, clipped, 0, 4);
        float[] first = clipped;
        float[] second = clipB;
        for (int plane = 0; plane < PLANES; plane++) {
            float distanceA = planeDistance(plane, first);
            float distanceB = planeDistance(plane, second);
            if (distanceA < 0.0f && distanceB < 0.0f) {
                return false;
            }
            if (distanceA < 0.0f) {
                interpolate(first, second, distanceA / (distanceA - distanceB));
            } else if (distanceB < 0.0f) {
                interpolate(second, first, distanceB / (distanceB - distanceA));
            }
        }
        if (!toScreen(first, screenA) || !toScreen(second, screenB)) {
            return false;
        }
        out[0] = screenA[0];
        out[1] = screenA[1];
        out[2] = screenB[0];
        out[3] = screenB[1];
        return true;
    }

    /** Signed distance of a clip-space point from one frustum plane. */
    private static float planeDistance(int plane, float[] point) {
        float w = point[3];
        return switch (plane) {
            case 0 -> w - NEAR_PLANE;
            case 1 -> point[0] + w;
            case 2 -> w - point[0];
            case 3 -> point[1] + w;
            default -> w - point[1];
        };
    }

    /** Moves {@code point} onto the plane, towards {@code other} by {@code t}. */
    private static void interpolate(float[] point, float[] other, float t) {
        for (int index = 0; index < 4; index++) {
            point[index] += (other[index] - point[index]) * t;
        }
    }

    /**
     * Frustum test in clip space. A box is rejected only when every corner is
     * outside the same plane, so partially visible boxes still draw.
     */
    public boolean visible(float[] bounds) {
        boolean anyLeft = false;
        boolean anyRight = false;
        boolean anyBottom = false;
        boolean anyTop = false;
        boolean anyFront = false;
        float[] clip = cornerClip;
        for (int corner = 0; corner < 8; corner++) {
            double x = (corner & 1) == 0 ? bounds[0] : bounds[3];
            double y = (corner & 2) == 0 ? bounds[1] : bounds[4];
            double z = (corner & 4) == 0 ? bounds[2] : bounds[5];
            clip(x, y, z, clip);
            if (clip[3] > NEAR_PLANE) {
                anyFront = true;
            }
            if (clip[0] > -clip[3]) {
                anyRight = true;
            }
            if (clip[0] < clip[3]) {
                anyLeft = true;
            }
            if (clip[1] > -clip[3]) {
                anyTop = true;
            }
            if (clip[1] < clip[3]) {
                anyBottom = true;
            }
        }
        return anyFront && anyLeft && anyRight && anyTop && anyBottom;
    }
}
