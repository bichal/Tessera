package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.compat.TesseraCompat;
import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** A {@link LooseTexture} on its way: read back, encoded in the background, uploaded. Render thread. */
final class LooseReadback {

    private final LooseTexture texture;
    private int buffer;
    private long fence;
    private CompletableFuture<List<ByteBuffer>> encoded;

    /** Asks for the pixels; the texture is bound. */
    LooseReadback(LooseTexture texture) {
        this.texture = texture;

        int[] pack = {GL11.GL_PACK_ROW_LENGTH, GL11.GL_PACK_SKIP_ROWS, GL11.GL_PACK_SKIP_PIXELS, GL11.GL_PACK_ALIGNMENT};
        int[] before = new int[pack.length];
        for (int i = 0; i < pack.length; i++) {
            before[i] = GL11.glGetInteger(pack[i]);
            GL11.glPixelStorei(pack[i], pack[i] == GL11.GL_PACK_ALIGNMENT ? 4 : 0);
        }
        int previous = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
        buffer = GL15.glGenBuffers();
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, buffer);
        GL15.glBufferData(GL21.GL_PIXEL_PACK_BUFFER, texture.plainBytes(), GL15.GL_STREAM_READ);
        for (int level = 1; level < texture.levels(); level++) { // of the one face there is then
            GL11.glGetTexImage(GL11.GL_TEXTURE_2D, level, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, texture.plainBytes(level));
        }
        for (int face = 0; face < texture.faces(); face++) {
            GL11.glGetTexImage(texture.face(face), 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, texture.plainBytes(1) * face);
        }
        fence = GL32.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, previous);
        for (int i = 0; i < pack.length; i++) {
            GL11.glPixelStorei(pack[i], before[i]);
        }
    }

    /** Takes the next step if it is ready; true when there is nothing left to do. */
    boolean advance() {
        if (texture.outdated()) {
            return true;
        }
        if (encoded == null) {
            int state = GL32.glClientWaitSync(fence, GL32.GL_SYNC_FLUSH_COMMANDS_BIT, 0L);
            if (state == GL32.GL_TIMEOUT_EXPIRED) {
                return false;
            }
            ByteBuffer pixels = state == GL32.GL_WAIT_FAILED ? null : read();
            if (pixels == null) {
                LooseTextures.unread(texture);
                return true;
            }
            release();
            encoded = CompletableFuture.supplyAsync(() -> LooseEncoder.encode(texture, pixels), TesseraCompat.backgroundExecutor());
            return false;
        }
        if (!encoded.isDone()) {
            return false;
        }
        List<ByteBuffer> blocks;
        try {
            blocks = encoded.join();
        } catch (RuntimeException e) {
            Health.fail(Module.LOOSE_TEXTURES, "a texture could not be encoded", e);
            return true;
        }
        if (blocks == null) {
            LooseTextures.countRefused();
        } else {
            upload(blocks);
        }
        return true;
    }

    /**
     * The pixels, which the GPU has finished writing: about a millisecond for 1024x1024. Copied here and not
     * in the background, where the game closing could take the mapping away under the copy.
     */
    private ByteBuffer read() {
        int previous = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, buffer);
        ByteBuffer mapped = GL30.glMapBufferRange(GL21.GL_PIXEL_PACK_BUFFER, 0, texture.plainBytes(),
                GL30.GL_MAP_READ_BIT);
        ByteBuffer pixels = null;
        if (mapped != null) {
            pixels = ByteBuffer.allocateDirect(mapped.remaining()).order(ByteOrder.LITTLE_ENDIAN);
            pixels.put(mapped).flip();
            if (!GL15.glUnmapBuffer(GL21.GL_PIXEL_PACK_BUFFER)) {
                pixels = null; // the driver lost its contents meanwhile
            }
        }
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, previous);
        return pixels;
    }

    private void upload(List<ByteBuffer> blocks) {
        texture.replace((face, level) -> GL13.glCompressedTexImage2D(texture.face(face), level, texture.target().glFormat(),
                texture.width(level), texture.height(level), 0, blocks.get(face + level)));
    }

    /** Deletes the buffer and the fence, if it still has them. */
    void release() {
        if (buffer != 0) {
            GL15.glDeleteBuffers(buffer);
            buffer = 0;
        }
        if (fence != 0L) {
            GL32.glDeleteSync(fence);
            fence = 0L;
        }
    }
}
