package bl.module.render;

import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import bl.AgentLog;
import bl.Bl;
import bl.event.events.RenderLevelEvent;
import bl.mc.Reflect;
import bl.mc.Types;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;
import bl.render.EspPalette;
import bl.render.EspScene;
import bl.render.IconCatalog;

/**
 * Highlights every selected block within range.
 *
 * <p>The scan is incremental and cached per chunk. Each chunk is visited once,
 * keeps a fixed quota of highlights (its closest ones), and is revisited only
 * after a few seconds, so one sweep can never throw away what a previous sweep
 * found. The published set is the union of every cached chunk, which is what
 * makes highlights appear outward from the player and then stay put instead of
 * reloading on a timer.</p>
 *
 * <p>The quota matters because a world can hold far more selected blocks than a
 * frame budget allows: without it, the nearest couple of chunks alone would
 * consume every slot and the rest of the configured range would stay empty.
 * With it, the same number of highlights covers the whole render distance.</p>
 */
public final class BlockESP extends Module {

    /** Work spent scanning per client tick, so a sweep never stalls a frame. */
    private static final long SCAN_BUDGET_NANOS = 2_000_000L;
    private static final long PUBLISH_INTERVAL_NANOS = 250_000_000L;
    /** A chunk is rescanned after this, which is how broken blocks disappear. */
    private static final long RESCAN_NANOS = 3_000_000_000L;
    /** Hard ceiling on published highlights, whatever the settings say. */
    private static final int MAX_HIGHLIGHTS = 10_000;
    /** Highlights kept per chunk; the rest are dropped so range stays covered. */
    private static final int CHUNK_QUOTA = 16;
    private static final long[] NO_HITS = new long[0];
    /** Sentinel for a block state whose block cannot be read. */
    private static final Object NO_BLOCK = new Object();

    private final Setting blocks = setting(Setting.blocks("Blocks",
            "minecraft:diamond_ore", "minecraft:deepslate_diamond_ore",
            "minecraft:emerald_ore", "minecraft:deepslate_emerald_ore"));
    private final Setting maxDistance = setting(Setting.decimal("Max distance", 128.0, 16.0, 512.0));
    private final Setting verticalRadius = setting(Setting.integer("Vertical radius", 48, 8, 256));
    private final Setting scanInterval = setting(Setting.integer("Scan interval", 20, 2, 100));
    private final Setting maxBoxes = setting(Setting.integer("Max boxes", 384, 32, 10000));
    private final Setting color = setting(Setting.color("Color", EspPalette.ORE_DIAMOND));
    private final Setting throughWalls = setting(Setting.bool("Through walls", true));

    /** Immutable highlight set, swapped as a whole. */
    private static final class Highlights {
        static final Highlights EMPTY = new Highlights(new long[0], new int[0]);

        final long[] packed;
        final int[] colors;

        Highlights(long[] packed, int[] colors) {
            this.packed = packed;
            this.colors = colors;
        }

        int size() {
            return packed.length;
        }
    }

    /** The highlights of one chunk and the moment they were read. */
    private record ChunkHits(long scannedAt, long[] packed) {
    }

    private volatile Highlights visible = Highlights.EMPTY;
    private final Map<Long, ChunkHits> hits = new HashMap<>();
    /** Block of each distinct block state, so reflection runs once per state. */
    private final Map<Object, Object> stateBlocks = new IdentityHashMap<>();
    private final Predicate<Object> palettePredicate = this::paletteMatches;

    private List<long[]> chunks = List.of();
    private int chunkIndex;
    private long nextSweepNanos;
    private int centerX;
    private int centerY;
    private int centerZ;
    private double maxDistanceSquared;
    private int vertical;
    private int lastDrawn;
    private boolean publishDirty;
    private long publishedAt;
    private long lastReportNanos;
    private Object world;
    private Set<Object> targets = Collections.emptySet();
    private String targetSignature = "";
    private boolean reportedFailure;

    private Method chunkAt;
    private Method chunkSections;
    private Method chunkBottom;
    private Method sectionEmpty;
    private Method sectionContainer;
    private Method sectionState;
    private Method containerAny;
    private Method stateBlock;

    public BlockESP() {
        super("BlockESP", Category.RENDER, true);
        Bl.bus().subscribe(this, RenderLevelEvent.class, event -> {
            if (enabled && isAvailable()) {
                draw();
            }
        });
    }

    @Override
    protected void onTick() {
        Object currentWorld = Reflect.world();
        if (currentWorld != world) {
            reset();
            world = currentWorld;
        }
        String signature = signature();
        if (!signature.equals(targetSignature)) {
            List<String> selected = blocks.getSelection();
            Set<Object> resolved = IconCatalog.blockValues(selected);
            if (resolved.isEmpty() && !selected.isEmpty()
                    && IconCatalog.entries(IconCatalog.BLOCK).isEmpty()) {
                // The registry can be unavailable for a few startup ticks.
                return;
            }
            targets = resolved;
            targetSignature = signature;
            report("selection=" + selected.size() + " resolved=" + resolved.size());
            reset();
        }
        if (targets.isEmpty()) {
            if (visible.size() != 0) {
                visible = Highlights.EMPTY;
            }
            if (!hits.isEmpty()) {
                hits.clear();
            }
            return;
        }
        long now = System.nanoTime();
        if (chunks.isEmpty()) {
            if (now < nextSweepNanos) {
                return;
            }
            beginSweep();
            if (chunks.isEmpty()) {
                return;
            }
        }
        continueSweep(now);
        if (publishDirty && now - publishedAt >= PUBLISH_INTERVAL_NANOS) {
            publish();
        }
    }

    @Override
    protected void onDisable() {
        clear();
    }

    @Override
    protected void onUnavailable() {
        clear();
    }

    private void clear() {
        reset();
        world = null;
        targets = Collections.emptySet();
        targetSignature = "";
    }

    private void reset() {
        visible = Highlights.EMPTY;
        hits.clear();
        chunks = List.of();
        chunkIndex = 0;
        nextSweepNanos = 0L;
        publishDirty = false;
        publishedAt = 0L;
        stateBlocks.clear();
        reportedFailure = false;
        chunkAt = null;
        chunkSections = null;
        chunkBottom = null;
        sectionEmpty = null;
        sectionContainer = null;
        sectionState = null;
        containerAny = null;
        stateBlock = null;
    }

    private String signature() {
        // Only what changes the scan belongs here. The box count and colour are
        // applied while drawing, so changing them must not throw the cache away.
        return String.join(",", blocks.getSelection()) + '|' + maxDistance.getDouble()
                + '|' + verticalRadius.getInt();
    }

    /** Starts a sweep centred on the player, nearest chunk first. */
    private void beginSweep() {
        Object player = Reflect.player();
        double x = Reflect.posX();
        double y = Reflect.posY();
        double z = Reflect.posZ();
        if (player == null || world == null || !Double.isFinite(x + y + z)) {
            return;
        }
        centerX = (int) Math.floor(x);
        centerY = (int) Math.floor(y);
        centerZ = (int) Math.floor(z);
        maxDistanceSquared = maxDistance.getDouble() * maxDistance.getDouble();
        vertical = verticalRadius.getInt();
        chunks = chunkList();
        chunkIndex = 0;
        nextSweepNanos = 0L;
        pruneHits();
    }

    private List<long[]> chunkList() {
        int blockRadius = (int) Math.ceil(Math.sqrt(maxDistanceSquared));
        int radius = Math.max(1, (blockRadius + 15) >> 4);
        int centerChunkX = centerX >> 4;
        int centerChunkZ = centerZ >> 4;
        List<long[]> list = new ArrayList<>();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                long distance = (long) dx * dx + (long) dz * dz;
                list.add(new long[] { centerChunkX + dx, centerChunkZ + dz, distance });
            }
        }
        list.sort(Comparator.comparingLong(coords -> coords[2]));
        return list;
    }

    /** Drops cached chunks that left the configured range. */
    private void pruneHits() {
        if (hits.isEmpty()) {
            return;
        }
        double radius = Math.sqrt(maxDistanceSquared) + 16.0;
        double radiusSquared = radius * radius;
        long centerChunkX = centerX >> 4;
        long centerChunkZ = centerZ >> 4;
        hits.entrySet().removeIf(entry -> {
            long key = entry.getKey();
            long dx = (int) (key >> 32) - centerChunkX;
            long dz = (int) key - centerChunkZ;
            return dx * dx + dz * dz > radiusSquared / 256.0;
        });
    }

    /**
     * Visits chunks from the front of the sweep list until the tick budget is
     * spent. Cached chunks that are still fresh are skipped, so a sweep after
     * the first one only rescans what has aged out.
     */
    private void continueSweep(long now) {
        long deadline = System.nanoTime() + SCAN_BUDGET_NANOS;
        int scanned = 0;
        while (chunkIndex < chunks.size()) {
            if (System.nanoTime() >= deadline) {
                return;
            }
            long[] coords = chunks.get(chunkIndex++);
            int chunkX = (int) coords[0];
            int chunkZ = (int) coords[1];
            long key = chunkKey(chunkX, chunkZ);
            ChunkHits cached = hits.get(key);
            if (cached != null && now - cached.scannedAt() < RESCAN_NANOS) {
                continue;
            }
            Object chunk = chunkAt(chunkX, chunkZ);
            if (chunk == null) {
                continue;
            }
            long[] found = scanChunk(chunk, chunkX, chunkZ);
            hits.put(key, new ChunkHits(now, found));
            publishDirty = true;
            scanned++;
        }
        // The sweep reached the end of the list. Re-centre on the player for the
        // next one; when every chunk was still fresh there is nothing to do
        // until the oldest cache entries age out.
        beginSweep();
        if (scanned == 0) {
            chunks = List.of();
            nextSweepNanos = System.nanoTime() + scanInterval.getInt() * 50_000_000L;
        }
    }

    /**
     * Reads one chunk from the player's own height outward. Sections that hold a
     * target are collected first, then the quota is split between them, so a
     * chunk with ore at several depths contributes blocks at several depths
     * instead of spending its whole quota on the layer nearest the player.
     */
    private long[] scanChunk(Object chunk, int chunkX, int chunkZ) {
        Object[] sections = sections(chunk);
        if (sections == null || sections.length == 0) {
            return NO_HITS;
        }
        int bottom = bottomY(chunk);
        int[] order = sectionOrder(sections.length, (centerY - bottom) >> 4);
        int[] targeted = new int[order.length];
        int targetedCount = 0;
        for (int slot = 0; slot < order.length; slot++) {
            int index = order[slot];
            Object section = sections[index];
            if (section == null) {
                continue;
            }
            if (sectionEmpty == null) {
                sectionEmpty = Reflect.method(section, "isEmpty");
            }
            if (Boolean.TRUE.equals(call(sectionEmpty, section))) {
                continue;
            }
            int baseY = bottom + index * 16;
            if (baseY + 15 < centerY - vertical || baseY > centerY + vertical) {
                continue;
            }
            if (!hasTarget(section)) {
                continue;
            }
            targeted[targetedCount++] = index;
        }
        if (targetedCount == 0) {
            return NO_HITS;
        }
        int perSection = Math.max(1, (CHUNK_QUOTA + targetedCount - 1) / targetedCount);
        long[] found = new long[CHUNK_QUOTA];
        int count = 0;
        for (int slot = 0; slot < targetedCount && count < CHUNK_QUOTA; slot++) {
            int index = targeted[slot];
            count = scanSection(sections[index], chunkX, chunkZ, bottom + index * 16,
                    found, count, perSection);
        }
        return count == 0 ? NO_HITS : Arrays.copyOf(found, count);
    }

    /**
     * Adds up to {@code perSection} highlights from one section. Stops at the
     * first hits rather than reading the whole 4096 blocks once the section's
     * share of the chunk quota is filled.
     */
    private int scanSection(Object section, int chunkX, int chunkZ, int baseY,
            long[] found, int count, int perSection) {
        if (sectionState == null) {
            sectionState = Reflect.method(section, "getBlockState",
                    int.class, int.class, int.class);
        }
        int baseX = chunkX << 4;
        int baseZ = chunkZ << 4;
        int limit = count + perSection;
        for (int cursor = 0; cursor < 4096 && count < limit; cursor++) {
            int x = cursor & 15;
            int z = (cursor >> 4) & 15;
            int y = cursor >> 8;
            int worldY = baseY + y;
            int dy = worldY - centerY;
            if (dy < -vertical || dy > vertical) {
                continue;
            }
            int worldZ = baseZ + z;
            int worldX = baseX + x;
            int dx = worldX - centerX;
            int dz = worldZ - centerZ;
            long distance = (long) dx * dx + (long) dy * dy + (long) dz * dz;
            if (distance > maxDistanceSquared) {
                continue;
            }
            Object state = call(sectionState, section, x, y, z);
            if (state == null) {
                continue;
            }
            Object block = blockOf(state);
            if (block == null || !targets.contains(block)) {
                continue;
            }
            found[count++] = pack(worldX, worldY, worldZ);
        }
        return count;
    }

    /**
     * Section indices ordered from the player's own section outward: the layer
     * the player stands in, then the one below, then the one above, and so on.
     */
    private static int[] sectionOrder(int length, int playerSection) {
        int[] order = new int[length];
        int center = Math.max(0, Math.min(length - 1, playerSection));
        int written = 0;
        order[written++] = center;
        for (int offset = 1; written < length && offset <= length; offset++) {
            int below = center - offset;
            if (below >= 0) {
                order[written++] = below;
            }
            if (written >= length) {
                break;
            }
            int above = center + offset;
            if (above < length) {
                order[written++] = above;
            }
        }
        return order;
    }

    /** Builds the published union of every cached chunk, nearest chunk first. */
    private void publish() {
        long[] packed = new long[MAX_HIGHLIGHTS];
        int count = 0;
        for (int index = 0; index < chunks.size() && count < MAX_HIGHLIGHTS; index++) {
            long[] coords = chunks.get(index);
            ChunkHits entry = hits.get(chunkKey((int) coords[0], (int) coords[1]));
            if (entry == null) {
                continue;
            }
            long[] positions = entry.packed();
            int take = Math.min(positions.length, MAX_HIGHLIGHTS - count);
            System.arraycopy(positions, 0, packed, count, take);
            count += take;
        }
        int[] colors = new int[count];
        Arrays.fill(colors, color.getColor());
        visible = new Highlights(Arrays.copyOf(packed, count), colors);
        publishedAt = System.nanoTime();
        publishDirty = false;
        reportIfDue();
    }

    private void reportIfDue() {
        long now = System.nanoTime();
        if (now - lastReportNanos < 2_000_000_000L) {
            return;
        }
        lastReportNanos = now;
        report("sweep chunks=" + chunks.size() + " cached=" + hits.size()
                + " visible=" + visible.size() + " quota=" + CHUNK_QUOTA
                + " limit=" + maxBoxes.getInt()
                + " range=" + (int) maxDistance.getDouble()
                + " vy=" + verticalRadius.getInt()
                + " drawn=" + lastDrawn);
    }

    private void report(String message) {
        AgentLog.info("[Bald BlockESP] " + message);
    }

    private void draw() {
        EspScene scene = EspScene.get();
        Highlights current = visible;
        if (scene.blocked() || current.size() == 0) {
            return;
        }
        double max = maxDistance.getDouble();
        double maxSquared = max * max;
        double playerX = Reflect.posX();
        double playerY = Reflect.posY();
        double playerZ = Reflect.posZ();
        boolean walls = throughWalls.getBool();
        // The configured count is a budget for what is drawn, not for what is
        // scanned: a block behind the camera or off the viewport does not use
        // the budget up. That keeps the box limit from being spent on geometry
        // the player cannot see.
        int limit = Math.max(1, maxBoxes.getInt());
        int drawn = 0;
        for (int index = 0; index < current.packed.length && drawn < limit; index++) {
            long packed = current.packed[index];
            int x = unpackX(packed);
            int y = unpackY(packed);
            int z = unpackZ(packed);
            double dx = x + 0.5 - playerX;
            double dy = y + 0.5 - playerY;
            double dz = z + 0.5 - playerZ;
            double distanceSquared = dx * dx + dy * dy + dz * dz;
            if (!(distanceSquared <= maxSquared)) {
                continue;
            }
            int shaded = EspPalette.fade(current.colors[index], Math.sqrt(distanceSquared), max, 1.0f);
            if (shaded == 0) {
                continue;
            }
            if (!scene.blockOnScreen(x + 0.5f, y + 0.5f, z + 0.5f)) {
                continue;
            }
            scene.blockBox(x, y, z, x + 1.0f, y + 1.0f, z + 1.0f, shaded, walls);
            drawn++;
        }
        lastDrawn = drawn;
    }

    private Object[] sections(Object chunk) {
        if (chunkSections == null) {
            chunkSections = Reflect.method(chunk, "getSectionArray");
            if (chunkSections == null) {
                // The table has no row for this accessor; match the array type.
                Class<?> sectionType = Types.find(
                        "net/minecraft/world/level/chunk/LevelChunkSection");
                Class<?> sectionArray = sectionType == null
                        ? Object[].class
                        : Array.newInstance(sectionType, 0).getClass();
                chunkSections = Reflect.methodByReturn(chunk, sectionArray);
            }
        }
        Object result = call(chunkSections, chunk);
        return result instanceof Object[] array ? array : null;
    }

    private int bottomY(Object chunk) {
        if (chunkBottom == null) {
            chunkBottom = Reflect.method(chunk, "getBottomY");
        }
        Object result = call(chunkBottom, chunk);
        return result instanceof Number number ? number.intValue() : -64;
    }

    private Object chunkAt(int chunkX, int chunkZ) {
        if (chunkAt == null) {
            chunkAt = Reflect.method(world, "getChunk", int.class, int.class);
        }
        return call(chunkAt, world, chunkX, chunkZ);
    }

    private boolean hasTarget(Object section) {
        if (sectionContainer == null) {
            sectionContainer = Reflect.method(section, "getBlockStateContainer");
            if (sectionContainer == null) {
                Class<?> containerType = Types.find(
                        "net/minecraft/world/level/chunk/PalettedContainer");
                if (containerType != null) {
                    sectionContainer = Reflect.methodByReturn(section, containerType);
                }
            }
        }
        Object container = call(sectionContainer, section);
        if (container == null) {
            return false;
        }
        if (containerAny == null) {
            containerAny = Reflect.method(container, "hasAny", Predicate.class);
            if (containerAny == null) {
                containerAny = Reflect.methodByReturn(container, boolean.class, Predicate.class);
            }
        }
        Object result = call(containerAny, container, palettePredicate);
        return Boolean.TRUE.equals(result);
    }

    private boolean paletteMatches(Object state) {
        Object block = blockOf(state);
        return block != null && targets.contains(block);
    }

    /**
     * Block of one block state, memoised by identity. Every section palette
     * repeats the same handful of states, so the reflective {@code getBlock}
     * runs once per distinct state instead of once per palette entry and once
     * per scanned block.
     */
    private Object blockOf(Object state) {
        Object cached = stateBlocks.get(state);
        if (cached != null) {
            return cached == NO_BLOCK ? null : cached;
        }
        if (stateBlock == null) {
            stateBlock = Reflect.method(state, "getBlock");
        }
        Object block = call(stateBlock, state);
        if (stateBlocks.size() > 8192) {
            stateBlocks.clear();
        }
        stateBlocks.put(state, block == null ? NO_BLOCK : block);
        return block;
    }

    private Object call(Method method, Object target, Object... args) {
        if (method == null) {
            return null;
        }
        try {
            return method.invoke(target, args);
        } catch (ReflectiveOperationException error) {
            if (!reportedFailure) {
                reportedFailure = true;
                Bl.reportFailure("BlockESP scan", error);
            }
            return null;
        }
    }

    private static long chunkKey(int chunkX, int chunkZ) {
        return ((long) chunkX << 32) | (chunkZ & 0xFFFFFFFFL);
    }

    /** Minecraft's packed BlockPos layout, so the cache stays allocation free. */
    private static long pack(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }

    private static int unpackX(long packed) {
        return (int) (packed >> 38);
    }

    private static int unpackY(long packed) {
        return (int) (packed << 52 >> 52);
    }

    private static int unpackZ(long packed) {
        return (int) (packed << 26 >> 38);
    }
}
