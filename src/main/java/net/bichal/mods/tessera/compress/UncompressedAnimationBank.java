package net.bichal.mods.tessera.compress;

import com.mojang.blaze3d.platform.NativeImage;
import net.bichal.mods.tessera.compat.GameSprites;
import net.bichal.mods.tessera.compat.GlTextures;
import net.bichal.mods.tessera.compat.ModCompat;
import net.bichal.mods.tessera.compat.Vulkan;
import net.bichal.mods.tessera.compress.gpu.GpuCapabilities;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.selftest.TesseraSelfTest;
import net.bichal.mods.tessera.vram.VramBudgetEngine;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL43C;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Accelerates animated sprites on uncompressed RGBA8 atlases (up to 1.21.10, when an atlas is left RGBA8888 —
 * e.g. {@code compressAnimatedAtlases = false}, {@code particles.png}, {@code gui.png}, or non-4x4-aligned mod
 * atlases — and Kerria is not installed).
 *
 * <p>Covers both non-interpolated AND interpolated sprites:
 * <ul>
 *   <li>On OpenGL 4.3 / {@code GL_ARB_copy_image}, packs uploaded keyframes and blended RGBA8 steps into shared
 *       {@code GL_RGBA8} VRAM pages and replays every repeat with a single GPU-to-GPU {@code glCopyImageSubData}
 *       (skipping both vanilla's CPU pixel blending and CPU-to-GPU uploads on steady-state ticks).</li>
 *   <li>When {@code glCopyImageSubData} is unavailable (e.g. macOS / GL 3.2–4.2) or VRAM pages are full, blends
 *       directly from native pixel memory and uploads via {@link AnimationPboRing}.</li>
 * </ul>
 *
 * <p>Render thread only. Any GL error disables the bank cleanly so vanilla's own upload runs uninterrupted.
 */
final class UncompressedAnimationBank {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/RgbaFrameBank");

    private static final int LEAST_PAGE_SIZE = 128, MOST_PAGE_SIZE = 2048;
    private static final long MIN_LIMIT_BYTES = 64L << 20;
    private static final int MAX_EVICTIONS = 8;

    private static final Map<TextureAtlas, AtlasBank> BANKS = new IdentityHashMap<>();
    private static long totalBytes;

    private static ByteBuffer scratch;
    private static int scratchBytes;
    private static boolean boundThisCycle;
    private static boolean unpackResetThisCycle;
    private static TextureAtlas cycleAtlas;
    private static int cycleAtlasId;

    private UncompressedAnimationBank() {
    }

    static long totalBytes() {
        return totalBytes;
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
        return pageSize(texels, side, Math.min(MOST_PAGE_SIZE, GpuCapabilities.maxTextureSize()));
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

        // Skip redundant upload if this exact keyframe is already showing on the atlas.
        if (own) {
            Long prev = bank.shown.get(contents);
            if (prev != null && prev == frameKey) {
                return true;
            }
        }

        // Fast path: cached GPU-to-GPU copy across every mip level.
        if (own && bank.copyEnabled) {
            long[] slots = bank.lookupSlots(contents, frameKey, images.length);
            if (slots != null && bank.copyLevels(slots, atlasId, x, y, w, h)) {
                bank.shown.put(contents, frameKey);
                return true;
            }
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

        long[] newSlots = own && bank.copyEnabled ? new long[images.length] : null;
        boolean allCached = newSlots != null;
        int evictions = bank.evictions;
        for (int level = 0; level < images.length; level++) {
            NativeImage img = images[level];
            int lw = Math.max(1, w >> level), lh = Math.max(1, h >> level);
            int fx = frameX >> level, fy = frameY >> level;
            long srcBase = GameSprites.texels(img);
            int srcStride = img.getWidth();
            long tightAddr = packRows(srcBase, srcStride, fx, fy, lw, lh);
            int bytes = lw * lh * 4;
            if (allCached) {
                long slot = bank.fill(atlasId, lw, lh, tightAddr, bytes);
                if (slot != 0L && bank.copySlot(slot, atlasId, level, x >> level, y >> level, lw, lh)) {
                    newSlots[level] = slot;
                    continue;
                }
                allCached = false;
            }
            uploadDirect(atlasId, level, x >> level, y >> level, lw, lh, tightAddr, bytes);
        }
        if (allCached && evictions == bank.evictions) { // else the page of an earlier level may be another frame's by now
            bank.putSlots(contents, frameKey, newSlots);
        }
        if (own) {
            bank.shown.put(contents, frameKey);
        } else {
            bank.shown.remove(contents);
        }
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

        Long prev = bank.shown.get(contents);
        if (prev != null && prev == key) {
            return true;
        }

        // Steady-state hit: ZERO CPU blending and ZERO CPU-to-GPU upload!
        if (bank.copyEnabled) {
            long[] slots = bank.lookupSlots(contents, key, images.length);
            if (slots != null && bank.copyLevels(slots, atlasId, x, y, w, h)) {
                bank.shown.put(contents, key);
                return true;
            }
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

        long[] newSlots = bank.copyEnabled ? new long[images.length] : null;
        boolean allCached = newSlots != null;
        int evictions = bank.evictions;
        double progress = frame.progress();
        for (int level = 0; level < images.length; level++) {
            NativeImage img = images[level];
            int lw = Math.max(1, w >> level), lh = Math.max(1, h >> level);
            long srcBase = GameSprites.texels(img);
            int stride = img.getWidth();
            long blendedAddr = blendRows(srcBase, stride, frame.column() * lw, frame.row() * lh,
                    frame.nextColumn() * lw, frame.nextRow() * lh, lw, lh, progress);
            int bytes = lw * lh * 4;
            if (allCached) {
                long slot = bank.fill(atlasId, lw, lh, blendedAddr, bytes);
                if (slot != 0L && bank.copySlot(slot, atlasId, level, x >> level, y >> level, lw, lh)) {
                    newSlots[level] = slot;
                    continue;
                }
                allCached = false;
            }
            uploadDirect(atlasId, level, x >> level, y >> level, lw, lh, blendedAddr, bytes);
        }
        if (allCached && evictions == bank.evictions) { // as above
            bank.putSlots(contents, key, newSlots);
        }
        bank.shown.put(contents, key);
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

    /** Fast native-memory RGBA8 blend matching vanilla's MIX_DOUBLE (<=1.21.1) or LERP_FLOAT (1.21.2-1.21.10). */
    private static long blendRows(long srcBase, int stride, int ax, int ay, int bx, int by, int lw, int lh, double weight) {
        ByteBuffer dst = scratch(lw * lh * 4);
        long dstAddr = MemoryUtil.memAddress(dst);
        long rowStride = 4L * stride;
        long baseA = srcBase + 4L * ((long) ay * stride + ax);
        long baseB = srcBase + 4L * ((long) by * stride + bx);
        boolean lerpFloat = AnimationFrames.BLEND == AnimationFrames.Blend.LERP_FLOAT;
        float wf = (float) weight;
        double d = 1.0 - weight;
        double invD = 1.0 - d;
        long out = dstAddr;
        for (int y = 0; y < lh; y++) {
            long ra = baseA + y * rowStride;
            long rb = baseB + y * rowStride;
            for (int x = 0; x < lw; x++, ra += 4L, rb += 4L, out += 4L) {
                int pa = MemoryUtil.memGetInt(ra);
                int pb = MemoryUtil.memGetInt(rb);
                if (pa == pb) {
                    MemoryUtil.memPutInt(out, pa);
                    continue;
                }
                int res;
                if (lerpFloat) {
                    int r = (pa & 0xFF) + (int) Math.floor(wf * ((pb & 0xFF) - (pa & 0xFF)));
                    int g = ((pa >>> 8) & 0xFF) + (int) Math.floor(wf * (((pb >>> 8) & 0xFF) - ((pa >>> 8) & 0xFF)));
                    int b = ((pa >>> 16) & 0xFF) + (int) Math.floor(wf * (((pb >>> 16) & 0xFF) - ((pa >>> 16) & 0xFF)));
                    int a = ((pa >>> 24) & 0xFF) + (int) Math.floor(wf * (((pb >>> 24) & 0xFF) - ((pa >>> 24) & 0xFF)));
                    res = (r & 0xFF) | ((g & 0xFF) << 8) | ((b & 0xFF) << 16) | ((a & 0xFF) << 24);
                } else {
                    int r = (int) (d * (pa & 0xFF) + invD * (pb & 0xFF));
                    int g = (int) (d * ((pa >>> 8) & 0xFF) + invD * ((pb >>> 8) & 0xFF));
                    int b = (int) (d * ((pa >>> 16) & 0xFF) + invD * ((pb >>> 16) & 0xFF));
                    res = (pa & 0xFF000000) | (r & 0xFF) | ((g & 0xFF) << 8) | ((b & 0xFF) << 16);
                }
                MemoryUtil.memPutInt(out, res);
            }
        }
        return dstAddr;
    }

    private static void uploadDirect(int atlasId, int level, int x, int y, int lw, int lh, long srcAddr, int bytes) {
        ensureBoundAndUnpack(atlasId);
        if (!AnimationPboRing.uploadRgba(level, x, y, lw, lh, srcAddr, bytes)) {
            GL11.nglTexSubImage2D(GL11.GL_TEXTURE_2D, level, x, y, lw, lh, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, srcAddr);
        }
        if (TesseraSelfTest.ENABLED) {
            AnimationStats.uploads++;
        }
    }

    private static final class AtlasBank {
        private final String atlasName;
        private final int pageSize;
        private final long pageBytes;
        private final long maxBytes;
        private final boolean copyEnabled;
        private final List<Integer> pages = new ArrayList<>();
        private final List<List<SlotKey>> pageEntries = new ArrayList<>();
        private final List<int[]> shelves = new ArrayList<>();
        private final Map<SpriteContents, Map<Long, long[]>> slots = new IdentityHashMap<>();
        private final Map<SpriteContents, Long> shown = new IdentityHashMap<>();
        private final Map<SpriteContents, AnimationReader.Timeline> timelines = new IdentityHashMap<>();
        private final Map<SpriteContents, Boolean> timelineChecked = new IdentityHashMap<>();
        private int page = -1;
        private int top;
        private int evictions;
        private boolean bankDisabled;
        private boolean probedCopy;

        private record SlotKey(SpriteContents sprite, long key) {
        }

        AtlasBank(String atlasName, int pageSize) {
            this.atlasName = atlasName;
            this.pageSize = pageSize;
            this.pageBytes = 4L * pageSize * pageSize;
            this.maxBytes = Math.max(MIN_LIMIT_BYTES, 2L * Config.get(Config.ANIMATION_MEMORY_MB) << 20);
            this.copyEnabled = GpuCapabilities.supportsCopyImage();
        }

        AnimationReader.Timeline timelineOf(SpriteContents contents) {
            if (!timelineChecked.containsKey(contents)) {
                timelineChecked.put(contents, Boolean.TRUE);
                AnimationReader.Timeline tl = AnimationReader.legacyTimeline(contents);
                if (tl != null && tl.interpolated()) {
                    timelines.put(contents, tl);
                }
            }
            return timelines.get(contents);
        }

        long[] lookupSlots(SpriteContents sprite, long key, int levels) {
            if (bankDisabled) {
                return null;
            }
            Map<Long, long[]> byKey = slots.get(sprite);
            if (byKey == null) {
                return null;
            }
            long[] arr = byKey.get(key);
            return arr != null && arr.length == levels ? arr : null;
        }

        void putSlots(SpriteContents sprite, long key, long[] levelSlots) {
            slots.computeIfAbsent(sprite, ignored -> new HashMap<>()).put(key, levelSlots);
            // Record ownership on every page that holds a level of this frame so per-page eviction stays consistent.
            int lastPage = -1;
            for (long s : levelSlots) {
                if (s == 0L) {
                    continue;
                }
                int p = (int) ((s >>> 48) - 1);
                if (p >= 0 && p < pageEntries.size() && p != lastPage) {
                    pageEntries.get(p).add(new SlotKey(sprite, key));
                    lastPage = p;
                }
            }
        }

        /** Copies every level of a frame in the bank; false when the caller has to upload them. */
        boolean copyLevels(long[] levelSlots, int atlasId, int x, int y, int w, int h) {
            for (int level = 0; level < levelSlots.length; level++) {
                if (levelSlots[level] != 0L && !copySlot(levelSlots[level], atlasId, level, x >> level, y >> level,
                        Math.max(1, w >> level), Math.max(1, h >> level))) {
                    return false;
                }
            }
            return true;
        }

        /** False when it could not be copied: the bank is empty and off then. */
        boolean copySlot(long slot, int atlasId, int level, int x, int y, int w, int h) {
            int p = (int) ((slot >>> 48) - 1);
            int sx = (int) ((slot >>> 24) & 0xFFFFFF);
            int sy = (int) (slot & 0xFFFFFF);
            if (!probedCopy) {
                GpuCapabilities.clearGlErrors();
            }
            GL43C.glCopyImageSubData(pages.get(p), GL11.GL_TEXTURE_2D, 0, sx, sy, 0,
                    atlasId, GL11.GL_TEXTURE_2D, level, x, y, 0, w, h, 1);
            if (!probedCopy) {
                probedCopy = true;
                if (GL11.glGetError() != GL11.GL_NO_ERROR) {
                    LOGGER.warn("RGBA frame bank for {} disabled: glCopyImageSubData failed", atlasName);
                    release();
                    bankDisabled = true;
                    return false;
                }
            }
            if (TesseraSelfTest.ENABLED) {
                AnimationStats.bankCopies++;
            }
            return true;
        }

        long fill(int atlasId, int w, int h, long srcAddr, int bytes) {
            if (bankDisabled || w > pageSize || h > pageSize) {
                return 0L;
            }
            int[] pos = allocate(atlasId, w, h);
            if (pos == null) {
                return 0L;
            }
            GlTextures.bindTexture(pages.get(pos[0]));
            boundThisCycle = false;
            if (!unpackResetThisCycle) {
                GlTextures.resetUnpackState();
                unpackResetThisCycle = true;
            }
            if (!AnimationPboRing.uploadRgba(0, pos[1], pos[2], w, h, srcAddr, bytes)) {
                GL11.nglTexSubImage2D(GL11.GL_TEXTURE_2D, 0, pos[1], pos[2], w, h, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, srcAddr);
            }
            GlTextures.bindTexture(atlasId);
            boundThisCycle = true;
            if (TesseraSelfTest.ENABLED) {
                AnimationStats.bankFills++;
            }
            // Encode page as (page + 1) so 0L always means "not cached".
            return ((long) (pos[0] + 1) << 48) | ((long) pos[1] << 24) | pos[2];
        }

        private int[] allocate(int atlasId, int w, int h) {
            int[] pos = place(w, h);
            if (pos != null) {
                return pos;
            }
            boolean budget = VramBudgetEngine.withinBudget(totalBytes + GpuFrameBank.totalBytes() + pageBytes);
            if ((long) (pages.size() + 1) * pageBytes <= maxBytes && budget) {
                GpuCapabilities.clearGlErrors();
                // In the atlas's own format: the game asks for GL_RGBA, and Mesa does not copy between that and GL_RGBA8.
                GlTextures.bindTexture(atlasId);
                int format = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT);
                int id = GL11.glGenTextures();
                GlTextures.bindTexture(id);
                boundThisCycle = false;
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, 0); // whole, or nothing is copied from it
                GL11.nglTexImage2D(GL11.GL_TEXTURE_2D, 0, format, pageSize, pageSize, 0,
                        GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 0L);
                if (GL11.glGetError() != GL11.GL_NO_ERROR) {
                    GL11.glDeleteTextures(id);
                    GlTextures.bindTexture(atlasId);
                    boundThisCycle = true;
                    LOGGER.warn("RGBA frame bank for {} disabled: page allocation failed", atlasName);
                    bankDisabled = true;
                    return null;
                }
                pages.add(id);
                pageEntries.add(new ArrayList<>());
                totalBytes += pageBytes;
                page = pages.size() - 1;
            } else if (pages.isEmpty()) {
                bankDisabled = true;
                return null;
            } else if (++evictions > MAX_EVICTIONS * Math.max(1, pages.size())) {
                release();
                bankDisabled = true;
                return null;
            } else {
                page = (page + 1) % pages.size();
                List<SlotKey> evicted = pageEntries.get(page);
                for (SlotKey sk : evicted) {
                    Map<Long, long[]> byKey = slots.get(sk.sprite());
                    if (byKey != null) {
                        byKey.remove(sk.key());
                    }
                }
                evicted.clear();
            }
            shelves.clear();
            top = 0;
            return place(w, h);
        }

        private int[] place(int w, int h) {
            if (page < 0) {
                return null;
            }
            for (int[] shelf : shelves) {
                if (shelf[1] == h && shelf[2] + w <= pageSize) {
                    int x = shelf[2];
                    shelf[2] += w;
                    return new int[]{page, x, shelf[0]};
                }
            }
            if (top + h > pageSize) {
                return null;
            }
            shelves.add(new int[]{top, h, w});
            int y = top;
            top += h;
            return new int[]{page, 0, y};
        }

        void release() {
            for (int id : pages) {
                GL11.glDeleteTextures(id);
            }
            totalBytes -= pages.size() * pageBytes;
            pages.clear();
            pageEntries.clear();
            slots.clear();
            shown.clear();
            timelines.clear();
            timelineChecked.clear();
            shelves.clear();
            page = -1;
            top = 0;
        }
    }
}
