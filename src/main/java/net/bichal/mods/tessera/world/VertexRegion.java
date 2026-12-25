package net.bichal.mods.tessera.world;

import net.bichal.mods.tessera.compress.gpu.GlState;
import org.lwjgl.BufferUtils;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opengl.GL32C;

import java.nio.ByteBuffer;

/**
 * One store for all the opaque meshes in a cube of eight sections a side, so that they are drawn with one call. Only the render
 * thread uses it. Nothing here asks the driver for its state while the world loads: with a thread of its own, it would have to
 * stop and catch up for each section.
 */
final class VertexRegion implements AutoCloseable {

    static final int MASK = 127;
    /** The least a store is made for, in vertices. */
    private static final int LEAST = 4096;

    // Every section starts at the beginning of the same index buffer. Only its base vertex differs.
    private static final class Indices {
        static PointerBuffer zeros = BufferUtils.createPointerBuffer(8 * 8 * 8);
    }

    /** A second pass can supply the same section more than once, even in a full region. */
    static PointerBuffer offsets(int count) {
        if (count > Indices.zeros.capacity()) {
            Indices.zeros = BufferUtils.createPointerBuffer(count);
        }
        return Indices.zeros;
    }

    /** What the vertices are, and the indices that make quads of them, which other things grow and share. */
    interface Quads {
        int stride();

        /** Sets the attributes up for the buffer and the array that are bound. */
        void attributes();

        boolean hasIndices(int count);

        /** Binds the index buffer to the array that is bound, with at least this many. */
        void bindIndices(int count);
    }

    final int x, y, z;
    private final Quads quads;
    private final VertexRanges ranges = new VertexRanges();
    private int vertices, array, capacity;
    private long changed = System.nanoTime();

    VertexRegion(int x, int y, int z, Quads quads) {
        this.x = x & ~MASK;
        this.y = y & ~MASK;
        this.z = z & ~MASK;
        this.quads = quads;
    }

    /** The same translation for every vertex, after the last vertex consumer has finished with it. */
    static void translate(ByteBuffer data, int stride, int x, int y, int z) {
        for (int i = data.position(); i < data.limit(); i += stride) {
            data.putFloat(i, data.getFloat(i) + x);
            data.putFloat(i + 4, data.getFloat(i + 4) + y);
            data.putFloat(i + 8, data.getFloat(i + 8) + z);
        }
    }

    /** Keep byte offsets representable even on a driver with signed 32 bit buffer sizes. */
    static int growth(int capacity, int end, int stride) {
        int limit = Integer.MAX_VALUE / stride;
        if (end > limit) {
            return 0;
        }
        return Math.min(limit, Math.max(end, Math.max(LEAST, capacity + capacity / 2)));
    }

    /**
     * Only the staging store is orphaned: copies into the region follow earlier draws in the same stream of commands. Leaves no
     * vertex array bound.
     *
     * @return the first vertex of the mesh, or -1 if the section needs a buffer of its own
     */
    int upload(int staging, ByteBuffer data) {
        int stride = quads.stride(), count = data.remaining() / stride, indices = count / 4 * 6;
        int first = ranges.take(count);
        changed = System.nanoTime();
        try {
            if (ranges.end() > capacity) {
                int size = growth(capacity, ranges.end(), stride);
                if (size == 0) {
                    ranges.release(first, count);
                    return -1;
                }
                resize(size, indices);
            } else if (!quads.hasIndices(indices)) {
                GlState.clearErrors();
                GL32C.glBindVertexArray(array);
                try {
                    quads.bindIndices(indices);
                    check();
                } finally {
                    GL32C.glBindVertexArray(0);
                }
            }
            GL32C.glBindBuffer(GL32C.GL_COPY_READ_BUFFER, staging);
            GL32C.glBufferData(GL32C.GL_COPY_READ_BUFFER, data, GL32C.GL_STREAM_DRAW);
            GL32C.glBindBuffer(GL32C.GL_COPY_WRITE_BUFFER, vertices);
            GL32C.glCopyBufferSubData(GL32C.GL_COPY_READ_BUFFER, GL32C.GL_COPY_WRITE_BUFFER, 0L, (long) first * stride, data.remaining());
            return first;
        } catch (RuntimeException | Error e) {
            ranges.release(first, count);
            throw e;
        }
    }

    /** Moves the store to one of another size. Keep the old store until its replacement is complete. */
    private void resize(int size, int indices) {
        int stride = quads.stride(), buffer = 0, vao = 0;
        try {
            GlState.clearErrors(); // those of other mods are not ours
            buffer = GL32C.glGenBuffers();
            vao = GL32C.glGenVertexArrays();
            if (buffer == 0 || vao == 0) {
                throw new IllegalStateException("No terrain buffer or vertex array available");
            }
            GL32C.glBindBuffer(GL32C.GL_COPY_WRITE_BUFFER, buffer);
            GL32C.glBufferData(GL32C.GL_COPY_WRITE_BUFFER, (long) size * stride, GL32C.GL_STATIC_DRAW);
            check();
            if (vertices != 0) {
                GL32C.glBindBuffer(GL32C.GL_COPY_READ_BUFFER, vertices);
                GL32C.glCopyBufferSubData(GL32C.GL_COPY_READ_BUFFER, GL32C.GL_COPY_WRITE_BUFFER, 0L, 0L, (long) Math.min(capacity, size) * stride);
            }
            GL32C.glBindVertexArray(vao);
            GL32C.glBindBuffer(GL32C.GL_ARRAY_BUFFER, buffer);
            check();
            quads.attributes();
            quads.bindIndices(indices);
            check();
        } catch (RuntimeException | Error e) {
            GL32C.glDeleteVertexArrays(vao);
            GL32C.glDeleteBuffers(buffer);
            throw e;
        } finally {
            GL32C.glBindVertexArray(0);
            GL32C.glBindBuffer(GL32C.GL_ARRAY_BUFFER, 0);
        }
        close();
        array = vao;
        vertices = buffer;
        capacity = size;
    }

    /** Gives back the space that growing left, once nothing has changed for a while. Leaves no vertex array bound if it does. */
    boolean trim(long now, long idle) {
        int needed = Math.max(LEAST, ranges.end());
        if (now - changed < idle || capacity - needed <= capacity / 8) {
            return false;
        }
        int read = GL32C.glGetInteger(GL32C.GL_COPY_READ_BUFFER);
        int write = GL32C.glGetInteger(GL32C.GL_COPY_WRITE_BUFFER);
        int previous = GL32C.glGetInteger(GL32C.GL_ARRAY_BUFFER_BINDING);
        int old = vertices;
        try {
            resize(needed, 6);
            return true;
        } finally {
            GL32C.glBindBuffer(GL32C.GL_COPY_READ_BUFFER, read == old ? vertices : read);
            GL32C.glBindBuffer(GL32C.GL_COPY_WRITE_BUFFER, write == old ? vertices : write);
            GL32C.glBindBuffer(GL32C.GL_ARRAY_BUFFER, previous == old ? vertices : previous);
        }
    }

    int capacity() {
        return capacity;
    }

    void draw(RegionCommands.Group<VertexRegion> group, int indexType) {
        GL32C.glBindVertexArray(array);
        GL32C.glMultiDrawElementsBaseVertex(GL32C.GL_TRIANGLES, group.counts, indexType, offsets(group.counts.remaining()), group.bases);
    }

    /** Only when somebody wants to use one section's own buffer again. */
    void read(int first, ByteBuffer data) {
        int previous = GL32C.glGetInteger(GL32C.GL_COPY_READ_BUFFER);
        try {
            GlState.clearErrors();
            GL32C.glBindBuffer(GL32C.GL_COPY_READ_BUFFER, vertices);
            GL32C.glGetBufferSubData(GL32C.GL_COPY_READ_BUFFER, (long) first * quads.stride(), data);
            check();
        } finally {
            GL32C.glBindBuffer(GL32C.GL_COPY_READ_BUFFER, previous);
        }
    }

    boolean release(int first, int count) {
        ranges.release(first, count);
        return ranges.end() == 0;
    }

    static void check() {
        int error = GL32C.glGetError();
        if (error != GL32C.GL_NO_ERROR) {
            throw new IllegalStateException("OpenGL error 0x" + Integer.toHexString(error) + " drawing terrain");
        }
    }

    @Override
    public void close() {
        if (array != 0) {
            GL32C.glDeleteVertexArrays(array);
            GL32C.glDeleteBuffers(vertices);
            array = vertices = capacity = 0;
        }
    }
}
