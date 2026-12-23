package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import com.mojang.blaze3d.platform.NativeImage;
import net.bichal.mods.tessera.atlas.AtlasCompressionDriver;
import net.bichal.mods.tessera.atlas.MipChainBuilder;
import net.bichal.mods.tessera.compat.TesseraCompat;
import net.bichal.mods.tessera.compat.Vulkan;
import net.bichal.mods.tessera.compress.AnimationFrames.FramePixels;
import net.bichal.mods.tessera.compress.AnimationFrames.Images;
import net.bichal.mods.tessera.compress.AnimationFrames.PixelSource;
import net.bichal.mods.tessera.compress.backend.TesseraRuntime;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.selftest.TesseraSelfTest;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.lwjgl.opengl.GL11;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.lwjgl.opengl.GL13;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import net.bichal.mods.celeris.framework.async.AsyncResultQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Keeps animated sprites working on a block-compressed atlas.
 *
 * <p>Vanilla animates by writing RGBA frames into the atlas: sub-image
 * uploads up to 1.21.10, GPU draws into the atlas from 1.21.11. Both are
 * invalid on a BC texture. Instead, each frame region is encoded to BC blocks
 * and written with {@code glCompressedTexSubImage2D}. That is legal for
 * 4x4-block-aligned regions, which {@link #alignedMipLevels} guarantees by
 * capping the atlas's compressed mip chain.
 *
 * <p>Everything encoded on the render thread uses the plain software encoder:
 * the native one costs about 5 ms per call whatever the size (its setup and
 * thread pool), and a tick can need over a hundred small encodes, which the
 * self-test measured at 100-800 ms per tick against under 1 ms in software.
 * <ul>
 *   <li>Every frame is precoded: when the atlas is registered, each keyframe and each
 *       blended step of every animated sprite is encoded once in the background with the
 *       atlas's own encoder and quality ({@link AnimationPrecoder}). Steady-state cost is a
 *       lookup by which frame it is ({@link AnimationFrames#key}) and one small GPU upload per
 *       sprite and mip level; no pixel is read. A frame shown before the precode lands is
 *       encoded in software meanwhile, and replaced.</li>
 *   <li>Deep mip levels (patched per frame change, mixed with neighbouring sprites) and frames
 *       other mods upload are looked up by content: each distinct image is encoded once,
 *       then only hashed.</li>
 * </ul>
 *
 * <p>Up to 1.21.10 frames arrive through {@code SpriteContents.upload}
 * ({@link #upload}), and blended ones before that, before the game blends their pixels
 * ({@link #uploadBlend}); from 1.21.11 Tessera draws them itself, replacing
 * {@code TextureAtlas.uploadAnimationFrames} for compressed atlases
 * ({@link #drawFrames}), with the same padding and blending as vanilla's
 * {@code animate_sprite} shaders.
 *
 * <p>Render thread only.
 */
public final class CompressedAnimationUploader {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/Animations");

    /**
     * @param alignedLevel   deepest level at which every animated region is 4x4-block
     *                       aligned (direct per-sprite encode, keyframes cached)
     * @param deepLevels     RGBA copy of each level beyond alignedLevel, patched per
     *                       frame and re-encoded only over the touched blocks; owned by
     *                       the worker once registered
     * @param deepSources    copies of each animated sprite's images at those levels,
     *                       read by the worker (a reload may close the originals)
     * @param spritesByState 1.21.11+: the atlas's animation states and their sprites
     * @param bank           frames kept in VRAM and copied on the GPU (experimental, with
     *                       {@code gpuCompression}), or {@code null}
     * @param deep           the smallest levels' pending frames and compressed blocks
     * @param frames         encoded frames per sprite: blocks per mip level by {@link AnimationFrames#key}
     * @param shown          blocks each sprite's region holds now, per mip level
     * @param timelines      up to 1.21.10: the sequence of each interpolated sprite
     */
    private record AtlasState(int glId, CompressionPipeline.Target target, int maxLevel, int alignedLevel,
                              Map<Integer, MipChainBuilder.MipLevel> deepLevels,
                              Map<Object, TextureAtlasSprite> spritesByState,
                              Map<SpriteContents, PixelSource> deepSources, GpuFrameBank bank,
                              DeepBatch deep, Map<SpriteContents, Map<Long, ByteBuffer[]>> frames,
                              Map<SpriteContents, ByteBuffer[]> shown,
                              Map<SpriteContents, AnimationReader.Timeline> timelines, Precode precode) {
    }

    /**
     * While an atlas's frames are being precoded, its animations hold the frame the atlas has instead of
     * encoding every frame they show on the render thread; once the precoded frames are in, every animation
     * is drawn again from them. Render thread only.
     */
    private static final class Precode {
        boolean running;
        /** The atlas was dropped, by a reload for example: nobody waits for its frames. Read by the worker. */
        volatile boolean dropped;
        /** From 1.21.11: every animation is drawn on the next tick, whether its frame changed or not. */
        boolean redrawAll;
        /** Up to 1.21.10: the last frame held back for each region, by its place in the atlas. */
        final Map<Long, Runnable> held = new LinkedHashMap<>();
        /** Most steps a transition between two frames is blended in, see {@link AnimationPrecoder#maxSteps}. */
        int maxSteps = Integer.MAX_VALUE;
    }

    /** Compressed atlases. */
    private static final Map<TextureAtlas, AtlasState> COMPRESSED_ATLASES = new IdentityHashMap<>();
    /** Atlas currently inside cycleAnimationFrames (up to 1.21.10), or null when it is not compressed. */
    private static AtlasState active;
    /** Atlas bound for this tick's uploads (see {@link #prepareUploads}). */
    private static AtlasState prepared;
    /**
     * Atlas the work drained by {@link #prepareUploads} last bound, so neither that work nor
     * prepareUploads binds the same atlas again. Only valid while draining.
     */
    private static AtlasState drainBound;
    /**
     * Whether this tick's uploads have reset the pixel unpack state yet. Reset only before the first
     * {@code glCompressedTexSubImage2D}: frames copied from the GPU frame bank do not read it.
     */
    private static boolean unpackReset;

    /**
     * The one background thread animations use: precodes frames, re-encodes new keyframes at the
     * atlas's quality and patches the smallest mip levels (those past alignedLevel, where a sprite
     * shares 4x4 blocks with its neighbours). One thread, so patches apply in order; started when work
     * arrives and gone after {@link #WORKER_IDLE_SECONDS} without any.
     */
    private static final int WORKER_IDLE_SECONDS = 30;
    private static final ExecutorService WORKER = worker();

    private static ExecutorService worker() {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(1, 1, WORKER_IDLE_SECONDS, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(), r -> {
                    Thread thread = new Thread(r, "Tessera animation worker");
                    thread.setDaemon(true);
                    thread.setPriority(Thread.NORM_PRIORITY - 1);
                    return thread;
                });
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }
    /**
     * Ticks between sends of the smallest levels' frames to the worker: waking it costs the
     * render thread a system call, and those levels are only seen from afar.
     */
    private static final int DEEP_BATCH_TICKS = 8;
    /**
     * Unchanged block rows between two changed runs of a level that are still sent with them, as one
     * upload: below this a second call costs more than the rows it saves.
     */
    private static final int DEEP_ROW_GAP = 4;
    /** {@code compressionQuality} of the smallest levels' patches at most: bc7f alone (or the fast BC1). */
    private static final int DEEP_PATCH_QUALITY = 1;
    /** Band buffers kept for reuse per atlas. */
    private static final int MAX_SPARE_BANDS = 8;

    /** The smallest levels of one atlas: frames waiting to be patched, and the levels as the GPU has them. */
    private static final class DeepBatch {
        /** The latest frame of each sprite region since the last send; render thread only. */
        final Map<Long, DeepRequest> waiting = new LinkedHashMap<>();
        /** Ticks with frames waiting since the last send; render thread only. */
        int ticks;
        /** Each smallest level's compressed blocks, built on first use; worker only. */
        final Map<Integer, ByteBuffer> blocks = new HashMap<>();
        /**
         * Band buffers already uploaded, for the next send: taken on the worker, given back on the
         * render thread once {@code glCompressedTexSubImage2D} has copied them.
         */
        final ConcurrentLinkedQueue<ByteBuffer> spare = new ConcurrentLinkedQueue<>();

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
    /** Blocks by rectangle content, worker only. */
    private static final BlockCache DEEP_BY_CONTENT = new BlockCache(8L << 20);
    /** Worker only. */
    private static ByteBuffer deepScratch = ByteBuffer.allocateDirect(16 * 16 * 4).order(ByteOrder.LITTLE_ENDIAN);

    /**
     * One frame whose smallest levels need patching: its region at level 0 and how to read its
     * pixels from the sprite's copied images.
     */
    private record DeepRequest(SpriteContents owner, java.util.function.Function<PixelSource, FramePixels> frame,
                               int x, int y, int width, int height, int frameLevels) {
    }

    /** One patched rectangle, ready to upload. */
    private record DeepUpload(int level, int x, int y, int width, int height, ByteBuffer blocks) {
    }
    private static ByteBuffer rgbaScratch = ByteBuffer.allocateDirect(16 * 16 * 4).order(ByteOrder.LITTLE_ENDIAN);

    /**
     * Finished background work (precoded frames, best-quality keyframes), applied on the render thread.
     * Celeris's lock-free single-consumer queue: the render thread drains it without blocking and
     * without a node allocation per item. If it is ever full, the overflow queue keeps the work.
     */
    private static final AsyncResultQueue<Runnable> UPGRADES = new AsyncResultQueue<>(4096);
    private static final ConcurrentLinkedQueue<Runnable> UPGRADE_OVERFLOW = new ConcurrentLinkedQueue<>();
    private static final AtomicInteger PENDING_UPGRADES = new AtomicInteger();

    /** Encoded blocks by image content (see {@link #encodeByContent}); render thread only. */
    private static final BlockCache BY_CONTENT = new BlockCache(16L << 20);

    /** One aligned mip level of a new keyframe, kept for its best-quality re-encode. */
    private record LevelInput(ByteBuffer rgba, int width, int height) {
    }

    private CompressedAnimationUploader() {
    }

    /** Compressed uploads registered so far (self-test: it settles once this stops changing). */
    private static int registrations;

    public static int registrations() {
        return registrations;
    }

    /** Keyframes still waiting for their best-quality re-encode (self-test). */
    public static int pendingUpgrades() {
        return PENDING_UPGRADES.get();
    }

    /** Animations of an atlas can be kept running once it is compressed. */
    public static boolean canAnimate(boolean hasAnimatedSprites) {
        return !hasAnimatedSprites || !TesseraCompat.GPU_ANIMATION || AnimationReader.AVAILABLE;
    }

    /**
     * Called after a successful compressed upload of {@code atlas}.
     *
     * @param spritesByState 1.21.11+: {@link TesseraCompat#animatedSprites}
     */
    public static void register(TextureAtlas atlas, int glId, CompressionPipeline.Target target, int maxUploadedLevel,
                                int alignedLevel, Map<Integer, MipChainBuilder.MipLevel> deepLevels,
                                Map<Object, TextureAtlasSprite> spritesByState) {
        // Deep levels without a CPU copy cannot be updated; cap there so a
        // missing copy degrades to fewer levels, never to stale/garbled ones.
        int maxLevel = alignedLevel;
        while (maxLevel < maxUploadedLevel && deepLevels.containsKey(maxLevel + 1)) {
            maxLevel++;
        }
        GpuFrameBank bank = Config.get(Config.GPU_COMPRESSION) || Config.get(Config.ANIMATION_FRAMES_IN_VRAM)
                ? GpuFrameBank.create(atlas.location().toString(), target) : null;
        AtlasState state = new AtlasState(glId, target, maxLevel, alignedLevel, deepLevels, spritesByState,
                deepSources(atlas, alignedLevel, maxLevel), bank, new DeepBatch(), new IdentityHashMap<>(),
                new IdentityHashMap<>(), new IdentityHashMap<>(), new Precode());
        AtlasState previous = COMPRESSED_ATLASES.put(atlas, state);
        if (previous != null) {
            previous.precode().dropped = true;
            if (previous.bank() != null) {
                previous.bank().release();
            }
        }
        registrations++;
        precode(atlas, state);
        if (TesseraCompat.GPU_ANIMATION) {
            // The compressed chain holds frame 0 of every animated sprite; show
            // the frame each animation is on now.
            drawFrames(atlas, true);
        }
    }

    /**
     * Called when vanilla re-uploads the atlas as RGBA (reload): its state goes, and every frame encoded for
     * it. A precode still running finishes into the dropped state. Other atlases keep theirs.
     */
    public static void unregister(TextureAtlas atlas) {
        AtlasPlayer.stop(atlas);
        AtlasState removed = COMPRESSED_ATLASES.remove(atlas);
        if (removed != null) {
            removed.precode().dropped = true;
            if (removed.bank() != null) {
                removed.bank().release();
            }
            prepared = null;
            if (COMPRESSED_ATLASES.isEmpty()) {
                BY_CONTENT.clear();
            }
        }
    }

    /**
     * Self-test: the RGBA copies of the smallest levels of {@code atlas} (levels past the aligned
     * ones), which the worker keeps patching; empty if it has none.
     */
    public static Map<Integer, MipChainBuilder.MipLevel> deepLevelCopies(TextureAtlas atlas) {
        AtlasState state = COMPRESSED_ATLASES.get(atlas);
        Map<Integer, MipChainBuilder.MipLevel> copies = new java.util.TreeMap<>();
        if (state != null) {
            for (int level = state.alignedLevel() + 1; level <= state.maxLevel(); level++) {
                MipChainBuilder.MipLevel copy = state.deepLevels().get(level);
                if (copy != null) {
                    copies.put(level, copy);
                }
            }
        }
        return copies;
    }

    /** VRAM the frames of {@code everythingOnGpu} take (render thread). */
    public static long gpuAnimationBytes() {
        return GpuAnimations.totalBytes();
    }

    /** VRAM held by the experimental GPU frame banks (render thread). */
    public static long frameBankBytes() {
        return GpuFrameBank.totalBytes();
    }

    /** Queues background work for the render thread (any thread). */
    private static void handOff(Runnable work) {
        if (!UPGRADES.offer(work)) {
            UPGRADE_OVERFLOW.add(work);
        }
    }

    /**
     * Encodes every frame of every animated sprite in the atlas in the background ({@link AnimationPrecoder}).
     * Only the sprites' images are copied here (a later reload may close them).
     */
    private static void precode(TextureAtlas atlas, AtlasState state) {
        long readStart = System.nanoTime();
        int levels = state.alignedLevel();
        Map<SpriteContents, Object> stateBySprite = new IdentityHashMap<>();
        state.spritesByState().forEach((animation, sprite) -> stateBySprite.put(sprite.contents(), animation));
        List<TextureAtlasSprite> animated = new ArrayList<>();
        for (TextureAtlasSprite sprite : TesseraCompat.textures(atlas)) {
            if (TesseraCompat.isAnimated(sprite.contents())) {
                animated.add(sprite);
            }
        }
        // By name: the atlas's map lists them in another order each time the game starts, and the frames'
        // cache entry is found by their order too.
        animated.sort(java.util.Comparator.comparing(sprite -> sprite.contents().name().toString()));
        List<AnimationPrecoder.Sprite> sprites = new ArrayList<>(animated.size());
        for (TextureAtlasSprite sprite : animated) {
            SpriteContents contents = sprite.contents();
            NativeImage[] images = contents.byMipLevel;
            int frameLevels = Math.min(levels, images.length - 1);
            Object animation = stateBySprite.get(contents);
            AnimationReader.Timeline timeline = TesseraCompat.GPU_ANIMATION
                    ? (animation != null && AnimationReader.AVAILABLE ? AnimationReader.timeline(animation) : null)
                    : AnimationReader.legacyTimeline(contents);
            if (!TesseraCompat.GPU_ANIMATION && timeline != null && timeline.interpolated()) {
                state.timelines().put(contents, timeline);
            }
            sprites.add(new AnimationPrecoder.Sprite(contents, contents.width(), contents.height(),
                    TesseraCompat.padding(sprite), Math.max(1, images[0].getWidth() / contents.width()), frameLevels,
                    TesseraCompat.uniqueFrames(contents), timeline, Images.copy(images, 0, frameLevels)));
        }
        if (sprites.isEmpty()) {
            return;
        }
        long readMillis = (System.nanoTime() - readStart) / 1_000_000;
        CompressionPipeline.Target target = state.target();
        int quality = Config.get(Config.COMPRESSION_QUALITY);
        int memory = Config.get(Config.ANIMATION_MEMORY_MB);
        int maxSteps = state.precode().maxSteps = AnimationPrecoder.maxSteps(sprites, target, (long) memory << 20);
        if (maxSteps < Integer.MAX_VALUE) {
            LOGGER.info("Blended animation frames would take more than {} MB (animationMemoryMb): at most {} steps"
                    + " between two frames.", memory, maxSteps);
        }
        PENDING_UPGRADES.incrementAndGet();
        state.precode().running = true;
        try {
            WORKER.execute(() -> {
                try {
                    if (state.precode().dropped) {
                        return;
                    }
                    long start = System.nanoTime();
                    String key = AnimationPrecoder.cacheKey(sprites, quality, maxSteps);
                    AnimationPrecoder.Result stored = loadFrames(key, sprites, target, quality, maxSteps);
                    AnimationPrecoder.Result result = stored != null ? stored
                            : AnimationPrecoder.encode(sprites, target, quality, maxSteps, () -> state.precode().dropped);
                    LOGGER.info("Precoded {} animation frames and {} blended frames ({} mip level(s)): {} ms copying"
                                    + " sprite images on the render thread, {} ms {} in the background.",
                            result.stills(), result.blends(), levels + 1, readMillis, (System.nanoTime() - start) / 1_000_000,
                            stored != null ? "reading them from the disk cache" : "building and encoding");
                    handOff(() -> {
                        finishPrecode(state);
                        result.frames().forEach((owner, frames) -> addPrecoded(state, (SpriteContents) owner, frames));
                    });
                    if (stored == null) {
                        storeFrames(key, result, target, quality); // the animations already have them
                    }
                } catch (java.util.concurrent.CancellationException e) {
                    LOGGER.debug("Precoding of a dropped atlas's animations stopped");
                } catch (Throwable t) { // running out of memory included: the animations must move again
                    LOGGER.warn("Precoding animation frames failed; they are encoded when first shown", t);
                    handOff(() -> finishPrecode(state));
                } finally {
                    PENDING_UPGRADES.decrementAndGet();
                }
            });
        } catch (RejectedExecutionException e) {
            state.precode().running = false;
            PENDING_UPGRADES.decrementAndGet();
        }
    }

    private static AnimationPrecoder.Result loadFrames(String key, List<AnimationPrecoder.Sprite> sprites,
                                                       CompressionPipeline.Target target, int quality, int maxSteps) {
        try {
            return AnimationPrecoder.load(AtlasCompressionDriver.cache(), key, sprites, target, quality, maxSteps);
        } catch (IOException | RuntimeException e) {
            LOGGER.debug("Ignoring unreadable animation frames {}", key, e);
            return null;
        }
    }

    private static void storeFrames(String key, AnimationPrecoder.Result result, CompressionPipeline.Target target,
                                    int quality) {
        try {
            AnimationPrecoder.store(AtlasCompressionDriver.cache(), key, result, target, quality);
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            LOGGER.debug("Animation frames not kept in the disk cache", e);
        }
    }

    /** Puts a sprite's precoded frames in the cache, over those encoded in software meanwhile (render thread). */
    private static void addPrecoded(AtlasState state, SpriteContents owner, Map<Long, ByteBuffer[]> frames) {
        Map<Long, ByteBuffer[]> cache = state.frames().putIfAbsent(owner, frames);
        if (cache == null) {
            return;
        }
        frames.forEach((key, precoded) -> cache.merge(key, precoded, (shown, best) -> {
            // A level that failed to encode, or that was not precoded, keeps what it has.
            ByteBuffer[] chain = java.util.Arrays.copyOf(shown, Math.max(shown.length, best.length));
            for (int level = 0; level < best.length; level++) {
                if (best[level] != null) {
                    chain[level] = best[level];
                }
            }
            return chain;
        }));
    }

    /** The precode of {@code state} is over: its animations move again, all drawn on the next tick (render thread). */
    private static void finishPrecode(AtlasState state) {
        state.precode().running = false;
        state.precode().redrawAll = true;
    }

    public static void beginAnimationCycle(TextureAtlas atlas) {
        AtlasPlayer.beginCycle(atlas);
        active = COMPRESSED_ATLASES.get(atlas);
        prepared = null;
    }

    /** The end of a cycle that failed. */
    public static void dropAnimationCycle() {
        AtlasPlayer.dropCycle();
        active = null;
        prepared = null;
    }

    /** Whether the atlas whose animations the game is showing right now has its frames from here. */
    public static boolean cycling() {
        return active != null || AtlasPlayer.cycling();
    }

    /** Whether an atlas has its frames from here. */
    public static boolean holds(TextureAtlas atlas) {
        return COMPRESSED_ATLASES.containsKey(atlas) || AtlasPlayer.of(atlas) != null;
    }

    public static void endAnimationCycle() {
        AtlasPlayer.endCycle();
        if (active != null) {
            if (!active.precode().held.isEmpty()) {
                prepareUploads(active); // in case nothing else is drawn after the precode ends
            }
            flushDeepRequests(active);
        }
        active = null;
        prepared = null;
    }

    /**
     * Once per tick and atlas rather than per sprite: applies finished background work and binds the
     * atlas (the unpack state waits for the first upload that reads it).
     */
    private static void prepareUploads(AtlasState state) {
        if (prepared == state) {
            return;
        }
        drainBound = null;
        unpackReset = false; // vanilla may have set it since the last tick
        UPGRADES.drainTo(Runnable::run, UPGRADES.capacity());
        for (Runnable upgrade; (upgrade = UPGRADE_OVERFLOW.poll()) != null; ) {
            upgrade.run();
        }
        bindForUploads(state);
        drainBound = null;
        prepared = state;
        Precode precode = state.precode();
        if (!precode.running && !precode.held.isEmpty()) {
            List<Runnable> frames = List.copyOf(precode.held.values());
            precode.held.clear();
            frames.forEach(Runnable::run);
        }
    }

    /** Binds the atlas, unless the work being drained already did. */
    private static void bindForUploads(AtlasState state) {
        if (drainBound != state) {
            if (!Vulkan.active()) {
                TesseraCompat.bindTexture(state.glId());
            }
            drainBound = state;
        }
    }

    /** Resets the pixel unpack state once per tick, before the first upload that sends blocks from the CPU. */
    static void resetUnpackOnce() {
        if (!unpackReset) {
            TesseraCompat.resetUnpackState();
            unpackReset = true;
        }
    }

    /**
     * Writes cached blocks over a region of the bound atlas: copied from the GPU frame bank when the
     * atlas has one, otherwise uploaded (a duplicate: cached buffers are shared and never moved).
     */
    private static void uploadBlocks(AtlasState state, int level, int x, int y, int w, int h, int glFormat,
                                     ByteBuffer blocks) {
        if (level < AtlasStreaming.firstLevel(state.glId())) {
            return; // not there: streaming is for what does not move
        }
        if (TesseraSelfTest.ENABLED) {
            EncodeStats.uploads++;
        }
        if (state.bank() != null && state.bank().copy(state.glId(), level, x, y, w, h, blocks)) {
            return;
        }
        if (Vulkan.active()) {
            VulkanTextures.write(state.glId(), level, x, y, w, h, blocks);
            return;
        }
        resetUnpackOnce();
        GL13.glCompressedTexSubImage2D(GL11.GL_TEXTURE_2D, level, x, y, w, h, glFormat, blocks.duplicate());
    }

    /**
     * Highest mip level at which every animated sprite region stays aligned to
     * 4x4 blocks (position and size), so compressed sub-image updates are legal;
     * -1 when one is not even at level 0, and the atlas cannot be compressed.
     *
     * @param animatedRects see {@link #animatedRects}
     */
    public static int alignedMipLevels(int requestedMaxLevel, int[] animatedRects) {
        int level = requestedMaxLevel;
        for (int i = 0; i < animatedRects.length; i += 4) {
            int x = animatedRects[i], y = animatedRects[i + 1], w = animatedRects[i + 2], h = animatedRects[i + 3];
            // Whole multiples, not x >> level: that would drop the remainder that makes a sprite unaligned.
            while (level >= 0 && ((x | y | w | h) & (4 << level) - 1) != 0) {
                level--;
            }
        }
        return level;
    }

    /** Where the animated ones of {@code sprites} are, padding included: x, y, width and height of each. */
    public static int[] animatedRects(java.util.Collection<TextureAtlasSprite> sprites) {
        return sprites.stream()
                .filter(sprite -> TesseraCompat.isAnimated(sprite.contents()))
                .flatMapToInt(sprite -> {
                    int padding = TesseraCompat.padding(sprite);
                    return java.util.stream.IntStream.of(sprite.getX(), sprite.getY(),
                            sprite.contents().width() + 2 * padding, sprite.contents().height() + 2 * padding);
                })
                .toArray();
    }

    private static boolean isBlockAligned(int x, int y, int w, int h) {
        return w > 0 && h > 0 && ((x | y | w | h) & 3) == 0;
    }

    /**
     * Up to 1.21.10: replacement for {@code SpriteContents.upload} on a compressed atlas.
     *
     * @return false when the active atlas is not compressed (caller runs vanilla's upload)
     */
    public static boolean upload(SpriteContents contents, int x, int y, int frameX, int frameY, NativeImage[] images) {
        if (AtlasPlayer.show(contents, frameX / contents.width(), frameY / contents.height(), images == contents.byMipLevel)) {
            return true;
        }
        AtlasState state = active;
        if (state == null) {
            return false;
        }
        long drawStart = TesseraSelfTest.ENABLED ? System.nanoTime() : 0L;
        int w = contents.width();
        int h = contents.height();
        // Any other images are not the sprite's own (a blend made by the game or by another mod): by content.
        boolean own = images == contents.byMipLevel;
        AnimationReader.Frame frame = AnimationFrames.still(frameX / w, frameY / h);
        Runnable write = () -> writeFrame(state, contents, own ? AnimationFrames.key(frame) : UNKEYED, own, x, y, w, h,
                images.length - 1,
                AnimationFrames.pixels((level, px, py) -> TesseraCompat.abgr(images[level], px, py), w, h, 0, frame),
                source -> AnimationFrames.pixels(source, w, h, 0, frame));
        prepareUploads(state); // applies a finished precode
        if (own && state.precode().running) {
            state.precode().held.put(((long) x << 32) | (y & 0xFFFFFFFFL), write);
        } else {
            write.run();
        }
        if (TesseraSelfTest.ENABLED) {
            EncodeStats.addDraw(System.nanoTime() - drawStart);
        }
        return true;
    }

    /**
     * Up to 1.21.10: replacement for {@code InterpolationData.uploadInterpolatedFrame} on a compressed atlas.
     * The game blends every pixel of every mip level there, each tick, to upload the result: a blend known
     * by its frames and progress needs none of that.
     *
     * @param index    where the sprite is in its sequence
     * @param subFrame ticks since that frame started
     * @return false when the active atlas is not compressed (caller runs vanilla's blend)
     */
    public static boolean uploadBlend(SpriteContents contents, int index, int subFrame, int x, int y) {
        if (AtlasPlayer.showBlend(contents, index, subFrame)) {
            return true;
        }
        AtlasState state = active;
        AnimationReader.Timeline timeline = state != null ? state.timelines().get(contents) : null;
        if (timeline == null || index >= timeline.indices().length) {
            return false;
        }
        prepareUploads(state); // applies a finished precode, even where every animation is a blend
        if (state.precode().running || !AnimationFrames.drawsBlend(timeline, index, subFrame)) {
            return true;
        }
        long drawStart = TesseraSelfTest.ENABLED ? System.nanoTime() : 0L;
        NativeImage[] images = contents.byMipLevel;
        AnimationReader.Frame frame = AnimationFrames.blendAt(timeline, index, subFrame, state.precode().maxSteps);
        writeFrame(state, contents, AnimationFrames.key(frame), false, x, y, contents.width(), contents.height(),
                images.length - 1, AnimationFrames.pixels((level, px, py) -> TesseraCompat.abgr(images[level], px, py),
                        contents.width(), contents.height(), 0, frame), null);
        if (TesseraSelfTest.ENABLED) {
            EncodeStats.addDraw(System.nanoTime() - drawStart);
        }
        return true;
    }

    /**
     * 1.21.11+: replacement for {@code TextureAtlas.uploadAnimationFrames} on a
     * compressed atlas. Draws what {@code SpriteContents.AnimationState.drawToAtlas}
     * would: the current frame (blended with the next one for interpolated
     * sprites) over the sprite's padded region, edge pixels repeated into the
     * padding, at every mip level.
     *
     * @param all every animation, not only those vanilla would redraw this tick
     * @return false when the atlas is not compressed (caller runs vanilla's passes)
     */
    public static boolean drawFrames(TextureAtlas atlas, boolean all) {
        if (AtlasPlayer.drawFrames(atlas)) {
            return true;
        }
        AtlasState state = COMPRESSED_ATLASES.get(atlas);
        if (state == null) {
            return false;
        }
        long drawStart = TesseraSelfTest.ENABLED ? System.nanoTime() : 0L;
        prepared = null; // vanilla may have bound something else since the last tick
        prepareUploads(state); // applies a finished precode
        Precode precode = state.precode();
        if (precode.running) {
            prepared = null;
            return true; // the atlas keeps its frames until the precoded ones are in
        }
        boolean drawAll = all || precode.redrawAll;
        precode.redrawAll = false;
        for (Map.Entry<Object, TextureAtlasSprite> entry : state.spritesByState().entrySet()) {
            Object animation = entry.getKey();
            if (!drawAll && !AnimationReader.needsToDraw(animation)) {
                continue;
            }
            TextureAtlasSprite sprite = entry.getValue();
            AnimationReader.Frame frame = AnimationReader.read(animation, precode.maxSteps);
            SpriteContents contents = sprite.contents();
            NativeImage[] images = contents.byMipLevel;
            int w = contents.width();
            int h = contents.height();
            int padding = TesseraCompat.padding(sprite);
            // The smallest levels show the frame itself. Interpolated sprites never draw a pure keyframe
            // here: theirs follow the start of each frame (progress 0) instead.
            AnimationReader.Frame start = AnimationFrames.still(frame.column(), frame.row());
            writeFrame(state, contents, AnimationFrames.key(frame), !frame.interpolated() || frame.progress() == 0.0,
                    sprite.getX(), sprite.getY(), w + 2 * padding, h + 2 * padding, images.length - 1,
                    AnimationFrames.pixels((level, px, py) -> TesseraCompat.abgr(images[level], px, py), w, h, padding, frame),
                    source -> AnimationFrames.pixels(source, w, h, padding, start));
        }
        flushDeepRequests(state);
        prepared = null;
        if (TesseraSelfTest.ENABLED) {
            EncodeStats.addDraw(System.nanoTime() - drawStart);
        }
        return true;
    }

    /** The key of a frame that is not one of its sprite's: looked up by its pixels. */
    private static final long UNKEYED = -1L;

    /**
     * Writes one frame over the region at {@code (x, y)} of size {@code width x height}
     * (level 0; halved per level) at every compressed level the frame has.
     *
     * @param key        {@link AnimationFrames#key}, or {@link #UNKEYED}
     * @param updateDeep also patch the levels past the aligned ones, with {@code deepFrame} (keyframes and
     *                   frame starts only)
     */
    private static void writeFrame(AtlasState state, SpriteContents owner, long key, boolean updateDeep,
                                   int x, int y, int width, int height, int frameLevels, FramePixels pixels,
                                   java.util.function.Function<PixelSource, FramePixels> deepFrame) {
        prepareUploads(state);
        boolean cacheable = key != UNKEYED;
        boolean blend = cacheable && key < 0;
        ByteBuffer[] cached = null;
        Map<Long, ByteBuffer[]> spriteCache = null;
        if (cacheable) {
            spriteCache = state.frames().computeIfAbsent(owner, c -> new HashMap<>());
            cached = spriteCache.get(key);
        }
        if (blend && TesseraSelfTest.ENABLED) {
            EncodeStats.countBlend(cached != null);
        }
        int levels = Math.min(state.maxLevel(), frameLevels);
        ByteBuffer[] encoded = cached != null ? cached : new ByteBuffer[levels + 1];
        ByteBuffer[] shown = state.shown().computeIfAbsent(owner, c -> new ByteBuffer[AnimationFrames.MAX_LEVELS]);
        int glFormat = state.target().glFormat();
        // A new frame: its pixels per level, for the best-quality re-encode.
        LevelInput[] inputs = cacheable && cached == null && TesseraRuntime.isNativeActive()
                ? new LevelInput[levels + 1] : null;

        for (int level = 0; level <= levels; level++) {
            int w = width >> level;
            int h = height >> level;
            if (w < 1 || h < 1) {
                break; // same guard as vanilla's upload
            }
            if (level > state.alignedLevel()) {
                // The smallest levels, where the sprite shares 4x4 blocks with its neighbours, follow
                // keyframes only (a blended step there is a couple of texels), patched on the worker.
                if (updateDeep) {
                    state.deep().waiting.put(((long) x << 32) | (y & 0xFFFFFFFFL),
                            new DeepRequest(owner, deepFrame, x, y, width, height, frameLevels));
                }
                break; // every level from here on is one of them
            }
            if (!isBlockAligned(x >> level, y >> level, w, h)) {
                break; // unreachable: an atlas is only registered with every level up to here aligned
            }
            ByteBuffer blocks = encoded[level];
            if (blocks == null) {
                ByteBuffer rgba = frameRgba(pixels, level, w, h);
                if (!cacheable) {
                    blocks = encodeByContent(rgba, w, h, state.target());
                } else {
                    if (inputs != null) {
                        inputs[level] = new LevelInput(copyOf(rgba), w, h);
                    }
                    if (TesseraSelfTest.ENABLED && !blend) {
                        EncodeStats.keyframeMisses++;
                    }
                    blocks = encodeFast(rgba, w, h, state.target());
                    encoded[level] = blocks;
                }
            }
            if (shown[level] == blocks) {
                // Cached buffers are never changed, so the region already holds these blocks.
                if (TesseraSelfTest.ENABLED) {
                    EncodeStats.unchanged++;
                }
                continue;
            }
            uploadBlocks(state, level, x >> level, y >> level, w, h, glFormat, blocks);
            shown[level] = blocks;
        }
        if (cacheable && cached == null) {
            spriteCache.put(key, encoded);
            if (inputs != null) {
                encodeBestLater(spriteCache, key, encoded, inputs, state.target());
            }
        }
    }

    /**
     * Re-encodes a new frame with the atlas's own encoder on the background
     * thread; the next frame drawn on the render thread puts it in the cache,
     * unless the entry changed meanwhile (a reload dropped the cache).
     */
    private static void encodeBestLater(Map<Long, ByteBuffer[]> spriteCache, long key, ByteBuffer[] fast,
                                        LevelInput[] inputs, CompressionPipeline.Target target) {
        encodeBestLater(target, inputs, fast, best -> {
            if (spriteCache.get(key) == fast) {
                spriteCache.put(key, best);
            }
        });
    }

    /**
     * Encodes {@code inputs} with the atlas's own encoder on the background thread,
     * then hands {@code apply} the result (levels that failed keep {@code fast}) on
     * the render thread, before the next frame is drawn.
     */
    private static void encodeBestLater(CompressionPipeline.Target target, LevelInput[] inputs, ByteBuffer[] fast,
                                        java.util.function.Consumer<ByteBuffer[]> apply) {
        PENDING_UPGRADES.incrementAndGet();
        try {
            WORKER.execute(() -> {
                try {
                    ByteBuffer[] best = fast.clone();
                    int quality = Config.get(Config.COMPRESSION_QUALITY);
                    for (int level = 0; level < inputs.length; level++) {
                        LevelInput in = inputs[level];
                        if (in == null) {
                            continue;
                        }
                        long start = System.nanoTime();
                        ByteBuffer blocks = CompressionPipeline.compressBlocking("animation", in.rgba(), in.width(),
                                in.height(), target, quality, level);
                        if (TesseraSelfTest.ENABLED) {
                            EncodeStats.addBest(System.nanoTime() - start);
                        }
                        if (blocks != null) {
                            best[level] = blocks;
                        }
                    }
                    handOff(() -> apply.accept(best));
                } finally {
                    PENDING_UPGRADES.decrementAndGet();
                }
            });
        } catch (RejectedExecutionException e) {
            PENDING_UPGRADES.decrementAndGet();
        }
    }

    /**
     * Blocks for an image that may have been encoded before: by a 64-bit hash of its
     * pixels, size and format; the cached buffer itself, never to be changed (callers upload a
     * duplicate). A new image is encoded in software now, and the native encoder redoes it in the
     * background; the cache takes that version.
     */
    private static ByteBuffer encodeByContent(ByteBuffer rgba, int w, int h, CompressionPipeline.Target target) {
        long key = AnimationFrames.contentHash(rgba, w, h, target);
        ByteBuffer known = BY_CONTENT.get(key);
        if (known != null) {
            if (TesseraSelfTest.ENABLED) {
                EncodeStats.found++;
            }
            return known;
        }
        ByteBuffer input = TesseraRuntime.isNativeActive() && (w & 3) == 0 && (h & 3) == 0 ? copyOf(rgba) : null;
        ByteBuffer blocks = encodeFast(rgba, w, h, target);
        BY_CONTENT.put(key, blocks);
        if (input != null) {
            encodeBestLater(target, new LevelInput[]{new LevelInput(input, w, h)}, new ByteBuffer[]{blocks},
                    better -> {
                        if (BY_CONTENT.get(key) == blocks) {
                            BY_CONTENT.put(key, better[0]);
                        }
                    });
        }
        return blocks;
    }

    private static ByteBuffer copyOf(ByteBuffer rgba) {
        ByteBuffer copy = ByteBuffer.allocateDirect(rgba.remaining()).order(ByteOrder.LITTLE_ENDIAN);
        copy.put(rgba.duplicate()).flip();
        return copy;
    }

    /** Copies of each animated sprite's images at the levels past {@code alignedLevel} (render thread). */
    private static Map<SpriteContents, PixelSource> deepSources(TextureAtlas atlas, int alignedLevel, int maxLevel) {
        Map<SpriteContents, PixelSource> sources = new IdentityHashMap<>();
        if (maxLevel <= alignedLevel) {
            return sources;
        }
        for (TextureAtlasSprite sprite : TesseraCompat.textures(atlas)) {
            SpriteContents contents = sprite.contents();
            if (!TesseraCompat.isAnimated(contents)) {
                continue;
            }
            NativeImage[] images = contents.byMipLevel;
            sources.put(contents, Images.copy(images, alignedLevel + 1, Math.min(maxLevel, images.length - 1)));
        }
        return sources;
    }

    /** Sends the waiting frames to the worker every {@link #DEEP_BATCH_TICKS} ticks (render thread). */
    private static void flushDeepRequests(AtlasState state) {
        DeepBatch batch = state.deep();
        if (batch.waiting.isEmpty() || ++batch.ticks < DEEP_BATCH_TICKS) {
            return;
        }
        batch.ticks = 0;
        List<DeepRequest> requests = new ArrayList<>(batch.waiting.values());
        batch.waiting.clear();
        try {
            WORKER.execute(() -> patchDeepLevels(state, requests));
        } catch (RejectedExecutionException ignored) {
            // shutting down
        }
    }

    /**
     * Worker: writes each frame into the retained RGBA copies of the smallest levels, re-encodes
     * the block-aligned rectangles covering it (neighbouring pixels come from the copy, so they are
     * preserved) and writes them into that level's compressed copy. The render thread then uploads
     * the runs of block rows each level changed in (runs a few rows apart as one band), before its next draw.
     */
    private static void patchDeepLevels(AtlasState state, List<DeepRequest> requests) {
        long start = System.nanoTime();
        List<DeepUpload> uploads = new ArrayList<>();
        List<ByteBuffer> bands = new ArrayList<>();
        Map<Integer, java.util.BitSet> dirtyRows = new HashMap<>();
        int quality = Config.get(Config.COMPRESSION_QUALITY);
        // Patches of levels only seen from afar take the fastest preset; a level's first, whole encode
        // keeps the atlas's quality.
        int patchQuality = Math.min(quality, DEEP_PATCH_QUALITY);
        int patches = 0;
        int[] encodes = {0};
        try {
            for (DeepRequest request : requests) {
                PixelSource source = state.deepSources().get(request.owner());
                if (source == null) {
                    continue;
                }
                FramePixels frame = request.frame().apply(source);
                int levels = Math.min(state.maxLevel(), request.frameLevels());
                for (int level = state.alignedLevel() + 1; level <= levels; level++) {
                    int w = request.width() >> level;
                    int h = request.height() >> level;
                    if (w < 1 || h < 1) {
                        break;
                    }
                    DeepUpload rect = patchDeepLevel(state, level, frame, request.x() >> level,
                            request.y() >> level, w, h, patchQuality, encodes);
                    boolean fresh = !state.deep().blocks.containsKey(level);
                    if (!writeIntoLevel(state, rect, quality)) {
                        uploads.add(rect); // no copy of this level: the rectangle on its own
                    } else {
                        java.util.BitSet rows = dirtyRows.computeIfAbsent(level, l -> new java.util.BitSet());
                        // A level just encoded whole goes up whole, so the GPU matches the copy.
                        if (fresh) {
                            rows.set(0, (state.deepLevels().get(level).height() + 3) >> 2);
                        } else {
                            rows.set(rect.y() >> 2, (rect.y() + rect.height() + 3) >> 2);
                        }
                    }
                    patches++;
                }
            }
            // Each run of changed block rows goes up as one band, runs a few rows apart together.
            for (Map.Entry<Integer, java.util.BitSet> dirty : dirtyRows.entrySet()) {
                java.util.BitSet rows = dirty.getValue();
                int first = rows.nextSetBit(0);
                while (first >= 0) {
                    int end = rows.nextClearBit(first);
                    int next = rows.nextSetBit(end);
                    while (next >= 0 && next - end <= DEEP_ROW_GAP) {
                        end = rows.nextClearBit(next);
                        next = rows.nextSetBit(end);
                    }
                    DeepUpload band = levelBand(state, dirty.getKey(), first, end);
                    uploads.add(band);
                    bands.add(band.blocks());
                    first = next;
                }
            }
        } catch (RuntimeException e) {
            Health.fail(Module.ANIMATIONS, "the smallest mip levels of the animations could not be made", e);
        }
        if (TesseraSelfTest.ENABLED) {
            EncodeStats.addDeep(patches, encodes[0], System.nanoTime() - start);
        }
        if (uploads.isEmpty()) {
            return;
        }
        handOff(() -> {
            if (!COMPRESSED_ATLASES.containsValue(state)) {
                return; // reloaded meanwhile
            }
            // Runs while the render thread prepares some atlas's uploads, before it binds that atlas.
            bindForUploads(state);
            if (!Vulkan.active()) {
                resetUnpackOnce();
            }
            int glFormat = state.target().glFormat();
            for (DeepUpload upload : uploads) {
                if (upload.level() < AtlasStreaming.firstLevel(state.glId())) {
                    continue;
                }
                // Not through the frame bank: these bands change with every send.
                if (TesseraSelfTest.ENABLED) {
                    EncodeStats.uploads++;
                }
                if (Vulkan.active()) {
                    VulkanTextures.write(state.glId(), upload.level(), upload.x(), upload.y(), upload.width(), upload.height(), upload.blocks());
                    continue;
                }
                GL13.glCompressedTexSubImage2D(GL11.GL_TEXTURE_2D, upload.level(), upload.x(), upload.y(),
                        upload.width(), upload.height(), glFormat, upload.blocks().duplicate());
            }
            // The driver has copied them: the next send may reuse them.
            bands.forEach(state.deep()::giveBack);
        });
    }

    /**
     * Worker: copies a patched rectangle's blocks into its level's compressed copy, encoding the
     * whole level from its RGBA copy the first time. {@code false} if that encode failed.
     */
    private static boolean writeIntoLevel(AtlasState state, DeepUpload rect, int quality) {
        MipChainBuilder.MipLevel copy = state.deepLevels().get(rect.level());
        int bytesPerBlock = state.target().bytesPerBlock();
        int levelBlocksWide = (copy.width() + 3) >> 2;
        ByteBuffer levelBlocks = state.deep().blocks.get(rect.level());
        if (levelBlocks == null) {
            ByteBuffer rgba = ByteBuffer.allocateDirect(copy.width() * copy.height() * 4).order(ByteOrder.LITTLE_ENDIAN);
            rgba.put(0, copy.rgba8(), 0, rgba.capacity());
            levelBlocks = encodeOffThread(rgba, copy.width(), copy.height(), state.target(), quality);
            if (levelBlocks.remaining() != levelBlocksWide * ((copy.height() + 3) >> 2) * bytesPerBlock) {
                return false;
            }
            state.deep().blocks.put(rect.level(), levelBlocks);
            return true; // encoded from the copy, which already holds this frame
        }
        int rectBlocksWide = (rect.width() + 3) >> 2;
        int rectBlocksHigh = (rect.height() + 3) >> 2;
        int rowBytes = rectBlocksWide * bytesPerBlock;
        ByteBuffer blocks = rect.blocks();
        for (int row = 0; row < rectBlocksHigh; row++) {
            int dst = (((rect.y() >> 2) + row) * levelBlocksWide + (rect.x() >> 2)) * bytesPerBlock;
            levelBlocks.put(dst, blocks, blocks.position() + row * rowBytes, rowBytes);
        }
        return true;
    }

    /** Worker: block rows {@code [firstRow, endRow)} of a level's compressed copy, across its whole width. */
    private static DeepUpload levelBand(AtlasState state, int level, int firstRow, int endRow) {
        MipChainBuilder.MipLevel copy = state.deepLevels().get(level);
        int rowBytes = ((copy.width() + 3) >> 2) * state.target().bytesPerBlock();
        ByteBuffer band = state.deep().band((endRow - firstRow) * rowBytes);
        band.put(0, state.deep().blocks.get(level), firstRow * rowBytes, band.limit());
        int y = firstRow << 2;
        return new DeepUpload(level, 0, y, copy.width(), Math.min(copy.height(), endRow << 2) - y, band);
    }

    /** Worker: one level of one frame, see {@link #patchDeepLevels}; counts new encodes in {@code encodes[0]}. */
    private static DeepUpload patchDeepLevel(AtlasState state, int level, FramePixels frame, int dstX, int dstY,
                                             int w, int h, int quality, int[] encodes) {
        MipChainBuilder.MipLevel copy = state.deepLevels().get(level);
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
        if (deepScratch.capacity() < bytes) {
            deepScratch = ByteBuffer.allocateDirect(bytes).order(ByteOrder.LITTLE_ENDIAN);
        }
        ByteBuffer rect = deepScratch.clear();
        for (int row = 0; row < rh; row++) {
            int rowStart = ((y0 + row) * levelWidth + x0) * 4;
            rect.put(rect.position(), pixels, rowStart, rw * 4);
            rect.position(rect.position() + rw * 4);
        }
        rect.flip();
        long key = AnimationFrames.contentHash(rect, rw, rh, state.target());
        ByteBuffer blocks = DEEP_BY_CONTENT.get(key);
        if (blocks == null) {
            blocks = encodeOffThread(rect, rw, rh, state.target(), quality);
            DEEP_BY_CONTENT.put(key, blocks);
            encodes[0]++;
        }
        return new DeepUpload(level, x0, y0, rw, rh, blocks);
    }

    /**
     * Encodes a rectangle off the render thread (bleeds {@code rgba} in place): the native encoder at
     * the atlas's quality, else the pure-Java one.
     */
    private static ByteBuffer encodeOffThread(ByteBuffer rgba, int w, int h, CompressionPipeline.Target target,
                                              int quality) {
        if (TesseraRuntime.isNativeActive() && rgba.isDirect()) {
            try {
                ByteBuffer blocks = target == CompressionPipeline.Target.BC7
                        ? TesseraRuntime.backend().compressBc7(rgba, w, h, quality, true)
                        : TesseraRuntime.backend().compressBc1(rgba, w, h, quality, true);
                if (blocks != null) {
                    return blocks;
                }
            } catch (RuntimeException | UnsatisfiedLinkError ignored) {
                // pure Java below
            }
        }
        return encodeInJava(rgba, w, h, target);
    }

    /** The pure-Java encoder (bleeds {@code rgba} in place). */
    private static ByteBuffer encodeInJava(ByteBuffer rgba, int w, int h, CompressionPipeline.Target target) {
        return target == CompressionPipeline.Target.BC7
                ? TesseraRuntime.softwareBackend().compressBc7(rgba, w, h, 0, true)
                : TesseraRuntime.softwareBackend().compressBc1(rgba, w, h, 0, true);
    }

    /** One frame's pixels at a mip level as RGBA8, in the shared scratch buffer (render thread only). */
    private static ByteBuffer frameRgba(FramePixels pixels, int level, int w, int h) {
        int bytes = w * h * 4;
        if (rgbaScratch.capacity() < bytes) {
            rgbaScratch = ByteBuffer.allocateDirect(bytes).order(ByteOrder.LITTLE_ENDIAN);
        }
        ByteBuffer rgba = rgbaScratch.clear();
        for (int py = 0; py < h; py++) {
            for (int px = 0; px < w; px++) {
                // ABGR written little-endian is R,G,B,A bytes.
                rgba.putInt(pixels.abgr(level, px, py));
            }
        }
        rgba.flip();
        return rgba;
    }

    /**
     * The fastest encoder, for everything encoded on the render thread (bleeds {@code rgba} in place):
     * the native one at preset 0 (bc7f alone for BC7; a frame stays on this thread, it is far below the
     * bridge's threading threshold), else the pure-Java one. The best-quality re-encode follows in the
     * background either way.
     */
    private static ByteBuffer encodeFast(ByteBuffer rgba, int w, int h, CompressionPipeline.Target target) {
        long start = TesseraSelfTest.ENABLED ? System.nanoTime() : 0L;
        ByteBuffer blocks = null;
        if (TesseraRuntime.isNativeActive() && rgba.isDirect()) {
            try {
                blocks = target == CompressionPipeline.Target.BC7
                        ? TesseraRuntime.backend().compressBc7(rgba, w, h, 0, true)
                        : TesseraRuntime.backend().compressBc1(rgba, w, h, 0, true);
            } catch (RuntimeException | UnsatisfiedLinkError e) {
                blocks = null;
            }
        }
        if (blocks == null) {
            blocks = encodeInJava(rgba, w, h, target);
        }
        if (TesseraSelfTest.ENABLED) {
            EncodeStats.addFast(System.nanoTime() - start);
        }
        return blocks;
    }

    /**
     * Self-test only: animation encoding time since the last {@link #reset}, on the
     * render thread (what a tick pays) and on the background thread (best-quality keyframes).
     */
    public static final class EncodeStats {
        public static long calls, nanos, maxNanos, found;
        /** Keyframes not in the cache yet, blended frames looked up, and those that were not in it. */
        public static long keyframeMisses, blendLookups, blendMisses;
        /** Smallest-level patches on the worker, how many needed a new encode, and the time it took. */
        private static long deepPatches, deepMisses, deepNanos;
        /** Everything animations cost the render thread: building frames, lookups, encodes, uploads. */
        public static long drawNanos, maxDrawNanos;
        /** Blends found by frame and progress, without building their pixels. */
        public static long foundByFrame;
        /** Compressed sub-image uploads (one per region and mip level drawn). */
        public static long uploads;
        /** Regions and levels drawn with the blocks they already held, so not uploaded. */
        public static long unchanged;
        /** Of those, copied from the GPU frame bank, and frames put in the bank (experimental). */
        public static long bankCopies, bankFills;
        private static long bestCalls, bestNanos;

        private EncodeStats() {
        }

        static void addFast(long used) {
            calls++;
            nanos += used;
            maxNanos = Math.max(maxNanos, used);
        }

        static void countBlend(boolean known) {
            blendLookups++;
            if (known) {
                found++;
                foundByFrame++;
            } else {
                blendMisses++;
            }
        }

        static void addDraw(long used) {
            drawNanos += used;
            maxDrawNanos = Math.max(maxDrawNanos, used);
        }

        static synchronized void addDeep(int patches, int encodes, long used) {
            deepPatches += patches;
            deepMisses += encodes;
            deepNanos += used;
        }

        public static synchronized long deepPatches() {
            return deepPatches;
        }

        public static synchronized long deepMisses() {
            return deepMisses;
        }

        public static synchronized long deepNanos() {
            return deepNanos;
        }

        static synchronized void addBest(long used) {
            bestCalls++;
            bestNanos += used;
        }

        public static synchronized long bestCalls() {
            return bestCalls;
        }

        public static synchronized long bestNanos() {
            return bestNanos;
        }

        public static synchronized void reset() {
            calls = nanos = maxNanos = found = 0;
            keyframeMisses = blendLookups = blendMisses = 0;
            deepPatches = deepMisses = deepNanos = 0;
            drawNanos = maxDrawNanos = 0;
            foundByFrame = 0;
            uploads = unchanged = bankCopies = bankFills = 0;
            bestCalls = bestNanos = 0;
        }
    }
}
