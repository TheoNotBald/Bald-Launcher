package bl.render;

/**
 * Software ARGB rasteriser for the overlay window. The overlay cannot use
 * OpenGL: creating a second GL context inside a VulkanMod process makes the
 * driver lose the Vulkan device (VK_ERROR_DEVICE_LOST), so everything is drawn
 * into this buffer and handed to Windows as a layered-window bitmap instead.
 *
 * <p>Pixels are premultiplied ARGB, which is what {@code UpdateLayeredWindow}
 * expects with {@code AC_SRC_ALPHA}. Colours passed in are ordinary ARGB.</p>
 */
public final class SoftCanvas {

    private int width;
    private int height;
    private int[] pixels = new int[0];
    private int clipX0;
    private int clipY0;
    private int clipX1;
    private int clipY1;
    /** Rows this view may touch; the whole canvas unless it is one band. */
    private int bandTop;
    private int bandBottom;

    public SoftCanvas() {
    }

    /**
     * A second view onto an existing pixel buffer, limited to one horizontal
     * band. Several of these draw the same primitives in parallel: every pixel
     * belongs to exactly one band, so blending order inside a pixel is still the
     * order the primitives were submitted in.
     */
    SoftCanvas(int[] pixels, int width, int height, int bandTop, int bandBottom) {
        this.pixels = pixels;
        this.width = width;
        this.height = height;
        this.bandTop = Math.max(0, Math.min(height, bandTop));
        this.bandBottom = Math.max(this.bandTop, Math.min(height, bandBottom));
        this.clipX0 = 0;
        this.clipY0 = this.bandTop;
        this.clipX1 = width;
        this.clipY1 = this.bandBottom;
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }

    public int[] pixels() {
        return pixels;
    }

    /** Resizes the buffer, clearing it. Cheap no-op when the size is unchanged. */
    public void resize(int nextWidth, int nextHeight) {
        if (nextWidth == width && nextHeight == height && pixels.length > 0) {
            return;
        }
        width = Math.max(0, nextWidth);
        height = Math.max(0, nextHeight);
        pixels = new int[width * height];
        bandTop = 0;
        bandBottom = height;
        clear();
    }

    /** Clears to fully transparent and resets the clip to the whole canvas. */
    public void clear() {
        java.util.Arrays.fill(pixels, 0);
        clipX0 = 0;
        clipY0 = bandTop;
        clipX1 = width;
        clipY1 = bandBottom;
    }

    public void setClip(float x0, float y0, float x1, float y1) {
        clipX0 = Math.max(0, Math.round(Math.min(x0, x1)));
        clipY0 = Math.max(bandTop, Math.round(Math.min(y0, y1)));
        clipX1 = Math.min(width, Math.round(Math.max(x0, x1)));
        clipY1 = Math.min(bandBottom, Math.round(Math.max(y0, y1)));
    }

    public void clearClip() {
        clipX0 = 0;
        clipY0 = bandTop;
        clipX1 = width;
        clipY1 = bandBottom;
    }

    public void fillRect(float x0, float y0, float x1, float y1, int color) {
        int a = (color >>> 24) & 0xFF;
        if (a == 0 || width <= 0 || height <= 0) {
            return;
        }
        int left = Math.max(clipX0, Math.round(Math.min(x0, x1)));
        int right = Math.min(clipX1, Math.round(Math.max(x0, x1)));
        int top = Math.max(clipY0, Math.round(Math.min(y0, y1)));
        int bottom = Math.min(clipY1, Math.round(Math.max(y0, y1)));
        if (left >= right || top >= bottom) {
            return;
        }
        int source = premultiply(color);
        for (int y = top; y < bottom; y++) {
            int row = y * width;
            for (int x = left; x < right; x++) {
                blend(row + x, source, a);
            }
        }
    }

    /** Axis-aligned rectangle blended from {@code top} to {@code bottom}. */
    public void gradientRect(float x0, float y0, float x1, float y1, int top, int bottom) {
        int left = Math.max(clipX0, Math.round(Math.min(x0, x1)));
        int right = Math.min(clipX1, Math.round(Math.max(x0, x1)));
        int first = Math.max(clipY0, Math.round(Math.min(y0, y1)));
        int last = Math.min(clipY1, Math.round(Math.max(y0, y1)));
        if (left >= right || first >= last) {
            return;
        }
        float span = Math.max(1.0f, Math.abs(y1 - y0));
        float origin = Math.min(y0, y1);
        for (int y = first; y < last; y++) {
            float t = ((y + 0.5f) - origin) / span;
            int color = lerp(top, bottom, Math.min(1.0f, Math.max(0.0f, t)));
            int a = (color >>> 24) & 0xFF;
            if (a == 0) {
                continue;
            }
            int source = premultiply(color);
            int row = y * width;
            for (int x = left; x < right; x++) {
                blend(row + x, source, a);
            }
        }
    }

    /** Black/white mask blit used by labels and other single-colour quads. */
    public void fillTriangle(float ax, float ay, float bx, float by, float cx, float cy, int color) {
        int a = (color >>> 24) & 0xFF;
        if (a == 0 || width <= 0 || height <= 0) {
            return;
        }
        float area = edge(ax, ay, bx, by, cx, cy);
        if (area == 0.0f) {
            return;
        }
        if (area < 0.0f) {
            float tx = bx;
            float ty = by;
            bx = cx;
            by = cy;
            cx = tx;
            cy = ty;
            area = -area;
        }
        int left = Math.max(clipX0, (int) Math.floor(Math.min(ax, Math.min(bx, cx))));
        int right = Math.min(clipX1, (int) Math.ceil(Math.max(ax, Math.max(bx, cx))));
        int top = Math.max(clipY0, (int) Math.floor(Math.min(ay, Math.min(by, cy))));
        int bottom = Math.min(clipY1, (int) Math.ceil(Math.max(ay, Math.max(by, cy))));
        if (left >= right || top >= bottom) {
            return;
        }
        int source = premultiply(color);
        for (int y = top; y < bottom; y++) {
            float py = y + 0.5f;
            int row = y * width;
            for (int x = left; x < right; x++) {
                float px = x + 0.5f;
                float w0 = edge(bx, by, cx, cy, px, py);
                float w1 = edge(cx, cy, ax, ay, px, py);
                float w2 = edge(ax, ay, bx, by, px, py);
                if (w0 < 0.0f || w1 < 0.0f || w2 < 0.0f) {
                    continue;
                }
                blend(row + x, source, a);
            }
        }
    }

    /** Four corners in order; drawn as the two triangles (0,1,2) and (0,2,3). */
    public void fillQuad(float x0, float y0, float x1, float y1,
            float x2, float y2, float x3, float y3, int color) {
        fillTriangle(x0, y0, x1, y1, x2, y2, color);
        fillTriangle(x0, y0, x2, y2, x3, y3, color);
    }

    /**
     * Screen-space line of the given width.
     *
     * <p>The four corners are rasterised as a stepping stroke instead of two
     * filled triangles. A diagonal quad's bounding box grows with the square of
     * its length, so the triangle path tested up to a million pixels for a line
     * that covers a few hundred: with a thousand block outlines per frame that
     * alone dropped the overlay to a third of its frame rate. The stroke is also
     * clipped to the canvas first, so a segment that leaves the viewport costs
     * only the part that is visible.</p>
     */
    public void line(float x1, float y1, float x2, float y2, float lineWidth, int color) {
        int alpha = (color >>> 24) & 0xFF;
        if (alpha == 0 || width <= 0 || height <= 0) {
            return;
        }
        float dx = x2 - x1;
        float dy = y2 - y1;
        if (Math.abs(dx) < 0.001f && Math.abs(dy) < 0.001f) {
            return;
        }
        float half = Math.max(0.5f, lineWidth) * 0.5f;
        if (lineWidth > 6.0f) {
            float length = (float) Math.sqrt(dx * dx + dy * dy);
            float nx = -dy / length * half;
            float ny = dx / length * half;
            fillQuad(x1 + nx, y1 + ny, x2 + nx, y2 + ny, x2 - nx, y2 - ny, x1 - nx, y1 - ny, color);
            return;
        }
        if (!clipToCanvas(x1, y1, dx, dy, half + 1.0f)) {
            return;
        }
        float startX = x1 + dx * span[0];
        float startY = y1 + dy * span[0];
        float endX = x1 + dx * span[1];
        float endY = y1 + dy * span[1];
        float stepX = endX - startX;
        float stepY = endY - startY;
        int steps = (int) Math.ceil(Math.max(Math.abs(stepX), Math.abs(stepY)));
        if (steps <= 0) {
            steps = 1;
        }
        float unitX = stepX / steps;
        float unitY = stepY / steps;
        int radius = Math.max(0, Math.round(half) - 1);
        int source = premultiply(color);
        for (int step = 0; step <= steps; step++) {
            int px = Math.round(startX + unitX * step);
            int py = Math.round(startY + unitY * step);
            for (int offsetY = -radius; offsetY <= radius; offsetY++) {
                int y = py + offsetY;
                if (y < clipY0 || y >= clipY1) {
                    continue;
                }
                int row = y * width;
                for (int offsetX = -radius; offsetX <= radius; offsetX++) {
                    int x = px + offsetX;
                    if (x < clipX0 || x >= clipX1) {
                        continue;
                    }
                    blend(row + x, source, alpha);
                }
            }
        }
    }

    /** Trimmed parameters of the last clipped segment: {start, end}. */
    private final float[] span = { 0.0f, 1.0f };

    /** Liang-Barsky clip of a segment against the canvas edge, expanded by {@code pad}. */
    private boolean clipToCanvas(float x, float y, float dx, float dy, float pad) {
        span[0] = 0.0f;
        span[1] = 1.0f;
        return clipEdge(-dx, x - (clipX0 - pad))
                && clipEdge(dx, (clipX1 + pad) - x)
                && clipEdge(-dy, y - (clipY0 - pad))
                && clipEdge(dy, (clipY1 + pad) - y);
    }

    private boolean clipEdge(float direction, float distance) {
        if (Math.abs(direction) < 1.0e-6f) {
            return distance >= 0.0f;
        }
        float ratio = distance / direction;
        if (direction < 0.0f) {
            if (ratio > span[1]) {
                return false;
            }
            if (ratio > span[0]) {
                span[0] = ratio;
            }
        } else {
            if (ratio < span[0]) {
                return false;
            }
            if (ratio < span[1]) {
                span[1] = ratio;
            }
        }
        return true;
    }

    /** Draws text with the shared bitmap font; {@code scale} is in pixels per font pixel. */
    public void text(String value, float x, float y, float scale, int color) {
        if (value == null || value.isEmpty() || scale <= 0.0f) {
            return;
        }
        float advance = BitmapFont.advance(scale);
        float cursor = x;
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character == ' ') {
                cursor += advance;
                continue;
            }
            for (int row = 0; row < BitmapFont.GLYPH_HEIGHT; row++) {
                int bits = BitmapFont.glyphRow(character, row);
                if (bits == 0) {
                    continue;
                }
                float top = y + row * scale;
                float bottom = top + scale;
                for (int column = 0; column < BitmapFont.GLYPH_WIDTH; column++) {
                    if ((bits & (1 << (BitmapFont.GLYPH_WIDTH - 1 - column))) == 0) {
                        continue;
                    }
                    float left = cursor + column * scale;
                    fillRect(left, top, left + scale, bottom, color);
                }
            }
            cursor += advance;
        }
    }

    /** Nearest-neighbour blit of a 16x16 ARGB icon into a square. */
    public void icon(int[] icon, float x, float y, float size) {
        if (icon == null || icon.length < 256 || size <= 0.0f) {
            return;
        }
        int left = Math.max(clipX0, Math.round(x));
        int top = Math.max(clipY0, Math.round(y));
        int right = Math.min(clipX1, Math.round(x + size));
        int bottom = Math.min(clipY1, Math.round(y + size));
        int span = Math.max(1, Math.round(size));
        for (int py = top; py < bottom; py++) {
            int sourceY = Math.min(15, Math.max(0, (int) (((py - y) * 16) / span)));
            int row = py * width;
            for (int px = left; px < right; px++) {
                int sourceX = Math.min(15, Math.max(0, (int) (((px - x) * 16) / span)));
                int color = icon[sourceY * 16 + sourceX];
                int a = (color >>> 24) & 0xFF;
                if (a == 0) {
                    continue;
                }
                blend(row + px, premultiply(color), a);
            }
        }
    }

    private void blend(int index, int source, int alpha) {
        int inverted = 255 - alpha;
        int destination = pixels[index];
        int destinationAlpha = (destination >>> 24) & 0xFF;
        int outAlpha = alpha + destinationAlpha * inverted / 255;
        int outRed = (source >>> 16 & 0xFF) + (destination >>> 16 & 0xFF) * inverted / 255;
        int outGreen = (source >>> 8 & 0xFF) + (destination >>> 8 & 0xFF) * inverted / 255;
        int outBlue = (source & 0xFF) + (destination & 0xFF) * inverted / 255;
        pixels[index] = (outAlpha << 24) | (outRed << 16) | (outGreen << 8) | outBlue;
    }

    private static int premultiply(int color) {
        int a = (color >>> 24) & 0xFF;
        int r = ((color >>> 16) & 0xFF) * a / 255;
        int g = ((color >>> 8) & 0xFF) * a / 255;
        int b = (color & 0xFF) * a / 255;
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static int lerp(int from, int to, float t) {
        int a = interpolate((from >>> 24) & 0xFF, (to >>> 24) & 0xFF, t);
        int r = interpolate((from >>> 16) & 0xFF, (to >>> 16) & 0xFF, t);
        int g = interpolate((from >>> 8) & 0xFF, (to >>> 8) & 0xFF, t);
        int b = interpolate(from & 0xFF, to & 0xFF, t);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static int interpolate(int from, int to, float t) {
        return Math.round(from + (to - from) * t);
    }

    private static float edge(float ax, float ay, float bx, float by, float px, float py) {
        return (bx - ax) * (py - ay) - (by - ay) * (px - ax);
    }
}
