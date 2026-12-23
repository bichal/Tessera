package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.cache.AtlasCache;
import net.bichal.mods.tessera.compress.AnimationFrames.FramePixels;
import net.bichal.mods.tessera.compress.AnimationFrames.Images;
import net.bichal.mods.tessera.compress.AnimationReader.Frame;
import net.bichal.mods.tessera.compress.AnimationReader.Timeline;
import net.bichal.mods.tessera.compress.backend.AtlasKernel;
import net.bichal.mods.tessera.util.ParallelWork;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

/**
 * Encodes every frame of an atlas's animated sprites ahead of time: each keyframe, and each blended step
 * of the interpolated ones. Pure CPU work on copies of the sprites' images, for a background thread.
 *
 * <p>Frames are built and encoded in batches of {@link #BATCH_BYTES}, whatever the atlas holds: one long
 * animation of a high-resolution pack takes gigabytes as RGBA. A batch stacks frames of the same width in
 * one image, since the native encoder's fixed cost per call outweighs one small frame, and each frame's
 * blocks are then a slice of the batch's. Frames that look the same share their blocks.
 *
 * <p>What stays in memory is bounded too: {@link #maxSteps} limits how finely a transition is blended
 * where all the steps of an atlas would take more than {@code animationMemoryMb}. Vanilla's own textures,
 * and packs up to 32x, keep every step with the default.
 *
 * <p>The frames go to the disk cache ({@link #store}), under a digest of everything they are made from, so
 * the next launch only reads them ({@link #load}).
 */
final class AnimationPrecoder {

    /** RGBA8 bytes built and encoded at once (a single larger frame goes alone). */
    static final int BATCH_BYTES = 8 << 20;
    /** Limits tried by {@link #maxSteps}, the last one whatever it takes: fewer steps would show. */
    private static final int[] STEP_LIMITS = {Integer.MAX_VALUE, 256, 192, 128, 96, 64, 48, 32, 24, 16, 12, 8};
    /** Bump whenever the same sprites would give other frames: goes into the cache key. */
    private static final int CACHE_VERSION = 2;

    /**
     * One animated sprite, copied on the render thread.
     *
     * @param owner       what its frames are filed under
     * @param width       of a frame, without padding, as {@code height}
     * @param columns     frames per row of its image
     * @param frameLevels deepest mip level to encode
     * @param stills      grid indices of its keyframes
     * @param timeline    its sequence, or {@code null} when it could not be read (no blends then)
     */
    record Sprite(Object owner, int width, int height, int padding, int columns, int frameLevels,
                  int[] stills, Timeline timeline, Images images) {

        /** Levels from 0 on whose padded region is whole 4x4 blocks. */
        int alignedLevels() {
            int level = 0;
            while (level <= frameLevels) {
                int w = regionWidth(level), h = regionHeight(level);
                if (w < 1 || h < 1 || ((w | h) & 3) != 0) {
                    break;
                }
                level++;
            }
            return level;
        }

        int regionWidth(int level) {
            return (width + 2 * padding) >> level;
        }

        int regionHeight(int level) {
            return (height + 2 * padding) >> level;
        }
    }

    /**
     * @param frames blocks per mip level by {@link AnimationFrames#key}, by sprite owner; a level that failed is null
     * @param plans  the same frames in the order they were planned
     * @param complete whether no level failed
     */
    record Result(Map<Object, Map<Long, ByteBuffer[]>> frames, int stills, int blends, List<Plan> plans,
                  boolean complete) {
    }

    /** A sprite's frames to encode: its keyframes, then its blended steps in sequence order, each once. */
    record Plan(Sprite sprite, List<Frame> frames, List<ByteBuffer[]> chains, int stills) {
    }

    /** Blocks shared by every frame with the same content; set once their batch is encoded. */
    private static final class Content {
        ByteBuffer blocks;
    }

    private final CompressionPipeline.Target target;
    private final int quality;
    private final BooleanSupplier cancelled;
    /** The batch buffer, kept from one group of sprites to the next. */
    private ByteBuffer strip = ByteBuffer.allocate(0);

    private AnimationPrecoder(CompressionPipeline.Target target, int quality, BooleanSupplier cancelled) {
        this.target = target;
        this.quality = quality;
        this.cancelled = cancelled;
    }

    /** The finest blending (steps per transition) whose encoded frames stay within {@code maxBytes}. */
    static int maxSteps(List<Sprite> sprites, CompressionPipeline.Target target, long maxBytes) {
        long maxBlocks = maxBytes / target.bytesPerBlock();
        record Transition(int from, int to, int time) {
        }
        for (int limit : STEP_LIMITS) {
            long blocks = 0;
            for (Sprite sprite : sprites) {
                Timeline timeline = sprite.timeline();
                if (timeline == null || !timeline.interpolated()) {
                    continue;
                }
                // A sequence often comes back to the same two frames, whose steps are encoded once.
                Set<Transition> transitions = new HashSet<>();
                long steps = 0;
                int[] indices = timeline.indices();
                for (int i = 0; i < indices.length; i++) {
                    int time = Math.max(1, timeline.times()[i]);
                    if (transitions.add(new Transition(indices[i], indices[(i + 1) % indices.length], time))) {
                        steps += Math.min(time, limit);
                    }
                }
                for (int level = sprite.alignedLevels() - 1; level >= 0; level--) {
                    blocks += steps * (sprite.regionWidth(level) >> 2) * (sprite.regionHeight(level) >> 2);
                }
            }
            if (blocks <= maxBlocks) {
                return limit;
            }
        }
        return STEP_LIMITS[STEP_LIMITS.length - 1];
    }

    static Result encode(List<Sprite> sprites, CompressionPipeline.Target target, int quality, int maxSteps) {
        return encode(sprites, target, quality, maxSteps, () -> false);
    }

    /** @throws CancellationException once {@code cancelled} says so, asked between batches */
    static Result encode(List<Sprite> sprites, CompressionPipeline.Target target, int quality, int maxSteps,
                         BooleanSupplier cancelled) {
        return new AnimationPrecoder(target, quality, cancelled).run(plans(sprites, maxSteps));
    }

    // ---- disk cache ----

    /** The cache entry these frames belong in: a digest of the sprites' images and of how they play. */
    static String cacheKey(List<Sprite> sprites, int quality, int maxSteps) {
        int ints = 3;
        for (Sprite sprite : sprites) {
            Timeline timeline = sprite.timeline();
            ints += 8 + sprite.stills().length + 2 * sprite.images().widths().length
                    + (timeline != null ? 2 + 2 * timeline.indices().length : 0);
        }
        ByteBuffer description = ByteBuffer.allocateDirect(ints * Integer.BYTES).order(ByteOrder.LITTLE_ENDIAN);
        description.putInt(CACHE_VERSION).putInt(AnimationFrames.BLEND.ordinal()).putInt(maxSteps);
        List<ByteBuffer> parts = new ArrayList<>();
        parts.add(description);
        for (Sprite sprite : sprites) {
            Timeline timeline = sprite.timeline();
            Images images = sprite.images();
            description.putInt(sprite.width()).putInt(sprite.height()).putInt(sprite.padding()).putInt(sprite.columns())
                    .putInt(sprite.frameLevels()).putInt(sprite.stills().length).putInt(images.widths().length)
                    .putInt(timeline != null ? timeline.indices().length : -1);
            putAll(description, sprite.stills());
            putAll(description, images.widths());
            putAll(description, images.heights());
            if (timeline != null) {
                description.putInt(timeline.rowSize()).putInt(timeline.interpolated() ? 1 : 0);
                putAll(description, timeline.indices());
                putAll(description, timeline.times());
            }
            parts.add(images.texels());
        }
        description.flip();
        return AtlasKernel.digest(parts) + "-frames" + AtlasCache.CHAIN_KEY + "q" + quality
                + (AtlasKernel.available() ? "n" : "s");
    }

    private static void putAll(ByteBuffer out, int[] values) {
        for (int value : values) {
            out.putInt(value);
        }
    }

    /**
     * The frames {@link #store} kept under {@code key}, or {@code null} when there are none or they do not fit
     * these sprites. Every frame is a view of the entry, which stays in memory with them.
     */
    static Result load(AtlasCache cache, String key, List<Sprite> sprites, CompressionPipeline.Target target,
                       int quality, int maxSteps) throws IOException {
        List<AtlasCache.ChainLevel> entry = cache.readChain(key, target.cacheFormat(), quality).orElse(null);
        if (entry == null || entry.size() != 2) {
            return null;
        }
        List<Plan> plans = plans(sprites, maxSteps);
        ByteBuffer table = entry.get(0).blocks(), blocks = entry.get(1).blocks();
        if (table.remaining() != places(plans) * Integer.BYTES) {
            return null;
        }
        // Frames that share their blocks share the buffer too: drawing compares them by identity.
        Map<Integer, ByteBuffer> shared = new HashMap<>();
        for (Plan plan : plans) {
            for (ByteBuffer[] chain : plan.chains()) {
                for (int level = 0; level < plan.sprite().alignedLevels(); level++) {
                    int place = table.getInt(), bytes = levelBytes(plan.sprite(), level, target);
                    if (place < 0 || (long) place * PLACE_BYTES + bytes > blocks.remaining()) {
                        return null;
                    }
                    ByteBuffer known = shared.computeIfAbsent(place,
                            p -> blocks.slice(p * PLACE_BYTES, bytes).order(ByteOrder.LITTLE_ENDIAN));
                    if (known.remaining() != bytes) {
                        return null;
                    }
                    chain[level] = known;
                }
            }
        }
        return result(plans);
    }

    /** Keeps the frames of {@code result} for the next launch: where each one's blocks are, then the blocks. */
    static void store(AtlasCache cache, String key, Result result, CompressionPipeline.Target target, int quality)
            throws IOException {
        if (!result.complete()) {
            return; // tried again next time
        }
        int places = places(result.plans());
        ByteBuffer table = ByteBuffer.allocateDirect(places * Integer.BYTES).order(ByteOrder.LITTLE_ENDIAN);
        Map<ByteBuffer, Integer> stored = new IdentityHashMap<>();
        List<ByteBuffer> blocks = new ArrayList<>();
        long end = 0;
        for (Plan plan : result.plans()) {
            for (ByteBuffer[] chain : plan.chains()) {
                for (int level = 0; level < plan.sprite().alignedLevels(); level++) {
                    Integer place = stored.get(chain[level]);
                    if (place == null) {
                        place = Math.toIntExact(end / PLACE_BYTES);
                        stored.put(chain[level], place);
                        blocks.add(chain[level]);
                        end += chain[level].remaining();
                    }
                    table.putInt(place);
                }
            }
        }
        if (places == 0 || end + table.capacity() > Integer.MAX_VALUE) {
            return;
        }
        cache.writeParts(key, target.cacheFormat(), quality, List.of(
                new AtlasCache.ChainPart(places, 1, List.of(table.flip())),
                new AtlasCache.ChainPart(1, 1, blocks)));
    }

    /** Unit of the places in the cache entry's table: the smallest block. */
    private static final int PLACE_BYTES = 8;

    /** Frames times levels: the places {@link #store} writes. */
    private static int places(List<Plan> plans) {
        int places = 0;
        for (Plan plan : plans) {
            places += plan.frames().size() * plan.sprite().alignedLevels();
        }
        return places;
    }

    private static int levelBytes(Sprite sprite, int level, CompressionPipeline.Target target) {
        return (sprite.regionWidth(level) >> 2) * (sprite.regionHeight(level) >> 2) * target.bytesPerBlock();
    }

    // ---- encoding ----

    private static List<Plan> plans(List<Sprite> sprites, int maxSteps) {
        List<Plan> plans = new ArrayList<>(sprites.size());
        for (Sprite sprite : sprites) {
            plans.add(plan(sprite, maxSteps));
        }
        return plans;
    }

    private Result run(List<Plan> plans) {
        int levels = 0;
        for (Plan plan : plans) {
            levels = Math.max(levels, plan.sprite().alignedLevels());
        }
        for (int level = 0; level < levels; level++) {
            Map<Integer, List<Plan>> byWidth = new TreeMap<>();
            for (Plan plan : plans) {
                if (level < plan.sprite().alignedLevels()) {
                    byWidth.computeIfAbsent(plan.sprite().regionWidth(level), w -> new ArrayList<>()).add(plan);
                }
            }
            for (Map.Entry<Integer, List<Plan>> group : byWidth.entrySet()) {
                encodeLevel(group.getValue(), level, group.getKey());
            }
        }
        return result(plans);
    }

    /** The frames of finished plans by owner and key. */
    private static Result result(List<Plan> plans) {
        Map<Object, Map<Long, ByteBuffer[]>> result = new HashMap<>();
        int stills = 0, frames = 0;
        boolean complete = true;
        for (Plan plan : plans) {
            stills += plan.stills();
            frames += plan.frames().size();
            Map<Long, ByteBuffer[]> byKey = new HashMap<>(plan.frames().size() * 2);
            for (int i = 0; i < plan.frames().size(); i++) {
                byKey.put(AnimationFrames.key(plan.frames().get(i)), plan.chains().get(i));
                for (int level = 0; level < plan.sprite().alignedLevels(); level++) {
                    complete &= plan.chains().get(i)[level] != null;
                }
            }
            result.put(plan.sprite().owner(), byKey);
        }
        return new Result(result, stills, frames - stills, plans, complete);
    }

    private static Plan plan(Sprite sprite, int maxSteps) {
        List<Frame> frames = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (int still : sprite.stills()) {
            Frame frame = AnimationFrames.still(still % sprite.columns(), still / sprite.columns());
            if (seen.add(AnimationFrames.key(frame))) {
                frames.add(frame);
            }
        }
        int stills = frames.size();
        Timeline timeline = sprite.timeline();
        if (timeline != null && timeline.interpolated()) {
            for (int i = 0; i < timeline.indices().length; i++) {
                for (int subFrame = 0; subFrame < Math.max(1, timeline.times()[i]); subFrame++) {
                    if (!AnimationFrames.drawsBlend(timeline, i, subFrame)) {
                        continue;
                    }
                    Frame frame = AnimationFrames.blendAt(timeline, i, subFrame, maxSteps);
                    if (seen.add(AnimationFrames.key(frame))) {
                        frames.add(frame);
                    }
                }
            }
        }
        List<ByteBuffer[]> chains = new ArrayList<>(frames.size());
        for (int i = 0; i < frames.size(); i++) {
            chains.add(new ByteBuffer[sprite.frameLevels() + 1]);
        }
        return new Plan(sprite, frames, chains, stills);
    }

    /** Builds and encodes one mip level of sprites whose regions are {@code width} texels wide there. */
    private void encodeLevel(List<Plan> plans, int level, int width) {
        long total = 0;
        int largest = 0;
        for (Plan plan : plans) {
            int bytes = width * plan.sprite().regionHeight(level) * 4;
            total += (long) bytes * plan.frames().size();
            largest = Math.max(largest, bytes);
        }
        Batch batch = new Batch(level, width, (int) Math.min(total, Math.max(BATCH_BYTES, largest)));
        for (Plan plan : plans) {
            int bytes = width * plan.sprite().regionHeight(level) * 4;
            for (int from = 0; from < plan.frames().size(); ) {
                if (batch.room() < bytes) {
                    batch.flush();
                }
                int count = Math.min(plan.frames().size() - from, batch.room() / bytes);
                batch.add(plan, from, count);
                from += count;
            }
        }
        batch.flush();
    }

    /** Frames of one width stacked in one image, waiting for their blocks. */
    private final class Batch {
        private final int level, width;
        private final ByteBuffer rgba;
        /** Every content seen at this level and width, the batches before included. */
        private final Map<Long, Content> contents = new HashMap<>();
        private final List<Content> waiting = new ArrayList<>();
        private final List<Integer> heights = new ArrayList<>();
        private final List<Runnable> deliveries = new ArrayList<>();
        private int used;

        Batch(int level, int width, int bytes) {
            this.level = level;
            this.width = width;
            if (strip.capacity() < bytes) {
                strip = ByteBuffer.allocateDirect(bytes).order(ByteOrder.LITTLE_ENDIAN);
            }
            this.rgba = strip;
        }

        int room() {
            return rgba.capacity() - used;
        }

        /** Builds {@code count} frames of a sprite and keeps the ones with content not seen yet. */
        void add(Plan plan, int from, int count) {
            Sprite sprite = plan.sprite();
            int height = sprite.regionHeight(level);
            int bytes = width * height * 4;
            long[] hashes = new long[count];
            build(sprite, plan.frames().subList(from, from + count), level,
                    rgba.slice(used, bytes * count).order(ByteOrder.LITTLE_ENDIAN), hashes, target);
            int start = used;
            for (int i = 0; i < count; i++) {
                Content content = contents.get(hashes[i]);
                if (content == null) {
                    content = new Content();
                    contents.put(hashes[i], content);
                    waiting.add(content);
                    heights.add(height);
                    if (used != start + i * bytes) {
                        rgba.put(used, rgba, start + i * bytes, bytes);
                    }
                    used += bytes;
                }
                ByteBuffer[] chain = plan.chains().get(from + i);
                Content shared = content;
                deliveries.add(() -> chain[level] = shared.blocks);
            }
        }

        /** Encodes what is waiting and hands every frame its blocks. */
        void flush() {
            if (cancelled.getAsBoolean()) {
                throw new CancellationException();
            }
            if (used > 0) {
                ByteBuffer blocks = CompressionPipeline.compressBlocking("animation frames",
                        rgba.slice(0, used).order(ByteOrder.LITTLE_ENDIAN), width, used / (width * 4), target, quality,
                        Math.max(1, level));
                int offset = 0;
                for (int i = 0; blocks != null && i < waiting.size(); i++) {
                    int bytes = (width >> 2) * (heights.get(i) >> 2) * target.bytesPerBlock();
                    waiting.get(i).blocks = blocks.slice(offset, bytes).order(ByteOrder.LITTLE_ENDIAN);
                    offset += bytes;
                }
            }
            deliveries.forEach(Runnable::run);
            deliveries.clear();
            waiting.clear();
            heights.clear();
            used = 0;
        }
    }

    /**
     * Writes frames of a sprite at one mip level one after the other into {@code out}, and their content
     * hashes: in the native bridge, or in Java without it.
     */
    static void build(Sprite sprite, List<Frame> frames, int level, ByteBuffer out, long[] hashes,
                      CompressionPipeline.Target target) {
        int width = sprite.regionWidth(level), height = sprite.regionHeight(level);
        int[] corners = new int[frames.size() * 4];
        double[] weights = new double[frames.size()];
        for (int i = 0; i < weights.length; i++) {
            Frame frame = frames.get(i);
            corners[i * 4] = (frame.column() * sprite.width()) >> level;
            corners[i * 4 + 1] = (frame.row() * sprite.height()) >> level;
            corners[i * 4 + 2] = (frame.nextColumn() * sprite.width()) >> level;
            corners[i * 4 + 3] = (frame.nextRow() * sprite.height()) >> level;
            weights[i] = frame.interpolated() ? frame.progress() : -1.0;
        }
        Images images = sprite.images();
        if (AtlasKernel.buildFrames(images.level(level), images.widths()[level], images.heights()[level],
                AnimationFrames.texelMap(level, sprite.width(), sprite.padding()),
                AnimationFrames.texelMap(level, sprite.height(), sprite.padding()),
                corners, weights, AnimationFrames.BLEND.ordinal(),
                AnimationFrames.contentSeed(width, height, target), out, hashes)) {
            return;
        }
        int bytes = width * height * 4;
        ParallelWork.forEach(frames.size(), i -> {
            FramePixels pixels = AnimationFrames.pixels(images, sprite.width(), sprite.height(), sprite.padding(), frames.get(i));
            ByteBuffer rgba = out.slice(i * bytes, bytes).order(ByteOrder.LITTLE_ENDIAN);
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    rgba.putInt((y * width + x) * 4, pixels.abgr(level, x, y));
                }
            }
            hashes[i] = AnimationFrames.contentHash(rgba, width, height, target);
        });
    }
}
