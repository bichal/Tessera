package net.bichal.mods.tessera.compress.gpu;

import net.bichal.mods.celeris.client.gl.GlProgram;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL31;
import org.lwjgl.system.MemoryUtil;

import java.nio.FloatBuffer;
import java.util.Arrays;

/**
 * Rectangles to draw frames of animated sprites into, any number of them in one call: where, which frame and how
 * (frames.vsh reads them from a texture). Render thread.
 */
public final class GpuQuads implements AutoCloseable {

    private static final int FLOATS = 16;
    /** Quads per row of the texture. */
    private static final int ACROSS = 256;
    /** Copies of the texture, written in turn: the last one may still be in use, and writing to it would wait. */
    private static final int COPIES = 3;

    private final int[] textures = new int[COPIES], rows = new int[COPIES];
    private FloatBuffer data = MemoryUtil.memAllocFloat(ACROSS * FLOATS);
    private int count, current;

    public void clear() {
        count = 0;
    }

    public int count() {
        return count;
    }

    /**
     * @param x           where: the rectangle in the target
     * @param fromX       the frame, at the mip level it is read from; {@code nextX} the one to blend it with
     * @param share       how much of the second, or -1 for the first alone
     * @param padding     texels around the frame that repeat its edge
     * @param frameWidth  the frame's own size, at that level
     * @param blocksWide  for encoding: blocks in a row of the region
     */
    public void add(int x, int y, int width, int height, int fromX, int fromY, int nextX, int nextY, float share,
                    int padding, int frameWidth, int frameHeight, int blocksWide, int level) {
        int at = count++ * FLOATS;
        if (data.capacity() < at + FLOATS) {
            int whole = data.capacity() * 2;
            data = MemoryUtil.memRealloc(data, whole);
        }
        data.put(at, x).put(at + 1, y).put(at + 2, width).put(at + 3, height)
                .put(at + 4, fromX).put(at + 5, fromY).put(at + 6, nextX).put(at + 7, nextY)
                .put(at + 8, share).put(at + 9, padding).put(at + 10, frameWidth).put(at + 11, frameHeight)
                .put(at + 12, blocksWide).put(at + 13, level).put(at + 14, 0).put(at + 15, 0);
    }

    /** Sends them to the GPU. */
    public void upload() {
        current = (current + 1) % COPIES;
        int needed = (count + ACROSS - 1) / ACROSS;
        GL13.glActiveTexture(GL13.GL_TEXTURE1);
        if (textures[current] == 0 || rows[current] < needed) {
            GL11.glDeleteTextures(textures[current]);
            rows[current] = Math.max(needed, rows[current] * 2);
            textures[current] = GpuBlocks.floatTexture(ACROSS * 4, rows[current]);
        } else {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, textures[current]);
        }
        if (data.capacity() < needed * ACROSS * FLOATS) { // whole rows are read
            data = MemoryUtil.memRealloc(data, needed * ACROSS * FLOATS);
        }
        GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, ACROSS * 4, needed, GL11.GL_RGBA, GL11.GL_FLOAT, data.clear());
    }

    /**
     * Draws some of them to the current target with {@code program}, whose own uniforms are set.
     *
     * @param frames   the texture with the frames, and how many mip levels it has
     * @param firstRow the row of the whole target that this one starts at
     */
    public void draw(GlProgram program, int frames, int levels, int blend, int first, int number, int firstRow,
                     int width, int height) {
        program.use();
        program.set("uFrames", 0);
        program.set("uQuads", 1);
        program.set("uBlend", blend);
        program.set("uFirstQuad", first);
        program.set("uFirstRow", firstRow);
        program.set("uTarget", (float) width, (float) height);
        GpuBlocks.bindSource(0, frames, levels);
        GpuBlocks.bindSource(1, textures[current], 1);
        GL31.glDrawArraysInstanced(GL11.GL_TRIANGLE_STRIP, 0, 4, number);
    }

    @Override
    public void close() {
        GL11.glDeleteTextures(textures);
        Arrays.fill(textures, 0);
        MemoryUtil.memFree(data);
        data = null;
    }
}
