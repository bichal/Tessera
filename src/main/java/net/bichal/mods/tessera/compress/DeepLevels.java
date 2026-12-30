package net.bichal.mods.tessera.compress;

import com.mojang.blaze3d.platform.NativeImage;
import net.bichal.mods.tessera.atlas.MipChainBuilder;
import net.bichal.mods.tessera.compat.GameSprites;
import net.bichal.mods.tessera.compress.AnimationFrames.FramePixels;
import net.bichal.mods.tessera.compress.AnimationFrames.Images;
import net.bichal.mods.tessera.compress.AnimationFrames.PixelSource;
import net.bichal.mods.tessera.compress.CompressionPipeline.Target;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import net.bichal.mods.tessera.selftest.TesseraSelfTest;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * The smallest mip levels of a compressed atlas with animations, where a sprite shares 4x4 blocks with its neighbours: a
 * new frame there means encoding those blocks again, neighbours included. They follow keyframes only (a blended step is a
 * couple of texels there), some ticks late, on the {@link AnimationWorker}.
 *
 * <p>{@link #changed} and {@link #flush} are for the render thread; the rest runs on the worker.
 */
final class DeepLevels {

    /**
     * Ticks between sends of the frames to the worker: waking it costs the render thread a system call, and these
     * levels are only seen from afar.
     */
    private static final int BATCH_TICKS = 8;
    /**
     * Unchanged block rows between two changed runs of a level that are still sent with them, as one
     * upload: below this a second call costs more than the rows it saves.
     */
    private static final int ROW_GAP = 4;
    /** {@code compressionQuality} of the patches at most: bc7f alone (or the fast BC1). */
    private static final int PATCH_QUALITY = 1;
    /** Band buffers kept for reuse per atlas. */
    private static final int MAX_SPARE_BANDS = 8;

    /** Blocks by what they show, of every atlas. The worker's: nothing else may touch it. */
    private static final BlockCache BY_CONTENT = new BlockCache(8L << 20);
    private static ByteBuffer scratch = ByteBuffer.allocateDirect(16 * 16 * 4).order(ByteOrder.LITTLE_ENDIAN);

    /** Drops cached deep-level blocks when no compressed atlas remains. Any thread: the worker does it, after what it has begun. */
    static void forget() {
        AnimationWorker.run(BY_CONTENT::clear);
    }

    /**
     * A frame that is shown now: its region at level 0, and how to read its pixels from the copies of the sprite's images.
     *
     * @param levels the last level it has
     */
    record Frame(SpriteContents owner, Function<PixelSource, FramePixels> pixels, int x, int y, int width, int height, int levels) {
    }

    /** One rectangle of a level, ready to upload. */
    record Patch(int level, int x, int y, int width, int height, ByteBuffer blocks) {
    }

    private final Target target;
    private final int first, last;
    /** RGBA copy of each level, with the frames as they are now. */
    private final Map<Integer, MipChainBuilder.MipLevel> copies;
    /** Copies of each animated sprite's images at these levels: a reload may close the originals. */
    private final Map<SpriteContents, PixelSource> sources;
    /** The latest frame of each region since the last send, and the ticks since then. */
    private final Map<Long, Frame> waiting = new LinkedHashMap<>();
    private int ticks;
    /** Each level's compressed blocks, made on first use. */
    private final Map<Integer, ByteBuffer> blocks = new HashMap<>();
    /**
     * Band buffers already uploaded, for the next send: taken on the worker, given back on the
     * render thread once {@code glCompressedTexSubImage2D} has copied them.
     */
    private final ConcurrentLinkedQueue<ByteBuffer> spare = new ConcurrentLinkedQueue<>();

    /**
     * @param alignedLevel the last level where every sprite has blocks of its own
     * @param maxLevel     the last level of the atlas. Those without a copy cannot be kept up to date, and
     *                     {@link #last()} is the one before them: fewer levels rather than wrong ones
     */
    DeepLevels(TextureAtlas atlas, Target target, int alignedLevel, int maxLevel, Map<Integer, MipChainBuilder.MipLevel> copies) {
        int last = alignedLevel;
        while (last < maxLevel && copies.containsKey(last + 1)) {
            last++;
        }
        this.target = target;
        this.first = alignedLevel + 1;
        this.last = last;
        this.copies = copies;
        this.sources = sources(atlas, first, last);
    }

    private static Map<SpriteContents, PixelSource> sources(TextureAtlas atlas, int first, int last) {
        Map<SpriteContents, PixelSource> sources = new IdentityHashMap<>();
        if (last < first) {
            return sources;
        }
        for (TextureAtlasSprite sprite : GameSprites.textures(atlas)) {
            SpriteContents contents = sprite.contents();
            if (GameSprites.isAnimated(contents) || DynamicSprites.procedural(contents)) {
                NativeImage[] images = contents.byMipLevel;
                if (images != null && first < images.length && GameSprites.isOpen(images[first])) {
                    int maxLevel = Math.min(last, images.length - 1);
                    while (maxLevel > first && !GameSprites.isOpen(images[maxLevel])) {
                        maxLevel--;
                    }
                    sources.put(contents, Images.copy(images, first, maxLevel));
                }
            }
        }
        return sources;
    }

    /** The last level of the atlas that can be shown: the last of these, or the one before the first if there are none. */
    int last() {
        return last;
    }

    /** Self-test: the RGBA copy of a level. */
    MipChainBuilder.MipLevel copy(int level) {
        return copies.get(level);
    }

    /** A sprite shows another frame. */
    void changed(Frame frame) {
        waiting.put(AnimationFrames.place(frame.x(), frame.y()), frame);
    }

    /**
     * Once per tick: sends the frames that wait to the worker, every {@link #BATCH_TICKS} ticks.
     *
     * @param upload gets, on the render thread, what has changed in the levels
     */
    void flush(Consumer<List<Patch>> upload) {
        if (waiting.isEmpty() || ++ticks < BATCH_TICKS) {
            return;
        }
        ticks = 0;
        List<Frame> frames = new ArrayList<>(waiting.values());
        waiting.clear();
        AnimationWorker.run(() -> {
            List<ByteBuffer> bands = new ArrayList<>();
            List<Patch> patches = patch(frames, bands);
            if (!patches.isEmpty()) {
                AnimationWorker.handOff(() -> {
                    upload.accept(patches);
                    bands.forEach(this::giveBack); // the driver has copied them
                });
            }
        });
    }

    /**
     * Writes each frame into the retained RGBA copies of the smallest levels, re-encodes
     * the block-aligned rectangles covering it (neighbouring pixels come from the copy, so they are
     * preserved) and writes them into that level's compressed copy.
     *
     * @param bands gets the buffers to be given back once they are uploaded
     * @return the runs of block rows each level changed in (runs a few rows apart as one band)
     */
    private List<Patch> patch(List<Frame> frames, List<ByteBuffer> bands) {
        long start = TesseraSelfTest.ENABLED ? System.nanoTime() : 0L;
        List<Patch> uploads = new ArrayList<>();
        Map<Integer, BitSet> dirtyRows = new HashMap<>();
        int quality = Config.get(Config.COMPRESSION_QUALITY);
        // Patches of levels only seen from afar take the fastest preset; a level's first, whole encode
        // keeps the atlas's quality.
        int patchQuality = Math.min(quality, PATCH_QUALITY);
        int patches = 0;
        int[] encodes = {0};
        try {
            for (Frame request : frames) {
                PixelSource source = sources.get(request.owner());
                if (source == null) {
                    continue;
                }
                FramePixels frame = request.pixels().apply(source);
                int levels = Math.min(last, request.levels());
                for (int level = first; level <= levels; level++) {
                    int w = request.width() >> level;
                    int h = request.height() >> level;
                    if (w < 1 || h < 1) {
                        break;
                    }
                    Patch rect = patchLevel(level, frame, request.x() >> level, request.y() >> level, w, h, patchQuality, encodes);
                    boolean fresh = !blocks.containsKey(level);
                    if (!writeIntoLevel(rect, quality)) {
                        uploads.add(rect); // no copy of this level: the rectangle on its own
                    } else {
                        BitSet rows = dirtyRows.computeIfAbsent(level, l -> new BitSet());
                        // A level just encoded whole goes up whole, so the GPU matches the copy.
                        if (fresh) {
                            rows.set(0, (copies.get(level).height() + 3) >> 2);
                        } else {
                            rows.set(rect.y() >> 2, (rect.y() + rect.height() + 3) >> 2);
                        }
                    }
                    patches++;
                }
            }
            // Each run of changed block rows goes up as one band, runs a few rows apart together.
            for (Map.Entry<Integer, BitSet> dirty : dirtyRows.entrySet()) {
                BitSet rows = dirty.getValue();
                int first = rows.nextSetBit(0);
                while (first >= 0) {
                    int end = rows.nextClearBit(first);
                    int next = rows.nextSetBit(end);
                    while (next >= 0 && next - end <= ROW_GAP) {
                        end = rows.nextClearBit(next);
                        next = rows.nextSetBit(end);
                    }
                    Patch band = levelBand(dirty.getKey(), first, end);
                    uploads.add(band);
                    bands.add(band.blocks());
                    first = next;
                }
            }
        } catch (RuntimeException e) {
            Health.fail(Module.ANIMATIONS, "the smallest mip levels of the animations could not be made", e);
        }
        if (TesseraSelfTest.ENABLED) {
            AnimationStats.addDeep(patches, encodes[0], System.nanoTime() - start);
        }
        return uploads;
    }

    /**
     * Copies a patched rectangle's blocks into its level's compressed copy, encoding the
     * whole level from its RGBA copy the first time. {@code false} if that encode failed.
     */
    private boolean writeIntoLevel(Patch rect, int quality) {
        MipChainBuilder.MipLevel copy = copies.get(rect.level());
        int bytesPerBlock = target.bytesPerBlock();
        int levelBlocksWide = (copy.width() + 3) >> 2;
        ByteBuffer levelBlocks = blocks.get(rect.level());
        if (levelBlocks == null) {
            ByteBuffer rgba = ByteBuffer.allocateDirect(copy.width() * copy.height() * 4).order(ByteOrder.LITTLE_ENDIAN);
            rgba.put(0, copy.rgba8(), 0, rgba.capacity());
            levelBlocks = FrameEncoder.encode(rgba, copy.width(), copy.height(), target, quality);
            if (levelBlocks.remaining() != levelBlocksWide * ((copy.height() + 3) >> 2) * bytesPerBlock) {
                return false;
            }
            blocks.put(rect.level(), levelBlocks);
            return true; // encoded from the copy, which already holds this frame
        }
        int rectBlocksWide = (rect.width() + 3) >> 2;
        int rectBlocksHigh = (rect.height() + 3) >> 2;
        int rowBytes = rectBlocksWide * bytesPerBlock;
        for (int row = 0; row < rectBlocksHigh; row++) {
            int dst = (((rect.y() >> 2) + row) * levelBlocksWide + (rect.x() >> 2)) * bytesPerBlock;
            levelBlocks.put(dst, rect.blocks(), rect.blocks().position() + row * rowBytes, rowBytes);
        }
        return true;
    }

    /** Block rows {@code [firstRow, endRow)} of a level's compressed copy, across its whole width. */
    private Patch levelBand(int level, int firstRow, int endRow) {
        MipChainBuilder.MipLevel copy = copies.get(level);
        int rowBytes = ((copy.width() + 3) >> 2) * target.bytesPerBlock();
        ByteBuffer band = band((endRow - firstRow) * rowBytes);
        band.put(0, blocks.get(level), firstRow * rowBytes, band.limit());
        int y = firstRow << 2;
        return new Patch(level, 0, y, copy.width(), Math.min(copy.height(), endRow << 2) - y, band);
    }

    /** One level of one frame, see {@link #patch}; counts new encodes in {@code encodes[0]}. */
    private Patch patchLevel(int level, FramePixels frame, int dstX, int dstY, int w, int h, int quality, int[] encodes) {
        MipChainBuilder.MipLevel copy = copies.get(level);
        int levelWidth = copy.width();
        int levelHeight = copy.height();
        ByteBuffer pixels = copy.rgba8().duplicate().order(ByteOrder.LITTLE_ENDIAN);
        for (int py = 0; py < h; py++) {
            for (int px = 0; px < w; px++) {
                pixels.putInt(((dstY + py) * levelWidth + dstX + px) * 4, frame.abgr(level, px, py));
            }
        }

        // Offsets snap down to the block grid; extents snap up, clamped to the
        // level edge (partial blocks are only legal where they touch the edge).
        int x0 = dstX & ~3;
        int y0 = dstY & ~3;
        int x1 = Math.min(levelWidth, (dstX + w + 3) & ~3);
        int y1 = Math.min(levelHeight, (dstY + h + 3) & ~3);
        int rw = x1 - x0;
        int rh = y1 - y0;

        int bytes = rw * rh * 4;
        if (scratch.capacity() < bytes) {
            scratch = ByteBuffer.allocateDirect(bytes).order(ByteOrder.LITTLE_ENDIAN);
        }
        ByteBuffer rect = scratch.clear();
        for (int row = 0; row < rh; row++) {
            int rowStart = ((y0 + row) * levelWidth + x0) * 4;
            rect.put(rect.position(), pixels, rowStart, rw * 4);
            rect.position(rect.position() + rw * 4);
        }
        rect.flip();
        long key = AnimationFrames.contentHash(rect, rw, rh, target);
        ByteBuffer blocks = BY_CONTENT.get(key);
        if (blocks == null) {
            blocks = FrameEncoder.encode(rect, rw, rh, target, quality);
            BY_CONTENT.put(key, blocks);
            encodes[0]++;
        }
        return new Patch(level, x0, y0, rw, rh, blocks);
    }

    /** A spare band buffer of at least {@code bytes}, or a new one (worker). */
    ByteBuffer band(int bytes) {
        for (int i = spare.size(); i > 0; i--) {
            ByteBuffer buffer = spare.poll();
            if (buffer == null) {
                break;
            }
            if (buffer.capacity() >= bytes) {
                return buffer.clear().limit(bytes);
            }
            spare.offer(buffer);
        }
        return ByteBuffer.allocateDirect(bytes).order(ByteOrder.LITTLE_ENDIAN);
    }

    /** Gives back an uploaded band buffer (render thread). */
    void giveBack(ByteBuffer buffer) {
        if (spare.size() < MAX_SPARE_BANDS) {
            spare.offer(buffer);
        }
    }
}
