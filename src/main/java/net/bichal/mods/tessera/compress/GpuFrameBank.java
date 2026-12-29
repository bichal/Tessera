package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.compat.GlTextures;
import net.bichal.mods.tessera.compress.gpu.GpuCapabilities;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.selftest.TesseraSelfTest;
import net.bichal.mods.tessera.vram.VramBudgetEngine;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL42C;
import org.lwjgl.opengl.GL43C;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Keeps the compressed blocks of animation frames in VRAM ({@code animationFramesInVram}, on by default on OpenGL 4.3 /
 * {@code GL_ARB_copy_image} hardware GPUs), so drawing a frame the GPU has already seen is a GPU-side
 * {@code glCopyImageSubData} into the atlas instead of a {@code glCompressedTexSubImage2D} that sends the blocks from
 * the CPU again.
 *
 * <p>Frames are found by the identity of their block buffer: the uploader's caches never change a buffer once it is
 * made (a better encode replaces it with a new one), so a buffer always holds the same blocks. A frame is put in the
 * bank the first time it is drawn, in pages of up to {@value #PAGE_SIZE}x{@value #PAGE_SIZE} texels of the atlas's own
 * format, filled shelf by shelf. When the pages reach {@link #maxBytes} or the VRAM budget, eviction recycles one
 * page at a time instead of wiping every cached frame; any GL error disables the bank cleanly so the caller falls back
 * to PBO / direct upload.
 *
 * <p>Render thread only. Regions must be whole 4x4 blocks, which the copy requires.
 */
final class GpuFrameBank {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/FrameBank");

    static final int PAGE_SIZE = 2048;
    /** VRAM the pages of one atlas may take at least; more when its frames may (see {@link #maxBytes}). */
    private static final long MIN_LIMIT_BYTES = 64L << 20;
    /** Eviction cycles per page before giving up on a bank that keeps thrashing. */
    private static final int MAX_EVICTIONS_PER_PAGE = 4;

    private static long totalBytes;

    private final String atlasName;
    private final CompressionPipeline.Target target;
    private final int pageSize;
    private final long pageBytes;
    /** VRAM the pages may take: room for every blended step and the keyframes. */
    private final long maxBytes = Math.max(MIN_LIMIT_BYTES, 2L * Config.get(Config.ANIMATION_MEMORY_MB) << 20);
    private final List<Integer> pages = new ArrayList<>();
    private final List<List<ByteBuffer>> pageEntries = new ArrayList<>();
    private final Map<ByteBuffer, Long> slots = new IdentityHashMap<>();
    /** Shelves of the page being filled: {y, height, next free x}. */
    private final List<int[]> shelves = new ArrayList<>();
    private int page = -1;
    private int top;
    private int evictions;
    private boolean disabled;
    private boolean probedCopy;

    private GpuFrameBank(String atlasName, CompressionPipeline.Target target) {
        this.atlasName = atlasName;
        this.target = target;
        this.pageSize = Math.min(PAGE_SIZE, GpuCapabilities.maxTextureSize()) & ~3;
        this.pageBytes = (long) (pageSize / target.blockWidth()) * (pageSize / target.blockHeight())
                * target.bytesPerBlock();
    }

    /** A bank for an atlas, or {@code null} where there can be none (render thread). */
    static GpuFrameBank create(String atlasName, CompressionPipeline.Target target) {
        return possible(target) ? new GpuFrameBank(atlasName, target) : null;
    }

    /**
     * Whether this context can copy compressed images of the format (render thread).
     * Decoupled from compute shaders / SSBOs / BC7: only requires hardware OpenGL {@code glCopyImageSubData}.
     */
    static boolean possible(CompressionPipeline.Target target) {
        return GpuCapabilities.supportsCopyImage() && target.blockWidth() == 4 && target.blockHeight() == 4;
    }

    /** VRAM held by every bank (render thread). */
    static long totalBytes() {
        return totalBytes;
    }

    /**
     * Writes {@code blocks} over a region of {@code level} of the atlas {@code atlasId} (bound, with
     * the unpack state reset) through the bank. Returns {@code false} when the bank cannot take it,
     * and the caller uploads the blocks itself.
     */
    boolean copy(int atlasId, int level, int x, int y, int w, int h, ByteBuffer blocks) {
        if (disabled || !blocks.isDirect() || ((x | y | w | h) & 3) != 0) {
            return false;
        }
        Long slot = slots.get(blocks);
        if (slot == null) {
            slot = fill(atlasId, w, h, blocks);
            if (slot == null) {
                return false;
            }
        }
        long s = slot;
        if (!probedCopy) {
            GpuCapabilities.clearGlErrors();
        }
        GL43C.glCopyImageSubData(pages.get((int) (s >>> 48)), GL11.GL_TEXTURE_2D, 0,
                (int) (s >>> 24) & 0xFFFFFF, (int) s & 0xFFFFFF, 0,
                atlasId, GL11.GL_TEXTURE_2D, level, x, y, 0, w, h, 1);
        if (!probedCopy) {
            probedCopy = true;
            if (GL11.glGetError() != GL11.GL_NO_ERROR) {
                LOGGER.warn("Frame bank for {} turned off: glCopyImageSubData failed", atlasName);
                release();
                disabled = true;
                return false;
            }
        }
        if (TesseraSelfTest.ENABLED) {
            AnimationStats.bankCopies++;
        }
        return true;
    }

    /** Puts a new frame in the bank (rebinding the atlas after), or {@code null} if it does not fit. */
    private Long fill(int atlasId, int w, int h, ByteBuffer blocks) {
        int[] position = allocate(atlasId, w, h);
        if (position == null) {
            return null;
        }
        GlTextures.bindTexture(pages.get(position[0]));
        CompressedAnimationUploader.resetUnpackOnce();
        if (!AnimationPboRing.uploadCompressed(0, position[1], position[2], w, h, target.glFormat(), blocks)) {
            GL13.nglCompressedTexSubImage2D(GL11.GL_TEXTURE_2D, 0, position[1], position[2], w, h,
                    target.glFormat(), blocks.remaining(), MemoryUtil.memAddress(blocks));
        }
        GlTextures.bindTexture(atlasId);
        long slot = ((long) position[0] << 48) | ((long) position[1] << 24) | position[2];
        slots.put(blocks, slot);
        pageEntries.get(position[0]).add(blocks);
        if (TesseraSelfTest.ENABLED) {
            AnimationStats.bankFills++;
        }
        return slot;
    }

    /** {page, x, y} for a w x h region, recycling one page at a time or giving up when thrashing (with the atlas bound). */
    private int[] allocate(int atlasId, int w, int h) {
        if (w > pageSize || h > pageSize || pageSize < 4) {
            return null;
        }
        int[] position = place(w, h);
        if (position != null) {
            return position;
        }
        boolean budget = VramBudgetEngine.withinBudget(totalBytes + UncompressedAnimationBank.totalBytes() + pageBytes);
        if ((long) (pages.size() + 1) * pageBytes <= maxBytes && budget) {
            GpuCapabilities.clearGlErrors();
            int id = GL11.glGenTextures();
            GlTextures.bindTexture(id);
            var caps = GL.getCapabilities();
            if (caps.OpenGL42 || caps.GL_ARB_texture_storage) {
                GL42C.glTexStorage2D(GL11.GL_TEXTURE_2D, 1, target.glFormat(), pageSize, pageSize);
            } else {
                GL13.nglCompressedTexImage2D(GL11.GL_TEXTURE_2D, 0, target.glFormat(), pageSize, pageSize, 0,
                        (int) pageBytes, 0L);
            }
            if (GL11.glGetError() != GL11.GL_NO_ERROR) {
                GL11.glDeleteTextures(id);
                GlTextures.bindTexture(atlasId); // the uploader takes it to be bound still
                LOGGER.warn("Frame bank for {} turned off: page allocation failed", atlasName);
                disabled = true;
                return null;
            }
            pages.add(id);
            pageEntries.add(new ArrayList<>());
            totalBytes += pageBytes;
            page = pages.size() - 1;
        } else if (pages.isEmpty()) {
            net.bichal.mods.tessera.util.TesseraLogs.detail(LOGGER, "Frame bank for {} turned off: the {} MB VRAM budget has no room for it", atlasName,
                    VramBudgetEngine.getEffectiveBudgetMb());
            disabled = true;
            return null;
        } else if (++evictions > MAX_EVICTIONS_PER_PAGE * Math.max(1, pages.size())) {
            net.bichal.mods.tessera.util.TesseraLogs.detail(LOGGER, "Frame bank for {} turned off: its frames do not fit in {} MB", atlasName,
                    maxBytes >> 20);
            release();
            disabled = true;
            return null;
        } else {
            // Recycle one page at a time so frames on the other pages remain resident in VRAM.
            page = (page + 1) % pages.size();
            List<ByteBuffer> evicted = pageEntries.get(page);
            for (ByteBuffer buf : evicted) {
                slots.remove(buf);
            }
            evicted.clear();
        }
        shelves.clear();
        top = 0;
        return place(w, h);
    }

    /** A place on the page being filled, on a shelf of the same height or a new one. */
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

    /** Deletes the pages (render thread). */
    void release() {
        for (int id : pages) {
            GL11.glDeleteTextures(id);
        }
        totalBytes -= pages.size() * pageBytes;
        pages.clear();
        pageEntries.clear();
        slots.clear();
        shelves.clear();
        page = -1;
        top = 0;
    }
}
