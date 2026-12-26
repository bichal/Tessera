package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.compat.GlTextures;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL42C;
import org.lwjgl.opengl.GL43C;

import java.nio.ByteBuffer;

/**
 * Takes blocks into an atlas by way of a small texture that nothing is drawn with. Intel's OpenGL driver for Windows converts
 * a compressed texture as a whole, on the CPU, before it draws with it after a {@code glCompressedTexSubImage2D}: that takes
 * most of a tenth of a second, and has crashed. It copies from another texture on the GPU.
 *
 * <p>Render thread only. Regions must be whole 4x4 blocks, and the context one {@link GpuFrameBank#possible} is true for.
 */
final class UploadRelay {

    private static final int LEAST = 256;

    private static int texture, width, height, format;

    private UploadRelay() {
    }

    /** Writes {@code blocks} over a region of {@code level} of the atlas, which is bound before and after, with the unpack state reset. */
    static void send(int atlasId, int glFormat, int level, int x, int y, int w, int h, ByteBuffer blocks) {
        if (texture == 0 || format != glFormat || w > width || h > height) {
            int wide = size(w, format == glFormat ? width : 0), high = size(h, format == glFormat ? height : 0);
            release();
            texture = GL11.glGenTextures();
            GlTextures.bindTexture(texture);
            GL42C.glTexStorage2D(GL11.GL_TEXTURE_2D, 1, glFormat, wide, high);
            width = wide;
            height = high;
            format = glFormat;
        } else {
            GlTextures.bindTexture(texture);
        }
        GL13.glCompressedTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, w, h, glFormat, blocks);
        GlTextures.bindTexture(atlasId);
        GL43C.glCopyImageSubData(texture, GL11.GL_TEXTURE_2D, 0, 0, 0, 0, atlasId, GL11.GL_TEXTURE_2D, level, x, y, 0, w, h, 1);
    }

    /** A power of two that holds {@code needed}, and no less than before. */
    static int size(int needed, int before) {
        return Math.max(Math.max(LEAST, before), needed <= 1 ? 1 : Integer.highestOneBit(needed - 1) << 1);
    }

    static void release() {
        if (texture != 0) {
            GL11.glDeleteTextures(texture);
            texture = width = height = format = 0;
        }
    }
}
