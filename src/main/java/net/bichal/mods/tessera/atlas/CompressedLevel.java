package net.bichal.mods.tessera.atlas;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;

import java.nio.ByteBuffer;

/**
 * One mip level's blocks: in {@code compressedBlocks}, or, when that is null, in an OpenGL buffer.
 *
 * @param buffer the buffer's name, else 0
 * @param offset where they start in it
 */
public record CompressedLevel(int level, int width, int height, ByteBuffer compressedBlocks, int buffer, long offset,
                              int bytes) {

    public CompressedLevel(int level, int width, int height, ByteBuffer compressedBlocks) {
        this(level, width, height, compressedBlocks, 0, 0L, compressedBlocks.remaining());
    }

    /** Makes them the storage of that level of the bound texture. */
    void upload(int glFormat) {
        if (buffer == 0) {
            GL13.glCompressedTexImage2D(GL11.GL_TEXTURE_2D, level, glFormat, width, height, 0, compressedBlocks);
            return;
        }
        GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, buffer);
        GL13.glCompressedTexImage2D(GL11.GL_TEXTURE_2D, level, glFormat, width, height, 0, bytes, offset);
        GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
    }
}
