package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.atlas.AtlasChains;
import net.bichal.mods.tessera.atlas.CompressedAtlas;
import net.bichal.mods.tessera.atlas.CompressedLevel;
import net.bichal.mods.tessera.atlas.Encoding;
import net.bichal.mods.tessera.atlas.Fingerprint;
import net.bichal.mods.tessera.compat.TesseraCompat;
import net.bichal.mods.tessera.compress.gpu.GpuPipeline;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * {@code everythingOnGpu}: brings the blocks the GPU encoded back a piece at a time, once they are in use, and has them
 * written to the disk cache in the background. The next start with the same textures encodes nothing.
 */
final class GpuStoreTask implements GpuPipeline.Task {

    /** At most this much per slice: the render thread waits for the copy. */
    private static final int PIECE = 1 << 20;

    private final Fingerprint fingerprint;
    private final CompressedAtlas atlas;
    private final boolean refused;
    private final Encoding encoding;
    private int buffer;
    /** Null once it is handed on, and when there is no memory for them: then they are encoded again the next time. */
    private ByteBuffer blocks;
    private int done;

    /**
     * @param atlas   its levels all in one buffer, which this task deletes
     * @param refused  see {@link AtlasChains#store}
     * @param encoding with the quality it was encoded at, which may have been changed since
     */
    GpuStoreTask(Fingerprint fingerprint, CompressedAtlas atlas, boolean refused,
                 Encoding encoding) {
        this.fingerprint = fingerprint;
        this.atlas = atlas;
        this.refused = refused;
        this.encoding = encoding;
        this.buffer = atlas.levels().get(0).buffer();
        CompressedLevel last = atlas.levels().get(atlas.levels().size() - 1);
        long bytes = last.offset() + last.bytes(), address = bytes > Integer.MAX_VALUE ? MemoryUtil.NULL : MemoryUtil.nmemAlloc(bytes);
        this.blocks = address == MemoryUtil.NULL ? null : MemoryUtil.memByteBuffer(address, (int) bytes);
    }

    @Override
    public boolean advance(int budget) {
        if (blocks == null) {
            return true;
        }
        int bytes = Math.min(PIECE, blocks.capacity() - done);
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, buffer);
        GL15.glGetBufferSubData(GL21.GL_PIXEL_PACK_BUFFER, done, blocks.slice(done, bytes));
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
        done += bytes;
        return done == blocks.capacity();
    }

    @Override
    public void finished() {
        ByteBuffer all = blocks;
        blocks = null;
        if (all == null) {
            return;
        }
        try {
            List<CompressedLevel> levels = new ArrayList<>();
            for (CompressedLevel level : atlas.levels()) {
                levels.add(new CompressedLevel(level.level(), level.width(), level.height(), all.slice((int) level.offset(), level.bytes())));
            }
            CompressedAtlas chain = new CompressedAtlas(atlas.atlasLocation(), atlas.target(), levels, atlas.requestedMaxLevel(),
                    atlas.retainedRgba(), encoding);
            CompletableFuture.runAsync(() -> {
                try {
                    AtlasChains.store(fingerprint, chain, refused, null);
                } finally {
                    MemoryUtil.memFree(all);
                }
            }, TesseraCompat.backgroundExecutor());
        } catch (Throwable t) {
            MemoryUtil.memFree(all);
            throw t;
        }
    }

    @Override
    public void failed(String why) {
        if (blocks != null) {
            MemoryUtil.memFree(blocks);
            blocks = null;
        }
    }

    @Override
    public void release() {
        if (buffer != 0) {
            GL15.glDeleteBuffers(buffer);
            buffer = 0;
        }
    }
}
