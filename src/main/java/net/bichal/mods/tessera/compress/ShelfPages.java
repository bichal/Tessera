package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.compat.GlTextures;
import net.bichal.mods.tessera.compress.gpu.GpuCapabilities;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.selftest.TesseraSelfTest;
import net.bichal.mods.tessera.util.TesseraLogs;
import net.bichal.mods.tessera.vram.VramBudgetEngine;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL42C;
import org.lwjgl.opengl.GL43C;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Textures that keep frames of an atlas's animations in VRAM, for {@link GpuFrameBank} and {@link UncompressedAnimationBank}: filled
 * shelf by shelf, and copied from on the GPU. When they reach {@link #maxBytes} or the VRAM budget, one page at a time is used again,
 * and the bank is told which frames were on it. An OpenGL error, or frames that never fit, turn them off for good, and the caller
 * uploads as if there were none.
 *
 * <p>Render thread only. Whatever happens, the atlas is bound after {@link #fill}.
 *
 * @param <F> what a bank knows a frame by
 */
final class ShelfPages<F> {

    /** Gives a new texture its storage. It is bound, and has to be so afterwards. */
    @FunctionalInterface
    interface Storage {
        void define(int atlasId, int texture);
    }

    /** Uploads a frame to where it belongs in the texture that is bound. */
    @FunctionalInterface
    interface Upload {
        void to(int x, int y);
    }

    private record Page<F>(int texture, List<F> frames) {
    }

    /** No place on any page. */
    static final long NOWHERE = 0L;
    static final int MOST_SIDE = 2048;

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/FrameBank");
    /** VRAM the pages of one atlas may take at least; more when its frames may (see {@link #maxBytes}). */
    private static final long MIN_LIMIT_BYTES = 64L << 20;
    /** Times a page is used again before giving up on frames that keep pushing each other out. */
    private static final int MAX_EVICTIONS_PER_PAGE = 8;

    private static long totalBytes;

    private final String atlasName;
    private final int side;
    private final long pageBytes;
    /** VRAM the pages may take: room for every blended step and the keyframes. */
    private final long maxBytes = Math.max(MIN_LIMIT_BYTES, 2L * Config.get(Config.ANIMATION_MEMORY_MB) << 20);
    private final Storage storage;
    private final Consumer<F> forget;
    private final List<Page<F>> pages = new ArrayList<>();
    /** Shelves of the page being filled: {y, height, next free x}. */
    private final List<int[]> shelves = new ArrayList<>();
    private int page = -1;
    private int top;
    private int evictions;
    private boolean off;
    private boolean probedCopy;

    /**
     * @param side   of a page, in texels
     * @param forget takes each frame of a page that is about to be used again, or deleted because the pages are turned off
     */
    ShelfPages(String atlasName, int side, long pageBytes, Storage storage, Consumer<F> forget) {
        this.atlasName = atlasName;
        this.side = side;
        this.pageBytes = pageBytes;
        this.storage = storage;
        this.forget = forget;
        this.off = !GpuCapabilities.supportsCopyImage();
    }

    /** VRAM held by the pages of every atlas. */
    static long totalBytes() {
        return totalBytes;
    }

    boolean off() {
        return off;
    }

    /** How often a page was used again: if it is not what it was, a place given out before may be another frame's. */
    int evictions() {
        return evictions;
    }

    /** Puts a w x h region on a page. {@link #NOWHERE} if there is no room, and then the caller uploads it to the atlas itself. */
    long fill(int atlasId, int w, int h, Upload upload) {
        if (off || w > side || h > side) {
            return NOWHERE;
        }
        long place = place(w, h);
        if (place == NOWHERE) {
            if (!makeRoom(atlasId)) {
                return NOWHERE;
            }
            place = place(w, h);
        }
        GlTextures.bindTexture(pages.get(page).texture);
        try {
            upload.to(x(place), y(place));
        } finally {
            GlTextures.bindTexture(atlasId);
        }
        if (TesseraSelfTest.ENABLED) {
            AnimationStats.bankFills++;
        }
        return place;
    }

    /** Has {@code frame} forgotten along with the page that {@code place} is on. */
    void belongs(long place, F frame) {
        List<F> frames = pages.get(page(place)).frames;
        if (frames.isEmpty() || frames.get(frames.size() - 1) != frame) {
            frames.add(frame);
        }
    }

    /** Copies a region into the atlas. False if the driver does not, and the pages are off then. */
    boolean copy(long place, int atlasId, int level, int x, int y, int w, int h) {
        if (!probedCopy) {
            GpuCapabilities.clearGlErrors();
        }
        GL43C.glCopyImageSubData(pages.get(page(place)).texture, GL11.GL_TEXTURE_2D, 0, x(place), y(place), 0,
                atlasId, GL11.GL_TEXTURE_2D, level, x, y, 0, w, h, 1);
        if (!probedCopy) {
            probedCopy = true;
            if (GL11.glGetError() != GL11.GL_NO_ERROR) {
                LOGGER.warn("Frame bank for {} turned off: glCopyImageSubData failed", atlasName);
                turnOff();
                return false;
            }
        }
        if (TesseraSelfTest.ENABLED) {
            AnimationStats.bankCopies++;
        }
        return true;
    }

    /** An empty page to go on with: a new one, or one that is used again. */
    private boolean makeRoom(int atlasId) {
        boolean budget = VramBudgetEngine.withinBudget(totalBytes + pageBytes);
        if ((pages.size() + 1) * pageBytes <= maxBytes && budget) {
            int texture = newTexture(atlasId, storage);
            if (texture == 0) {
                LOGGER.warn("Frame bank for {} turned off: page allocation failed", atlasName);
                turnOff();
                return false;
            }
            pages.add(new Page<>(texture, new ArrayList<>()));
            totalBytes += pageBytes;
            page = pages.size() - 1;
        } else if (pages.isEmpty()) {
            TesseraLogs.detail(LOGGER, "Frame bank for {} turned off: the {} MB VRAM budget has no room for it", atlasName,
                    VramBudgetEngine.getEffectiveBudgetMb());
            turnOff();
            return false;
        } else if (++evictions > MAX_EVICTIONS_PER_PAGE * pages.size()) {
            TesseraLogs.detail(LOGGER, "Frame bank for {} turned off: its frames do not fit in {} MB", atlasName, maxBytes >> 20);
            turnOff();
            return false;
        } else {
            // One page at a time, so that the frames on the others stay.
            page = (page + 1) % pages.size();
            pages.get(page).frames.forEach(forget);
            pages.get(page).frames.clear();
        }
        shelves.clear();
        top = 0;
        return true;
    }

    /** A place on the page being filled, on a shelf of the same height or a new one. */
    private long place(int w, int h) {
        if (page < 0) {
            return NOWHERE;
        }
        for (int[] shelf : shelves) {
            if (shelf[1] == h && shelf[2] + w <= side) {
                int x = shelf[2];
                shelf[2] += w;
                return at(page, x, shelf[0]);
            }
        }
        if (top + h > side) {
            return NOWHERE;
        }
        shelves.add(new int[]{top, h, w});
        int y = top;
        top += h;
        return at(page, 0, y);
    }

    private static long at(int page, int x, int y) {
        return (long) (page + 1) << 48 | (long) x << 24 | y;
    }

    private static int page(long place) {
        return (int) (place >>> 48) - 1;
    }

    private static int x(long place) {
        return (int) (place >>> 24) & 0xFFFFFF;
    }

    private static int y(long place) {
        return (int) place & 0xFFFFFF;
    }

    private void turnOff() {
        pages.forEach(page -> page.frames.forEach(forget));
        release();
        off = true;
    }

    /** Deletes the pages. */
    void release() {
        for (Page<F> page : pages) {
            GL11.glDeleteTextures(page.texture);
        }
        totalBytes -= pages.size() * pageBytes;
        pages.clear();
        shelves.clear();
        page = -1;
        top = 0;
    }

    /** A texture that is bound then, or 0 if the driver has no memory for it or does not take it, and the atlas is bound again. */
    static int newTexture(int atlasId, Storage storage) {
        GpuCapabilities.clearGlErrors();
        int texture = GL11.glGenTextures();
        GlTextures.bindTexture(texture);
        storage.define(atlasId, texture);
        if (GL11.glGetError() == GL11.GL_NO_ERROR) {
            return texture;
        }
        GL11.glDeleteTextures(texture);
        GlTextures.bindTexture(atlasId);
        return 0;
    }

    /** One level of a compressed format, without content. */
    static Storage compressed(int glFormat, int width, int height, int bytes) {
        return (atlasId, texture) -> {
            var caps = GL.getCapabilities();
            if (caps.OpenGL42 || caps.GL_ARB_texture_storage) {
                GL42C.glTexStorage2D(GL11.GL_TEXTURE_2D, 1, glFormat, width, height);
            } else {
                GL13.nglCompressedTexImage2D(GL11.GL_TEXTURE_2D, 0, glFormat, width, height, 0, bytes, 0L);
            }
        };
    }
}
