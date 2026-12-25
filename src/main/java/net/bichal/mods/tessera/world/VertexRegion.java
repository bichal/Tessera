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
        static final PointerBuffer ZEROS = BufferUtils.createPointerBuffer(8 * 8 * 8);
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

    /**
     * Only the staging store is orphaned: copies into the region follow earlier draws in the same stream of commands. Leaves no
     * vertex array bound.
     *
     * @return the first vertex of the mesh
     */
    int upload(int staging, ByteBuffer data) {
        int stride = quads.stride(), count = data.remaining() / stride, indices = count / 4 * 6;
        int first = ranges.take(count);
        changed = System.nanoTime();
        try {
            if (ranges.end() > capacity) {
                resize(Math.max(ranges.end(), Math.max(LEAST, capacity + capacity / 2)), indices);
            } else if (!quads.hasIndices(indices)) {
                GL32C.glBindVertexArray(array);
                quads.bindIndices(indices);
                GL32C.glBindVertexArray(0);
            }
            GL32C.glBindBuffer(GL32C.GL_COPY_READ_BUFFER, staging);
            GL32C.glBufferData(GL32C.GL_COPY_READ_BUFFER, data, GL32C.GL_STREAM_DRAW);
            GL32C.glBindBuffer(GL32C.GL_COPY_WRITE_BUFFER, vertices);
            GL32C.glCopyBufferSubData(GL32C.GL_COPY_READ_BUFFER, GL32C.GL_COPY_WRITE_BUFFER, 0L, (long) first * stride, data.remaining());
            return first;
        } catch (RuntimeException | LinkageError e) {
            ranges.release(first, count);
            throw e;
        }
    }

    /** Moves the store to one of another size. The only thing here that can run out of memory, so it is checked. */
    private void resize(int size, int indices) {
        int stride = quads.stride(), buffer = GL32C.glGenBuffers(), vao = GL32C.glGenVertexArrays();
        try {
            GlState.clearErrors();
            GL32C.glBindBuffer(GL32C.GL_COPY_WRITE_BUFFER, buffer);
            GL32C.glBufferData(GL32C.GL_COPY_WRITE_BUFFER, (long) size * stride, GL32C.GL_STATIC_DRAW);
            check();
            if (vertices != 0) {
                GL32C.glBindBuffer(GL32C.GL_COPY_READ_BUFFER, vertices);
                GL32C.glCopyBufferSubData(GL32C.GL_COPY_READ_BUFFER, GL32C.GL_COPY_WRITE_BUFFER, 0L, 0L, (long) Math.min(capacity, size) * stride);
            }
            GL32C.glBindVertexArray(vao);
            GL32C.glBindBuffer(GL32C.GL_ARRAY_BUFFER, buffer);
            quads.attributes();
            quads.bindIndices(indices);
            check();
        } catch (RuntimeException | LinkageError e) {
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
        resize(needed, 6);
        return true;
    }

    int capacity() {
        return capacity;
    }

    void draw(RegionCommands.Group<VertexRegion> group, int indexType) {
        GL32C.glBindVertexArray(array);
        GL32C.glMultiDrawElementsBaseVertex(GL32C.GL_TRIANGLES, group.counts, indexType, Indices.ZEROS, group.bases);
    }

    /** Only when somebody wants to use one section's own buffer again. */
    void read(int first, ByteBuffer data) {
        GL32C.glBindBuffer(GL32C.GL_COPY_READ_BUFFER, vertices);
        GL32C.glGetBufferSubData(GL32C.GL_COPY_READ_BUFFER, (long) first * quads.stride(), data);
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
