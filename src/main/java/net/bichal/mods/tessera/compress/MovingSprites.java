package net.bichal.mods.tessera.compress;

import com.mojang.blaze3d.platform.NativeImage;
import net.bichal.mods.tessera.compat.GameSprites;
import net.bichal.mods.tessera.compat.GlTextures;
import net.bichal.mods.tessera.compress.ShaderAnimations.Strip;
import net.bichal.mods.tessera.compress.gpu.GpuCapabilities;
import net.minecraft.client.renderer.texture.SpriteContents;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;

/**
 * {@code splitAnimations}: a small texture beside the atlas, with what its animated sprites show now and nothing else, as the
 * game has it: not compressed. The atlas itself is then compressed as if nothing in it moved, in any format, and is not written
 * to again.
 *
 * <p>A sprite has a place for its frame, and another for the next one if they are blended, which the shaders do. So a frame is sent when it
 * comes up, once, straight from the image the game has of it: some kilobytes a tick, without encoding it nor keeping it anywhere.
 * Render thread.
 */
final class MovingSprites {

    private static final int NOTHING = -1;

    /** Where each sprite has its places: x and y of each, in texels, one sprite after the other. {@code second} is -1 for those that need only one. */
    record Places(int width, int height, int[] first, int[] second) {
    }

    private final List<Strip> strips;
    private final Places places;
    private final int levels;
    /** The frame in each place, two for each sprite. */
    private final int[] held;
    /** Frames on their way there: sprite, place, frame. */
    private int[] waiting = new int[24];
    private int waitingCount;
    private int texture;
    private ByteBuffer scratch;

    /**
     * @param blended  which sprites are blended with their next frame
     * @param mipLevel the last one of the atlas
     */
    MovingSprites(List<Strip> strips, boolean[] blended, int mipLevel) {
        this.strips = strips;
        this.places = arrange(strips, blended, mipLevel);
        this.levels = mipLevel;
        this.held = new int[strips.size() * 2];
        Arrays.fill(held, NOTHING);
        texture = GL11.glGenTextures();
        ShaderUnits.write(texture, ShaderUnits.movingUnit(), () -> {
            for (int level = 0; level <= levels; level++) {
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, level, GL11.GL_RGBA8, places.width() >> level, places.height() >> level, 0,
                        GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 0L);
            }
            filter(levels);
        });
    }

    /**
     * Whether all of them can be sent: they fit in a texture, and the game has their images down to the last level.
     */
    static boolean possible(List<Strip> strips, int mipLevel) {
        boolean[] all = new boolean[strips.size()];
        Arrays.fill(all, true);
        Places most = arrange(strips, all, mipLevel);
        if (Math.max(most.width(), most.height()) > GpuCapabilities.maxTextureSize()) {
            return false;
        }
        for (Strip strip : strips) {
            NativeImage[] images = strip.sprite().contents().byMipLevel;
            for (int level = 0; level <= mipLevel; level++) {
                if (level >= images.length || !GameSprites.isOpen(images[level]) || GameSprites.texels(images[level]) == 0L) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * As the game reads its atlas of blocks. From 1.21.11 on that is with a linear filter in the terrain, where its functions smooth the edges of the
     * texels with it; everything else reads the texture texel by texel ({@code tessera_shown}).
     */
    private static void filter(int levels) {
        boolean linear = GlTextures.GPU_ANIMATION && (GL.getCapabilities().OpenGL43 || GL.getCapabilities().GL_ARB_texture_query_levels);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, levels == 0 ? linear ? GL11.GL_LINEAR : GL11.GL_NEAREST
                : linear ? GL11.GL_LINEAR_MIPMAP_LINEAR : GL11.GL_NEAREST_MIPMAP_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, linear ? GL11.GL_LINEAR : GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, levels);
    }

    /** Shelves in a square: the game's own filter (RGSS, 1.21.11+) takes a texture that is not for one drawn smaller. Every place begins at a texel of each mip level. */
    static Places arrange(List<Strip> strips, boolean[] blended, int mipLevel) {
        int grid = 1 << mipLevel, count = strips.size();
        long texels = 0;
        int width = grid;
        for (int i = 0; i < count; i++) {
            int w = align(strips.get(i).width(), grid), h = align(strips.get(i).height(), grid);
            texels += (long) w * h * (blended[i] ? 2 : 1);
            width = Math.max(width, w);
        }
        width = align(Math.max(width, (int) Math.ceil(Math.sqrt(texels))), grid);
        int[] first = new int[count * 2], second = new int[count * 2];
        Arrays.fill(second, NOTHING);
        int x = 0, y = 0, shelf = 0;
        for (int i = 0; i < count; i++) { // the highest come first: the layout has them in that order
            int w = align(strips.get(i).width(), grid), h = align(strips.get(i).height(), grid);
            for (int[] at : blended[i] ? new int[][]{first, second} : new int[][]{first}) {
                if (x + w > width) {
                    x = 0;
                    y += shelf;
                    shelf = 0;
                }
                at[i * 2] = x;
                at[i * 2 + 1] = y;
                x += w;
                shelf = Math.max(shelf, h);
            }
        }
        int side = Math.max(width, y + shelf);
        return new Places(side, side, first, second);
    }

    private static int align(int value, int unit) {
        return (value + unit - 1) / unit * unit;
    }

    /**
     * The place that has a frame of a sprite, or will have it after {@link #send}.
     *
     * @param other a frame that has to stay, or -1
     * @return its x and y, in {@code into}
     */
    void place(int sprite, int frame, int other, int[] into) {
        int place = held[sprite * 2] == frame || places.second()[sprite * 2] == NOTHING ? 0
                : held[sprite * 2 + 1] == frame || held[sprite * 2] == other ? 1 : 0;
        if (held[sprite * 2 + place] != frame) {
            held[sprite * 2 + place] = frame;
            if (waitingCount * 3 == waiting.length) {
                waiting = Arrays.copyOf(waiting, waiting.length * 2);
            }
            waiting[waitingCount * 3] = sprite;
            waiting[waitingCount * 3 + 1] = place;
            waiting[waitingCount++ * 3 + 2] = frame;
        }
        int[] at = place == 0 ? places.first() : places.second();
        into[0] = at[sprite * 2];
        into[1] = at[sprite * 2 + 1];
    }

    /** Whether a sprite has a place for its next frame as well. */
    boolean blends(int sprite) {
        return places.second()[sprite * 2] != NOTHING;
    }

    /** Sends the frames that came up, and has the shaders read them. */
    void send() {
        if (waitingCount == 0) {
            ShaderUnits.bind(ShaderUnits.movingUnit(), texture, 0);
            return;
        }
        try {
            ShaderUnits.write(texture, ShaderUnits.movingUnit(), () -> {
                for (int i = 0; i < waitingCount; i++) {
                    int sprite = waiting[i * 3], place = waiting[i * 3 + 1];
                    if (!upload(strips.get(sprite), sprite, place, waiting[i * 3 + 2])) {
                        held[sprite * 2 + place] = NOTHING;
                    }
                }
            });
        } finally {
            waitingCount = 0;
            GlTextures.resetUnpackState();
        }
        ShaderUnits.bind(ShaderUnits.movingUnit(), texture, 0);
    }

    /**
     * The mip level to take a frame from: the last one with a whole texel of it. NeoForge and Forge give an atlas all its levels up to
     * 1.21.10 even if a sprite is too small for them, and leave such a sprite's images of those without anything in them.
     */
    static int source(int level, int width, int height) {
        return Math.min(level, 31 - Integer.numberOfLeadingZeros(Math.min(width, height)));
    }

    /** False if the game is closing its images: another atlas is on its way. */
    private boolean upload(Strip strip, int sprite, int place, int frame) {
        SpriteContents contents = strip.sprite().contents();
        NativeImage[] images = contents.byMipLevel;
        int[] at = place == 0 ? places.first() : places.second();
        int column = frame % strip.columns(), row = frame / strip.columns(), padding = strip.sprite().padding();
        for (int level = 0; level <= levels; level++) {
            int from = source(level, strip.width(), strip.height());
            long texels = GameSprites.texels(images[from]);
            int w = Math.max(1, strip.width() >> level), h = Math.max(1, strip.height() >> level);
            if (texels == 0L) {
                return false;
            }
            int left = column * contents.width() >> from, top = row * contents.height() >> from, stride = images[from].getWidth();
            if (padding >> from > 0) {
                texels = padded(texels, stride, left, top, contents.width() >> from, contents.height() >> from, padding >> from, w, h);
                stride = w;
                left = top = 0;
            }
            GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, stride);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, left);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, top);
            GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, level, at[sprite * 2] >> level, at[sprite * 2 + 1] >> level, w, h,
                    GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, texels);
        }
        return true;
    }

    /** A frame with its edges drawn out around it, as from 1.21.11 on. Returns where it is, one row after the other. */
    private long padded(long texels, int stride, int left, int top, int width, int height, int padding, int w, int h) {
        if (scratch == null || scratch.capacity() < w * h * 4) {
            MemoryUtil.memFree(scratch);
            scratch = null;
            scratch = MemoryUtil.memAlloc(w * h * 4);
        }
        long to = MemoryUtil.memAddress0(scratch);
        for (int y = 0; y < h; y++) {
            long from = texels + ((long) (top + Math.max(0, Math.min(height - 1, y - padding))) * stride + left) * 4;
            long line = to + (long) y * w * 4;
            for (int x = 0; x < padding; x++) {
                MemoryUtil.memPutInt(line + x * 4L, MemoryUtil.memGetInt(from));
            }
            MemoryUtil.memCopy(from, line + padding * 4L, width * 4L);
            int last = MemoryUtil.memGetInt(from + (width - 1) * 4L);
            for (int x = padding + width; x < w; x++) {
                MemoryUtil.memPutInt(line + x * 4L, last);
            }
        }
        return to;
    }

    /** The frame that a place has, or -1 (self-test). */
    int heldAt(int x, int y) {
        for (int i = 0; i < strips.size(); i++) {
            if (places.first()[i * 2] == x && places.first()[i * 2 + 1] == y) {
                return held[i * 2];
            }
            if (places.second()[i * 2] == x && places.second()[i * 2 + 1] == y) {
                return held[i * 2 + 1];
            }
        }
        return NOTHING;
    }

    int width() {
        return places.width();
    }

    int height() {
        return places.height();
    }

    long bytes() {
        long bytes = 0;
        for (int level = 0; level <= levels; level++) {
            bytes += (long) (places.width() >> level) * (places.height() >> level) * 4;
        }
        return bytes;
    }

    void release() {
        if (texture != 0) {
            GL11.glDeleteTextures(texture);
            texture = 0;
        }
        MemoryUtil.memFree(scratch);
        scratch = null;
    }
}
