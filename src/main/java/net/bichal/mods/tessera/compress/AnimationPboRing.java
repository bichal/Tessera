package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.compress.gpu.GlFence;
import net.bichal.mods.tessera.compress.gpu.GpuCapabilities;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL44;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

/**
 * Single-copy Pixel Buffer Object ring for streaming animation frame updates without client-memory driver stalls.
 *
 * <p>On OpenGL 4.4 / {@code GL_ARB_buffer_storage} (non-software GL), uses one persistently mapped coherent buffer
 * split into {@value #SEGMENTS} fenced ring segments: each upload copies straight into the mapped segment and issues
 * {@code glCompressedTexSubImage2D} / {@code glTexSubImage2D} directly from that offset (one copy total, with
 * per-segment {@code glFenceSync} preventing GPU read/write hazards). On OpenGL 3.2–4.3 (including macOS), falls back
 * to buffer orphaning with {@code GL_MAP_UNSYNCHRONIZED_BIT}.
 *
 * <p>Render thread only. Where the driver cannot, it uploads directly. It asks for errors
 * as it is made and at the first upload of each kind, which tells whether the driver takes any; then never again, as asking may
 * have the game wait for the GPU.
 */
final class AnimationPboRing {

    private static final int SEGMENTS = 4;
    private static final int SEGMENT_BYTES = 1 << 20; // 1 MiB per segment (4 MiB total)
    private static final int TOTAL_BYTES = SEGMENTS * SEGMENT_BYTES;
    private static final int ALIGNMENT = 16;
    private static final long FENCE_TIMEOUT_NANOS = 100_000_000L; // 100 ms safety bound

    private static boolean initialized;
    private static boolean persistent;
    private static boolean disabled;
    /** Whether an upload of blocks, or of texels, has worked. */
    private static boolean blocksWork, texelsWork;
    private static int buffer;
    private static long mappedAddress;
    private static int segment;
    private static int cursor;
    /** The GPU had not finished with the next segment in time: it is asked again, but not waited for. */
    private static boolean late;
    private static final GlFence[] fences = new GlFence[SEGMENTS];

    private AnimationPboRing() {
    }

    /**
     * Uploads a compressed frame region into the currently bound {@code GL_TEXTURE_2D}, from the ring or, if that cannot, directly.
     * Caller must have reset unpack state and bound the destination texture.
     *
     * @param blocks direct
     */
    static void uploadBlocks(int level, int x, int y, int w, int h, int glFormat, ByteBuffer blocks) {
        if (!blocksFromRing(level, x, y, w, h, glFormat, blocks)) {
            GL13.nglCompressedTexSubImage2D(GL11.GL_TEXTURE_2D, level, x, y, w, h, glFormat, blocks.remaining(), MemoryUtil.memAddress(blocks));
        }
    }

    /** {@link #uploadBlocks} for RGBA8 texels, row after row from {@code address} on. */
    static void uploadTexels(int level, int x, int y, int w, int h, long address) {
        if (!texelsFromRing(level, x, y, w, h, address, w * h * 4)) {
            GL11.nglTexSubImage2D(GL11.GL_TEXTURE_2D, level, x, y, w, h, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, address);
        }
    }

    private static boolean blocksFromRing(int level, int x, int y, int w, int h, int glFormat, ByteBuffer blocks) {
        int bytes = blocks.remaining();
        if (bytes <= 0 || bytes > SEGMENT_BYTES) {
            return false;
        }
        long offset = stage(MemoryUtil.memAddress(blocks), bytes);
        if (offset < 0L) {
            return false;
        }
        begin(blocksWork);
        try {
            GL13.glCompressedTexSubImage2D(GL11.GL_TEXTURE_2D, level, x, y, w, h, glFormat, bytes, offset);
        } finally {
            GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
        }
        return blocksWork = worked(blocksWork);
    }

    private static boolean texelsFromRing(int level, int x, int y, int w, int h, long srcAddress, int bytes) {
        if (bytes <= 0 || bytes > SEGMENT_BYTES) {
            return false;
        }
        long offset = stage(srcAddress, bytes);
        if (offset < 0L) {
            return false;
        }
        begin(texelsWork);
        try {
            GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, level, x, y, w, h, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, offset);
        } finally {
            GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
        }
        return texelsWork = worked(texelsWork);
    }

    /** @param known whether an upload of this kind has worked before */
    private static void begin(boolean known) {
        if (!known) {
            GpuCapabilities.clearGlErrors();
        }
        // Callers guarantee unpack PBO is 0 (via resetUnpackState); avoid glGetInteger stalls on NVIDIA threaded GL.
        GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, buffer);
    }

    /** Whether the upload did, which only the first one of a kind is asked. */
    private static boolean worked(boolean known) {
        disabled = !known && GL11.glGetError() != GL11.GL_NO_ERROR;
        return !disabled;
    }

    private static long stage(long srcAddress, int bytes) {
        if (disabled) {
            return -1L;
        }
        if (!initialized && !init()) {
            return -1L;
        }
        int aligned = (bytes + (ALIGNMENT - 1)) & ~(ALIGNMENT - 1);
        if (persistent) {
            return stagePersistent(srcAddress, bytes, aligned);
        }
        return stageOrphan(srcAddress, bytes);
    }

    private static boolean init() {
        initialized = true;
        if (GpuCapabilities.softwareRenderer()) {
            disabled = true;
            return false;
        }
        var caps = GL.getCapabilities();
        int prevPbo = GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING);
        GpuCapabilities.clearGlErrors();
        buffer = GL15.glGenBuffers();
        GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, buffer);
        try {
            if (caps.OpenGL44 || caps.GL_ARB_buffer_storage) {
                int flags = GL30.GL_MAP_WRITE_BIT | GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT;
                GL44.glBufferStorage(GL21.GL_PIXEL_UNPACK_BUFFER, TOTAL_BYTES, flags);
                ByteBuffer mapped = GL11.glGetError() == GL11.GL_NO_ERROR
                        ? GL30.glMapBufferRange(GL21.GL_PIXEL_UNPACK_BUFFER, 0, TOTAL_BYTES, flags) : null;
                if (mapped != null && GL11.glGetError() == GL11.GL_NO_ERROR) {
                    mappedAddress = MemoryUtil.memAddress(mapped);
                    persistent = true;
                    segment = 0;
                    cursor = 0;
                    return true;
                }
                // Storage may be immutable; recreate a mutable buffer for orphan fallback.
                GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
                GL15.glDeleteBuffers(buffer);
                buffer = GL15.glGenBuffers();
                GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, buffer);
                GpuCapabilities.clearGlErrors();
            }
            GL15.glBufferData(GL21.GL_PIXEL_UNPACK_BUFFER, SEGMENT_BYTES, GL15.GL_STREAM_DRAW);
            if (GL11.glGetError() != GL11.GL_NO_ERROR) {
                GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
                GL15.glDeleteBuffers(buffer);
                buffer = 0;
                disabled = true;
                return false;
            }
            persistent = false;
            return true;
        } finally {
            GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, prevPbo);
        }
    }

    private static long stagePersistent(long srcAddress, int bytes, int aligned) {
        if (cursor + aligned > SEGMENT_BYTES) {
            int next = (segment + 1) % SEGMENTS;
            if (!isFree(next)) {
                return -1L; // never overwrite in-flight GPU memory; it is uploaded directly, and this segment stays the current one
            }
            fences[segment] = new GlFence();
            segment = next;
            cursor = 0;
        }
        long offset = (long) segment * SEGMENT_BYTES + cursor;
        MemoryUtil.memCopy(srcAddress, mappedAddress + offset, bytes);
        cursor += aligned;
        return offset;
    }

    /** Whether the GPU is done with a segment. */
    private static boolean isFree(int next) {
        if (fences[next] == null) {
            return true;
        }
        GlFence.State state = fences[next].state(late ? 0L : FENCE_TIMEOUT_NANOS);
        late = state == GlFence.State.BUSY;
        disabled |= state == GlFence.State.FAILED; // nothing says when the GPU is done with any of it
        return state == GlFence.State.DONE;
    }

    private static long stageOrphan(long srcAddress, int bytes) {
        GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, buffer);
        try {
            GL15.glBufferData(GL21.GL_PIXEL_UNPACK_BUFFER, bytes, GL15.GL_STREAM_DRAW);
            ByteBuffer mapped = GL30.glMapBufferRange(GL21.GL_PIXEL_UNPACK_BUFFER, 0, bytes,
                    GL30.GL_MAP_WRITE_BIT | GL30.GL_MAP_INVALIDATE_BUFFER_BIT | GL30.GL_MAP_UNSYNCHRONIZED_BIT);
            if (mapped == null) {
                disabled = true; // and it would not be the next time
                return -1L;
            }
            MemoryUtil.memCopy(srcAddress, MemoryUtil.memAddress(mapped), bytes);
            boolean ok = GL15.glUnmapBuffer(GL21.GL_PIXEL_UNPACK_BUFFER);
            return ok ? 0L : -1L;
        } finally {
            GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
        }
    }

    /** Frees the GL buffer and fences (render thread). */
    static void release() {
        for (int i = 0; i < SEGMENTS; i++) {
            GlFence.delete(fences[i]);
            fences[i] = null;
        }
        if (buffer != 0) {
            if (persistent && mappedAddress != 0L) {
                int prevPbo = GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING);
                GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, buffer);
                GL15.glUnmapBuffer(GL21.GL_PIXEL_UNPACK_BUFFER);
                GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, prevPbo);
            }
            GL15.glDeleteBuffers(buffer);
            buffer = 0;
        }
        mappedAddress = 0L;
        persistent = false;
        initialized = false;
        disabled = false;
        blocksWork = false;
        texelsWork = false;
        segment = 0;
        cursor = 0;
        late = false;
    }
}
