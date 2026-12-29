package net.bichal.mods.tessera.compress;

import com.mojang.blaze3d.platform.NativeImage;
import net.bichal.mods.tessera.compat.GameSprites;
import net.bichal.mods.tessera.compat.GlTextures;
import net.bichal.mods.tessera.compat.ModCompat;
import net.bichal.mods.tessera.compat.Vulkan;
import net.bichal.mods.tessera.compress.gpu.GpuCapabilities;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.selftest.TesseraSelfTest;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.system.MemoryUtil;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Accelerates animated sprites on uncompressed RGBA8 atlases (up to 1.21.10, when an atlas is left RGBA8888 —
 * e.g. {@code compressAnimatedAtlases = false}, {@code particles.png}, {@code gui.png}, or non-4x4-aligned mod
 * atlases — and Kerria is not installed).
 *
 * <p>Covers both non-interpolated AND interpolated sprites:
 * <ul>
 *   <li>On OpenGL 4.3 / {@code GL_ARB_copy_image}, packs uploaded keyframes and blended RGBA8 steps into
 *       {@link ShelfPages} and replays every repeat with a single GPU-to-GPU {@code glCopyImageSubData}
 *       (skipping both vanilla's CPU pixel blending and CPU-to-GPU uploads on steady-state ticks).</li>
 *   <li>When {@code glCopyImageSubData} is unavailable (e.g. macOS / GL 3.2–4.2) or VRAM pages are full, blends
 *       directly from native pixel memory and uploads via {@link AnimationPboRing}.</li>
 * </ul>
 *
 * <p>Render thread only. Any GL error disables the bank cleanly so vanilla's own upload runs uninterrupted.
 */
final class UncompressedAnimationBank {

    private static final int LEAST_PAGE_SIZE = 128;

    private static final Map<TextureAtlas, AtlasBank> BANKS = new IdentityHashMap<>();

    private static ByteBuffer scratch;
    private static int scratchBytes;
    private static boolean boundThisCycle;
    private static boolean unpackResetThisCycle;
    private static TextureAtlas cycleAtlas;
    private static int cycleAtlasId;

    private UncompressedAnimationBank() {
    }

    static void beginCycle(TextureAtlas atlas) {
        cycleAtlas = atlas;
        cycleAtlasId = 0;
        boundThisCycle = false;
        unpackResetThisCycle = false;
    }

    static void endCycle() {
        cycleAtlas = null;
        cycleAtlasId = 0;
        boundThisCycle = false;
        unpackResetThisCycle = false;
    }

    static void unregister(TextureAtlas atlas) {
        AtlasBank bank = BANKS.remove(atlas);
        if (bank != null) {
            bank.release();
        }
        if (BANKS.isEmpty() && scratch != null) {
            MemoryUtil.memFree(scratch);
            scratch = null;
            scratchBytes = 0;
        }
    }

    /** Whether no atlas has one. */
    static boolean none() {
        return BANKS.isEmpty();
    }

    private static boolean active() {
        return !GlTextures.GPU_ANIMATION && !Vulkan.active() && !ModCompat.isKerriaLoaded()
                && !GpuCapabilities.softwareRenderer() && Config.get(Config.ANIMATION_FRAMES_IN_VRAM);
    }

    private static AtlasBank bankOf(TextureAtlas atlas) {
        AtlasBank bank = BANKS.get(atlas);
        if (bank == null) {
            bank = new AtlasBank(atlas.location().toString(), pageSize(atlas));
            BANKS.put(atlas, bank);
        }
        return bank;
    }

    /** Side of a page with room for all that the animations of an atlas show: 16 MB are too many for the few of the particles. */
    private static int pageSize(TextureAtlas atlas) {
        long texels = 0;
        int side = LEAST_PAGE_SIZE;
        for (TextureAtlasSprite sprite : GameSprites.textures(atlas)) {
            SpriteContents contents = sprite.contents();
            if (!GameSprites.isAnimated(contents)) {
                continue;
            }
            AnimationReader.Timeline timeline = AnimationReader.legacyTimeline(contents);
            long shown = timeline != null && timeline.interpolated() ? Arrays.stream(timeline.times()).asLongStream().sum()
                    : GameSprites.uniqueFrames(contents).length;
            texels += shown * contents.width() * contents.height();
            side = Math.max(side, Math.max(contents.width(), contents.height()));
        }
        return pageSize(texels, side, Math.min(ShelfPages.MOST_SIDE, GpuCapabilities.maxTextureSize()));
    }

    /**
     * A power of two, up to {@code most}.
     *
     * @param texels at the first mip level; the others take a third more, and the shelves leave gaps
     * @param side   of the largest sprite
     */
    static int pageSize(long texels, int side, int most) {
        int size = LEAST_PAGE_SIZE;
        while (size < most && (size < side || (long) size * size < texels * 3 / 2)) {
            size *= 2;
        }
        return Math.min(size, most);
    }

    private static int atlasId(TextureAtlas atlas) {
        if (cycleAtlas == atlas && cycleAtlasId != 0) {
            return cycleAtlasId;
        }
        int id = GlTextures.glId(atlas);
        if (cycleAtlas == atlas) {
            cycleAtlasId = id;
        }
        return id;
    }

    private static void ensureBoundAndUnpack(int atlasId) {
        if (!boundThisCycle) {
            GlTextures.bindTexture(atlasId);
            boundThisCycle = true;
        }
        resetUnpackOnce();
    }

    private static void resetUnpackOnce() {
        if (!unpackResetThisCycle) {
            GlTextures.resetUnpackState();
            unpackResetThisCycle = true;
        }
    }

    private static ByteBuffer scratch(int need) {
        if (scratchBytes < need) {
            if (scratch != null) {
                MemoryUtil.memFree(scratch);
            }
            int alloc = Math.max(need, 64 * 64 * 4);
            scratch = MemoryUtil.memAlloc(alloc);
            scratchBytes = alloc;
        }
        return scratch;
    }

    /**
     * Accelerates {@code SpriteContents.upload} on an uncompressed RGBA8 atlas.
     *
     * @return {@code true} if handled (cancel vanilla), {@code false} to let vanilla run
     */
    static boolean upload(TextureAtlas atlas, SpriteContents contents, int x, int y, int frameX, int frameY, NativeImage[] images) {
        if (atlas == null || !active() || images == null || images.length == 0) {
            return false;
        }
        int atlasId = atlasId(atlas);
        if (atlasId <= 0) {
            return false;
        }
        int w = contents.width(), h = contents.height();
        if (w <= 0 || h <= 0) {
            return false;
        }
        boolean own = images == contents.byMipLevel;
        AtlasBank bank = bankOf(atlas);
        long frameKey = own ? (((long) (frameX / w) << 32) | ((frameY / h) & 0xFFFFFFFFL)) : -1L;
        if (own && bank.show(contents, frameKey, images.length, atlasId, x, y)) {
            return true;
        }

        // Verify all mip images expose raw RGBA pointers before cancelling vanilla.
        for (int level = 0; level < images.length; level++) {
            NativeImage img = images[level];
            if (img == null || GameSprites.texels(img) == 0L) {
                return false;
            }
            int lw = Math.max(1, w >> level), lh = Math.max(1, h >> level);
            int fx = frameX >> level, fy = frameY >> level;
            if (fx < 0 || fy < 0 || fx + lw > img.getWidth() || fy + lh > img.getHeight()) {
                return false;
            }
        }

        bank.draw(contents, own ? frameKey : null, images.length, atlasId, x, y,
                (level, lw, lh) -> packRows(GameSprites.texels(images[level]), images[level].getWidth(), frameX >> level, frameY >> level, lw, lh));
        return true;
    }

    /**
     * Accelerates {@code InterpolationData.uploadInterpolatedFrame} on an uncompressed RGBA8 atlas.
     * Caches blended frames in VRAM so steady-state ticks skip BOTH CPU pixel blending and CPU-to-GPU upload!
     */
    static boolean uploadBlend(TextureAtlas atlas, SpriteContents contents, int index, int subFrame, int x, int y) {
        if (atlas == null || !active()) {
            return false;
        }
        int atlasId = atlasId(atlas);
        if (atlasId <= 0) {
            return false;
        }
        AtlasBank bank = bankOf(atlas);
        AnimationReader.Timeline timeline = bank.timelineOf(contents);
        if (timeline == null || index < 0 || index >= timeline.indices().length) {
            return false;
        }
        if (!AnimationFrames.drawsBlend(timeline, index, subFrame)) {
            return true;
        }
        NativeImage[] images = contents.byMipLevel;
        if (images == null || images.length == 0) {
            return false;
        }
        int w = contents.width(), h = contents.height();
        AnimationReader.Frame frame = AnimationFrames.blendAt(timeline, index, subFrame, Integer.MAX_VALUE);
        long key = AnimationFrames.key(frame);

        if (bank.show(contents, key, images.length, atlasId, x, y)) {
            return true;
        }

        // Validate every mip level before cancelling vanilla.
        for (int level = 0; level < images.length; level++) {
            NativeImage img = images[level];
            if (img == null || GameSprites.texels(img) == 0L) {
                return false;
            }
            int lw = Math.max(1, w >> level), lh = Math.max(1, h >> level);
            int ax = frame.column() * lw, ay = frame.row() * lh;
            int bx = frame.nextColumn() * lw, by = frame.nextRow() * lh;
            if (ax < 0 || ay < 0 || bx < 0 || by < 0
                    || ax + lw > img.getWidth() || ay + lh > img.getHeight()
                    || bx + lw > img.getWidth() || by + lh > img.getHeight()) {
                return false;
            }
        }

        bank.draw(contents, key, images.length, atlasId, x, y,
                (level, lw, lh) -> blendRows(GameSprites.texels(images[level]), images[level].getWidth(), frame.column() * lw, frame.row() * lh,
                        frame.nextColumn() * lw, frame.nextRow() * lh, lw, lh, frame.progress()));
        return true;
    }

    /** Copies a (lw x lh) sub-rectangle from a strided RGBA8 image into tight scratch memory (or returns direct ptr if tight). */
    private static long packRows(long srcBase, int srcStride, int fx, int fy, int lw, int lh) {
        if (fx == 0 && lw == srcStride) {
            return srcBase + 4L * (long) fy * srcStride;
        }
        int rowBytes = lw * 4;
        ByteBuffer dst = scratch(rowBytes * lh);
        long dstAddr = MemoryUtil.memAddress(dst);
        long srcRowStride = 4L * srcStride;
        long src = srcBase + 4L * ((long) fy * srcStride + fx);
        for (int y = 0; y < lh; y++) {
            MemoryUtil.memCopy(src + y * srcRowStride, dstAddr + (long) y * rowBytes, rowBytes);
        }
        return dstAddr;
    }

    /** Two frames mixed as the game does, in scratch memory. */
    private static long blendRows(long srcBase, int stride, int ax, int ay, int bx, int by, int lw, int lh, double weight) {
        long dstAddr = MemoryUtil.memAddress(scratch(lw * lh * 4)), out = dstAddr;
        for (int y = 0; y < lh; y++) {
            long current = srcBase + 4L * ((long) (ay + y) * stride + ax);
            long next = srcBase + 4L * ((long) (by + y) * stride + bx);
            for (int x = 0; x < lw; x++, current += 4L, next += 4L, out += 4L) {
                MemoryUtil.memPutInt(out, AnimationFrames.blend(AnimationFrames.BLEND, MemoryUtil.memGetInt(current),
                        MemoryUtil.memGetInt(next), weight));
            }
        }
        return dstAddr;
    }

    private static void uploadDirect(int atlasId, int level, int x, int y, int lw, int lh, long srcAddr) {
        ensureBoundAndUnpack(atlasId);
        AnimationPboRing.uploadTexels(level, x, y, lw, lh, srcAddr);
        if (TesseraSelfTest.ENABLED) {
            AnimationStats.uploads++;
        }
    }

    /** The texels of a level of a frame, row after row, until the next call. */
    @FunctionalInterface
    private interface Texels {
        long of(int level, int width, int height);
    }

    /** A frame in the bank, and where each of its levels is. */
    private record Kept(SpriteContents sprite, long key, long[] places) {
    }

    private static final class AtlasBank {
        private final ShelfPages<Kept> pages;
        private final Map<SpriteContents, Map<Long, Kept>> kept = new IdentityHashMap<>();
        private final Map<SpriteContents, Long> shown = new IdentityHashMap<>();
        /** Null for those that are not blended. */
        private final Map<SpriteContents, AnimationReader.Timeline> timelines = new IdentityHashMap<>();

        AtlasBank(String atlasName, int pageSize) {
            this.pages = new ShelfPages<>(atlasName, pageSize, 4L * pageSize * pageSize, (atlasId, texture) -> {
                // In the atlas's own format: the game asks for GL_RGBA, and Mesa does not copy between that and GL_RGBA8.
                GlTextures.bindTexture(atlasId);
                int format = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT);
                GlTextures.bindTexture(texture);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, 0); // whole, or nothing is copied from it
                GL11.nglTexImage2D(GL11.GL_TEXTURE_2D, 0, format, pageSize, pageSize, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 0L);
            }, this::forget);
        }

        AnimationReader.Timeline timelineOf(SpriteContents contents) {
            AnimationReader.Timeline timeline = timelines.get(contents);
            if (timeline == null && !timelines.containsKey(contents)) {
                timeline = AnimationReader.legacyTimeline(contents);
                timelines.put(contents, timeline = timeline != null && timeline.interpolated() ? timeline : null);
            }
            return timeline;
        }

        private void forget(Kept frame) {
            Map<Long, Kept> frames = kept.get(frame.sprite);
            if (frames != null) {
                frames.remove(frame.key, frame); // unless it was put in once more since
            }
        }

        /** Has a frame in the atlas that is there already, or that a copy on the GPU puts there: nothing is mixed or sent. */
        boolean show(SpriteContents sprite, long key, int levels, int atlasId, int x, int y) {
            Long before = shown.get(sprite);
            if (before != null && before == key) {
                return true;
            }
            Map<Long, Kept> frames = kept.get(sprite);
            Kept frame = frames == null ? null : frames.get(key);
            if (frame == null || frame.places.length != levels) {
                return false;
            }
            for (int level = 0; level < levels; level++) {
                if (!pages.copy(frame.places[level], atlasId, level, x >> level, y >> level,
                        Math.max(1, sprite.width() >> level), Math.max(1, sprite.height() >> level))) {
                    return false;
                }
            }
            shown.put(sprite, key);
            return true;
        }

        /**
         * Draws a frame from its texels, and keeps it.
         *
         * @param key null for one that is not to be found again
         */
        void draw(SpriteContents sprite, Long key, int levels, int atlasId, int x, int y, Texels texels) {
            long[] places = key != null && !pages.off() ? new long[levels] : null;
            int evictions = pages.evictions();
            for (int level = 0; level < levels; level++) {
                int w = Math.max(1, sprite.width() >> level), h = Math.max(1, sprite.height() >> level);
                long from = texels.of(level, w, h);
                if (places != null) {
                    places[level] = fill(atlasId, w, h, from);
                    if (places[level] != ShelfPages.NOWHERE && pages.copy(places[level], atlasId, level, x >> level, y >> level, w, h)) {
                        continue;
                    }
                    places = null;
                }
                uploadDirect(atlasId, level, x >> level, y >> level, w, h, from);
            }
            if (places != null && evictions == pages.evictions()) { // else the page of an earlier level may be another frame's by now
                Kept frame = new Kept(sprite, key, places);
                kept.computeIfAbsent(sprite, ignored -> new HashMap<>()).put(key, frame);
                for (long place : places) {
                    pages.belongs(place, frame);
                }
            }
            if (key != null) {
                shown.put(sprite, key);
            } else {
                shown.remove(sprite);
            }
        }

        private long fill(int atlasId, int w, int h, long texels) {
            long place = pages.fill(atlasId, w, h, (x, y) -> {
                resetUnpackOnce();
                AnimationPboRing.uploadTexels(0, x, y, w, h, texels);
            });
            boundThisCycle |= place != ShelfPages.NOWHERE; // the atlas is, after it
            return place;
        }

        void release() {
            pages.release();
        }
    }
}
