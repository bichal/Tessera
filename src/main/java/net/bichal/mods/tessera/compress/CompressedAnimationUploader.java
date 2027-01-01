package net.bichal.mods.tessera.compress;

import com.mojang.blaze3d.platform.NativeImage;
import net.bichal.mods.tessera.atlas.AtlasPolicy;
import net.bichal.mods.tessera.atlas.MipChainBuilder;
import net.bichal.mods.tessera.compat.GameSprites;
import net.bichal.mods.tessera.compat.GlTextures;
import net.bichal.mods.tessera.compat.Vulkan;
import net.bichal.mods.tessera.compress.AnimationFrames.FramePixels;
import net.bichal.mods.tessera.compress.AnimationFrames.PixelSource;
import net.bichal.mods.tessera.compress.CompressionPipeline.Target;
import net.bichal.mods.tessera.compress.backend.TesseraRuntime;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.selftest.TesseraSelfTest;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.IntStream;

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
 * <p>A tick can need over a hundred small encodes, so the render thread does as few as it can, with
 * {@link FrameEncoder#fast the fastest encoder}:
 * <ul>
 *   <li>Every frame is precoded: when the atlas is registered, each keyframe and each
 *       blended step of every animated sprite is encoded once in the background with the
 *       atlas's own encoder and quality ({@link AnimationPrecoder}). Steady-state cost is a
 *       lookup by which frame it is ({@link AnimationFrames#key}) and one small GPU upload per
 *       sprite and mip level; no pixel is read. A frame shown before the precode lands is
 *       encoded by the fast one meanwhile, and replaced.</li>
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
     * @param spritesByState 1.21.11+: the atlas's animation states and their sprites
     * @param bank           frames kept in VRAM and copied on the GPU (experimental, with
     *                       {@code gpuCompression}), or {@code null}
     * @param deep           the levels past alignedLevel
     * @param frames         encoded frames per sprite: blocks per mip level by {@link AnimationFrames#key}
     * @param shown          blocks each sprite's region holds now, per mip level
     * @param timelines      up to 1.21.10: the sequence of each interpolated sprite
     */
    private record AtlasState(int glId, Target target, int alignedLevel, DeepLevels deep, Map<Object, TextureAtlasSprite> spritesByState,
                              GpuFrameBank bank, Map<SpriteContents, Map<Long, ByteBuffer[]>> frames, Map<SpriteContents, ByteBuffer[]> shown,
                              Map<SpriteContents, AnimationReader.Timeline> timelines, AnimationPrecode precode,
                              DynamicSprites dynamic) {
    }

    /** Compressed atlases. */
    private static final Map<TextureAtlas, AtlasState> COMPRESSED_ATLASES = new IdentityHashMap<>();
    /** Atlas currently inside cycleAnimationFrames (up to 1.21.10), compressed or uncompressed. */
    private static TextureAtlas activeAtlas;
    /** Atlas currently inside cycleAnimationFrames (up to 1.21.10), or null when it is not compressed. */
    private static AtlasState active;
    /** Atlas bound for this tick's uploads (see {@link #prepareUploads}). */
    private static AtlasState prepared;
    /**
     * Atlas that was bound last by finished work or an upload, so that nothing binds it again. Only valid until the
     * uploads of an atlas or a tick's finished work are done: the game binds what it wants in between.
     */
    private static AtlasState drainBound;
    /**
     * Whether this tick's uploads have reset the pixel unpack state yet. Reset only before the first
     * {@code glCompressedTexSubImage2D}: frames copied from the GPU frame bank do not read it.
     */
    private static boolean unpackReset;

    private static ByteBuffer rgbaScratch = ByteBuffer.allocateDirect(16 * 16 * 4).order(ByteOrder.LITTLE_ENDIAN);

    private CompressedAnimationUploader() {
    }

    /** Keyframes still waiting for their best-quality re-encode (self-test). */
    public static int pendingUpgrades() {
        return AnimationWorker.encoding();
    }

    /** Animations of an atlas can be kept running once it is compressed. */
    public static boolean canAnimate(boolean hasAnimatedSprites) {
        return !hasAnimatedSprites || !GlTextures.GPU_ANIMATION || AnimationReader.AVAILABLE;
    }

    private static boolean wantsFramesInVram() {
        return Config.get(Config.GPU_COMPRESSION) || Config.get(Config.ANIMATION_FRAMES_IN_VRAM) || Config.get(Config.EVERYTHING_ON_GPU);
    }

    /** Whether frames of an atlas in {@code target} would be sent once and copied on the GPU from then on. */
    public static boolean keepsFramesInVram(Target target) {
        return wantsFramesInVram() && GpuFrameBank.possible(target);
    }

    /**
     * Called after a successful compressed upload of {@code atlas}.
     *
     * @param spritesByState 1.21.11+: {@link GameSprites#animatedSprites}
     */
    public static void register(TextureAtlas atlas, int glId, Target target, int maxUploadedLevel,
                                int alignedLevel, Map<Integer, MipChainBuilder.MipLevel> deepLevels,
                                Map<Object, TextureAtlasSprite> spritesByState) {
        GpuFrameBank bank = wantsFramesInVram() ? GpuFrameBank.create(atlas.location().toString(), target) : null;
        AtlasState state = new AtlasState(glId, target, alignedLevel, new DeepLevels(atlas, target, alignedLevel, maxUploadedLevel, deepLevels),
                spritesByState, bank, new IdentityHashMap<>(), new IdentityHashMap<>(), new IdentityHashMap<>(),
                new AnimationPrecode(), new DynamicSprites(atlas));
        drop(COMPRESSED_ATLASES.put(atlas, state));
        state.precode().start(atlas, target, alignedLevel, spritesByState, state.timelines(),
                result -> result.frames().forEach((owner, frames) -> addPrecoded(state, (SpriteContents) owner, frames)));
        if (GlTextures.GPU_ANIMATION) {
            // The compressed chain holds frame 0 of every animated sprite; show
            // the frame each animation is on now.
            drawFrames(atlas, true);
        }
    }

    /** The atlas player owns ordinary frames. Only direct image uploads need the CPU encoder here. */
    static void registerProcedural(TextureAtlas atlas, int glId, Target target, int last) {
        AtlasState state = new AtlasState(glId, target, last, new DeepLevels(atlas, target, last, last, Map.of()),
                Map.of(), null, new IdentityHashMap<>(), new IdentityHashMap<>(), new IdentityHashMap<>(),
                new AnimationPrecode(), new DynamicSprites(atlas));
        drop(COMPRESSED_ATLASES.put(atlas, state));
    }

    /**
     * Called when vanilla re-uploads the atlas as RGBA (reload): its state goes, and every frame encoded for
     * it. A precode still running finishes into the dropped state. Other atlases keep theirs.
     */
    public static void unregister(TextureAtlas atlas) {
        AtlasPlayer.stop(atlas);
        UncompressedAnimationBank.unregister(atlas);
        if (drop(COMPRESSED_ATLASES.remove(atlas))) {
            prepared = null;
            if (COMPRESSED_ATLASES.isEmpty()) {
                FrameEncoder.forget();
                DeepLevels.forget();
                UploadRelay.release();
            }
        }
        if (COMPRESSED_ATLASES.isEmpty() && UncompressedAnimationBank.none()) {
            AnimationPboRing.release(); // both write through it
        }
    }

    /** Once per client tick on the render thread: drains background results even when no compressed atlas is ticking. */
    public static void tick() {
        forgetBindings();
        AnimationWorker.applyFinished();
        drainBound = null; // nor is it kept for longer than it is in use
        if (activeAtlas != null || active != null) {
            dropAnimationCycle();
        }
    }

    /** Whether there was one. */
    private static boolean drop(AtlasState state) {
        if (state == null) {
            return false;
        }
        state.precode().dropped = true;
        if (state.bank() != null) {
            state.bank().release();
        }
        return true;
    }

    /**
     * Self-test: the RGBA copies of the smallest levels of {@code atlas} (levels past the aligned
     * ones), which the worker keeps patching; empty if it has none.
     */
    public static Map<Integer, MipChainBuilder.MipLevel> deepLevelCopies(TextureAtlas atlas) {
        AtlasState state = COMPRESSED_ATLASES.get(atlas);
        Map<Integer, MipChainBuilder.MipLevel> copies = new TreeMap<>();
        if (state != null) {
            for (int level = state.alignedLevel() + 1; level <= state.deep().last(); level++) {
                copies.put(level, state.deep().copy(level));
            }
        }
        return copies;
    }

    /** For F3: VRAM the frames of {@code everythingOnGpu} take. */
    public static long gpuAnimationBytes() {
        return GpuAnimations.totalBytes() + ShaderAnimations.movingBytes();
    }

    /** For F3: VRAM the frame banks take. */
    public static long frameBankBytes() {
        return ShelfPages.totalBytes();
    }

    /** Puts a sprite's precoded frames in the cache, over those encoded in software meanwhile (render thread). */
    private static void addPrecoded(AtlasState state, SpriteContents owner, Map<Long, ByteBuffer[]> frames) {
        Map<Long, ByteBuffer[]> cache = state.frames().putIfAbsent(owner, frames);
        if (cache == null) {
            return;
        }
        frames.forEach((key, precoded) -> cache.merge(key, precoded, (shown, best) -> {
            // A level that failed to encode, or that was not precoded, keeps what it has.
            ByteBuffer[] chain = Arrays.copyOf(shown, Math.max(shown.length, best.length));
            for (int level = 0; level < best.length; level++) {
                if (best[level] != null) {
                    chain[level] = best[level];
                }
            }
            return chain;
        }));
    }

    public static void beginAnimationCycle(TextureAtlas atlas) {
        AtlasPlayer.beginCycle(atlas);
        activeAtlas = atlas;
        active = COMPRESSED_ATLASES.get(atlas);
        prepared = null;
        if (active == null) {
            UncompressedAnimationBank.beginCycle(atlas);
        }
    }

    /** The end of a cycle that failed. */
    public static void dropAnimationCycle() {
        AtlasPlayer.dropCycle();
        UncompressedAnimationBank.endCycle();
        activeAtlas = null;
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

    /** Only consume an upload to a known sprite on the current compressed atlas. */
    public static boolean interceptDynamic(NativeImage image, int level, int x, int y, int w, int h) {
        AtlasState state = active;
        return state != null && state.dynamic().capture(image, level, x, y, w, h);
    }

    private static void drawDynamic(AtlasState state, TextureAtlasSprite sprite, int last) {
        SpriteContents owner = sprite.contents();
        NativeImage[] images = owner.byMipLevel;
        int x = sprite.getX();
        int y = sprite.getY();
        int width = owner.width();
        int height = owner.height();
        int end = Math.min(last, state.deep().last());
        prepareUploads(state);
        int first = AtlasStreaming.firstLevel(state.glId());
        for (int level = first; level <= Math.min(end, state.alignedLevel()); level++) {
            int w = width >> level;
            int h = height >> level;
            ByteBuffer rgba = frameRgba((m, u, v) -> GameSprites.abgr(images[m], u, v), level, w, h);
            // Procedural frames change in place. Do not cache them by frame number or fill the VRAM bank.
            ByteBuffer blocks = FrameEncoder.fast(rgba, w, h, state.target());
            if (blocks != null) {
                send(state, level, x >> level, y >> level, w, h, blocks);
            }
        }
        if (end > state.alignedLevel()) {
            // Snapshot now: by the time the worker patches shared blocks the ticker may have drawn again.
            var pixels = AnimationFrames.Images.copy(images, state.alignedLevel() + 1, end);
            state.deep().changed(new DeepLevels.Frame(owner, ignored -> pixels::abgr, x, y, width, height, end));
        }
    }

    public static void endAnimationCycle() {
        AtlasPlayer.endCycle();
        if (active != null) {
            if (!active.precode().held.isEmpty()) {
                prepareUploads(active); // in case nothing else is drawn after the precode ends
            }
            active.dynamic().drain((sprite, last) -> drawDynamic(active, sprite, last));
            flushDeep(active);
        } else {
            UncompressedAnimationBank.endCycle();
        }
        activeAtlas = null;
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
        forgetBindings();
        AnimationWorker.applyFinished();
        prepared = state;
        AnimationPrecode precode = state.precode();
        if (!precode.running && !precode.held.isEmpty()) {
            List<Runnable> frames = List.copyOf(precode.held.values());
            precode.held.clear();
            frames.forEach(Runnable::run);
        }
    }

    /** The game may have bound another texture and set how pixels are read since the last upload. */
    private static void forgetBindings() {
        drainBound = null;
        unpackReset = false;
    }

    /** Binds the atlas, unless the work being drained already did. */
    private static void bindForUploads(AtlasState state) {
        if (drainBound != state) {
            if (!Vulkan.active()) {
                GlTextures.bindTexture(state.glId());
            }
            drainBound = state;
        }
    }

    /** Resets the pixel unpack state once per tick, before the first upload that sends blocks from the CPU. */
    static void resetUnpackOnce() {
        if (!unpackReset) {
            GlTextures.resetUnpackState();
            unpackReset = true;
        }
    }

    /**
     * Writes cached blocks over a region of the bound atlas: copied from the GPU frame bank when the
     * atlas has one, otherwise uploaded (a duplicate: cached buffers are shared and never moved).
     */
    private static void uploadBlocks(AtlasState state, int level, int x, int y, int w, int h, ByteBuffer blocks) {
        if (level < AtlasStreaming.firstLevel(state.glId())) {
            return; // not there: streaming is for what does not move
        }
        if (TesseraSelfTest.ENABLED) {
            AnimationStats.uploads++;
        }
        if (state.bank() != null && state.bank().copy(state.glId(), level, x, y, w, h, blocks)) {
            return;
        }
        send(state, level, x, y, w, h, blocks);
    }

    private static void send(AtlasState state, int level, int x, int y, int w, int h, ByteBuffer blocks) {
        if (Vulkan.active()) {
            VulkanTextures.write(state.glId(), level, x, y, w, h, blocks);
            return;
        }
        bindForUploads(state);
        resetUnpackOnce();
        if (((x | y | w | h) & 3) == 0 && AtlasPolicy.integratedIntel() && GpuFrameBank.possible(state.target())
                && UploadRelay.send(state.glId(), state.target().glFormat(), state.target().bytesPerBlock(), level, x, y, w, h, blocks)) {
            return;
        }
        AnimationPboRing.uploadBlocks(level, x, y, w, h, state.target().glFormat(), blocks);
    }

    /** Has the smallest levels follow the frames that have been shown, and uploads them when that is done. */
    private static void flushDeep(AtlasState state) {
        state.deep().flush(patches -> {
            if (!COMPRESSED_ATLASES.containsValue(state)) {
                return; // reloaded meanwhile
            }
            // Runs while the render thread prepares some atlas's uploads, before it binds that atlas.
            bindForUploads(state);
            for (DeepLevels.Patch patch : patches) {
                if (patch.level() < AtlasStreaming.firstLevel(state.glId())) {
                    continue;
                }
                if (TesseraSelfTest.ENABLED) {
                    AnimationStats.uploads++;
                }
                // Not through the frame bank: these change with every send.
                send(state, patch.level(), patch.x(), patch.y(), patch.width(), patch.height(), patch.blocks());
            }
        });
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
    public static int[] animatedRects(Collection<TextureAtlasSprite> sprites) {
        return sprites.stream()
                .filter(sprite -> GameSprites.isAnimated(sprite.contents())
                        || DynamicSprites.procedural(sprite.contents()))
                .flatMapToInt(sprite -> {
                    int padding = GameSprites.padding(sprite);
                    return IntStream.of(sprite.getX(), sprite.getY(),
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
            return UncompressedAnimationBank.upload(activeAtlas, contents, x, y, frameX, frameY, images);
        }
        long drawStart = TesseraSelfTest.ENABLED ? System.nanoTime() : 0L;
        int w = contents.width();
        int h = contents.height();
        // Any other images are not the sprite's own (a blend made by the game or by another mod): by content.
        boolean own = images == contents.byMipLevel;
        AnimationReader.Frame frame = AnimationFrames.still(frameX / w, frameY / h);
        Runnable write = () -> writeFrame(state, contents, own ? AnimationFrames.key(frame) : UNKEYED, own, x, y, w, h,
                images.length - 1,
                AnimationFrames.pixels((level, px, py) -> GameSprites.abgr(images[level], px, py), w, h, 0, frame),
                source -> AnimationFrames.pixels(source, w, h, 0, frame));
        prepareUploads(state); // applies a finished precode
        if (own && state.precode().running) {
            state.precode().held.put(AnimationFrames.place(x, y), write);
        } else {
            write.run();
        }
        if (TesseraSelfTest.ENABLED) {
            AnimationStats.addDraw(System.nanoTime() - drawStart);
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
        if (state == null) {
            return UncompressedAnimationBank.uploadBlend(activeAtlas, contents, index, subFrame, x, y);
        }
        AnimationReader.Timeline timeline = state.timelines().get(contents);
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
                images.length - 1, AnimationFrames.pixels((level, px, py) -> GameSprites.abgr(images[level], px, py),
                        contents.width(), contents.height(), 0, frame), null);
        if (TesseraSelfTest.ENABLED) {
            AnimationStats.addDraw(System.nanoTime() - drawStart);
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
        AnimationPrecode precode = state.precode();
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
            int padding = GameSprites.padding(sprite);
            // The smallest levels show the frame itself. Interpolated sprites never draw a pure keyframe
            // here: theirs follow the start of each frame (progress 0) instead.
            AnimationReader.Frame start = AnimationFrames.still(frame.column(), frame.row());
            writeFrame(state, contents, AnimationFrames.key(frame), !frame.interpolated() || frame.progress() == 0.0,
                    sprite.getX(), sprite.getY(), w + 2 * padding, h + 2 * padding, images.length - 1,
                    AnimationFrames.pixels((level, px, py) -> GameSprites.abgr(images[level], px, py), w, h, padding, frame),
                    source -> AnimationFrames.pixels(source, w, h, padding, start));
        }
        flushDeep(state);
        prepared = null;
        if (TesseraSelfTest.ENABLED) {
            AnimationStats.addDraw(System.nanoTime() - drawStart);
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
                                   Function<PixelSource, FramePixels> deepFrame) {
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
            AnimationStats.countBlend(cached != null);
        }
        int levels = Math.min(state.deep().last(), frameLevels);
        ByteBuffer[] encoded = cached != null ? cached : new ByteBuffer[levels + 1];
        ByteBuffer[] shown = state.shown().computeIfAbsent(owner, c -> new ByteBuffer[AnimationFrames.MAX_LEVELS]);
        // A new frame: its pixels per level, for the best-quality re-encode.
        FrameEncoder.Level[] inputs = cacheable && cached == null && TesseraRuntime.isNativeActive()
                ? new FrameEncoder.Level[levels + 1] : null;

        for (int level = 0; level <= levels; level++) {
            int w = width >> level;
            int h = height >> level;
            if (w < 1 || h < 1) {
                break; // same guard as vanilla's upload
            }
            if (level > state.alignedLevel()) {
                if (updateDeep) {
                    state.deep().changed(new DeepLevels.Frame(owner, deepFrame, x, y, width, height, frameLevels));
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
                    blocks = FrameEncoder.byContent(rgba, w, h, state.target());
                } else {
                    if (inputs != null) {
                        inputs[level] = new FrameEncoder.Level(FrameEncoder.copyOf(rgba), w, h);
                    }
                    if (TesseraSelfTest.ENABLED && !blend) {
                        AnimationStats.keyframeMisses++;
                    }
                    blocks = FrameEncoder.fast(rgba, w, h, state.target());
                    encoded[level] = blocks;
                }
            }
            if (shown[level] == blocks) {
                // Cached buffers are never changed, so the region already holds these blocks.
                if (TesseraSelfTest.ENABLED) {
                    AnimationStats.unchanged++;
                }
                continue;
            }
            uploadBlocks(state, level, x >> level, y >> level, w, h, blocks);
            shown[level] = blocks;
        }
        if (cacheable && cached == null) {
            spriteCache.put(key, encoded);
            if (inputs != null) {
                Map<Long, ByteBuffer[]> cache = spriteCache;
                FrameEncoder.bestLater(state.target(), inputs, encoded, best -> cache.replace(key, encoded, best)); // unless it was precoded meanwhile
            }
        }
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
}
