package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.compat.GlTextures;
import net.bichal.mods.tessera.compress.gpu.GpuCapabilities;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL42C;
import org.lwjgl.opengl.GL43C;
import org.lwjgl.system.MemoryUtil;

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
    private static boolean disabled;

    private UploadRelay() {
    }

    /**
     * Writes {@code blocks} over a region of {@code level} of the atlas, which is bound before and after, with the unpack
     * state reset. Returns {@code false} if the relay cannot allocate or copy (caller falls back to direct upload).
     */
    static boolean send(int atlasId, int glFormat, int bytesPerBlock, int level, int x, int y, int w, int h, ByteBuffer blocks) {
        if (disabled || !blocks.isDirect()) {
            return false;
        }
        int maxSize = GpuCapabilities.maxTextureSize();
        if (w > maxSize || h > maxSize) {
            return false;
        }
        if (texture == 0 || format != glFormat || w > width || h > height) {
            int wide = Math.min(maxSize, size(w, format == glFormat ? width : 0));
            int high = Math.min(maxSize, size(h, format == glFormat ? height : 0));
            release();
            GpuCapabilities.clearGlErrors();
            int id = GL11.glGenTextures();
            GlTextures.bindTexture(id);
            var caps = GL.getCapabilities();
            if (caps.OpenGL42 || caps.GL_ARB_texture_storage) {
                GL42C.glTexStorage2D(GL11.GL_TEXTURE_2D, 1, glFormat, wide, high);
            } else {
                GL13.nglCompressedTexImage2D(GL11.GL_TEXTURE_2D, 0, glFormat, wide, high, 0,
                        ((wide + 3) / 4) * ((high + 3) / 4) * bytesPerBlock, 0L);
            }
            if (GL11.glGetError() != GL11.GL_NO_ERROR) {
                GL11.glDeleteTextures(id);
                GlTextures.bindTexture(atlasId);
                disabled = true;
                return false;
            }
            texture = id;
            width = wide;
            height = high;
            format = glFormat;
        } else {
            GlTextures.bindTexture(texture);
        }
        GL13.nglCompressedTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, w, h, glFormat,
                blocks.remaining(), MemoryUtil.memAddress(blocks));
        GlTextures.bindTexture(atlasId);
        GL43C.glCopyImageSubData(texture, GL11.GL_TEXTURE_2D, 0, 0, 0, 0, atlasId, GL11.GL_TEXTURE_2D, level, x, y, 0, w, h, 1);
        return true;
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
        disabled = false;
    }
}
