package net.bichal.mods.tessera.world;

import net.bichal.mods.tessera.compress.gpu.GlState;
import org.lwjgl.BufferUtils;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opengl.GL32C;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;

/**
 * One store for all the meshes in a cube of eight sections a side, so that they are drawn with one call per layer. Sequential
 * layers share the game's quad indices; translucent sections also share one sorted index buffer per region, updated in place
 * through the staging buffer whenever the game resorts a section. Only the render thread uses it. Nothing here asks the driver
 * for its state while the world loads: with a thread of its own, it would have to stop and catch up for each section.
 */
final class VertexRegion implements AutoCloseable {

    static final int MASK = 127;
    /** The least a store is made for, in vertices (or 4-byte words for sorted indices). */
    private static final int LEAST = 4096;

    // Every sequential section starts at the beginning of the same index buffer. Only its base vertex differs.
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

    static int vertexFirst(long slot) {
        return (int) (slot >>> 32);
    }

    static int indexFirst(long slot) {
        return (int) slot;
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

    final int x, y, z, slot;
    private final Quads quads;
    private final VertexRanges ranges = new VertexRanges();
    private final VertexRanges indexRanges = new VertexRanges();
    private int vertices, array, capacity;
    private int sortedIndices, sortedArray, indexCapacity;
    private long changed = System.nanoTime();

    VertexRegion(int x, int y, int z, Quads quads) {
        this(x, y, z, 0, quads);
    }

    VertexRegion(int x, int y, int z, int slot, Quads quads) {
        this.x = x & ~MASK;
        this.y = y & ~MASK;
        this.z = z & ~MASK;
        this.slot = slot;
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

    private static void copy(int staging, ByteBuffer data, int target, long offset) {
        GL32C.glBindBuffer(GL32C.GL_COPY_READ_BUFFER, staging);
        GL32C.glBufferData(GL32C.GL_COPY_READ_BUFFER, data, GL32C.GL_STREAM_DRAW);
        GL32C.glBindBuffer(GL32C.GL_COPY_WRITE_BUFFER, target);
        GL32C.glCopyBufferSubData(GL32C.GL_COPY_READ_BUFFER, GL32C.GL_COPY_WRITE_BUFFER, 0L, offset, data.remaining());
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
            copy(staging, data, vertices, (long) first * stride);
            return first;
        } catch (RuntimeException | Error e) {
            ranges.release(first, count);
            throw e;
        }
    }

    /**
     * Uploads a translucent mesh's vertices into the shared vertex buffer and its sorted indices into the region's shared index
     * buffer (in 4-byte words, which aligns both unsigned short and unsigned int quad indices).
     *
     * @return {@link #vertexFirst} and {@link #indexFirst} packed in a long, or -1 if the section needs a buffer of its own
     */
    long uploadSorted(int staging, ByteBuffer vertexData, ByteBuffer indexData) {
        int stride = quads.stride(), count = vertexData.remaining() / stride;
        int words = indexData.remaining() / Integer.BYTES;
        if (words <= 0 || indexData.remaining() % Integer.BYTES != 0) {
            throw new IllegalArgumentException("Unaligned sorted index buffer");
        }
        int first = ranges.take(count);
        int indexFirst;
        try {
            indexFirst = indexRanges.take(words);
        } catch (RuntimeException | Error e) {
            ranges.release(first, count);
            throw e;
        }
        changed = System.nanoTime();
        try {
            int newVerts = ranges.end() > capacity ? growth(capacity, ranges.end(), stride) : -1;
            int newWords = indexRanges.end() > indexCapacity ? growth(indexCapacity, indexRanges.end(), Integer.BYTES) : -1;
            if (newVerts == 0 || newWords == 0) {
                indexRanges.release(indexFirst, words);
                ranges.release(first, count);
                return -1L;
            }
            if (newVerts > 0) {
                resize(newVerts, 6);
            }
            if (newWords > 0) {
                resizeIndices(newWords);
            }
            copy(staging, vertexData, vertices, (long) first * stride);
            copy(staging, indexData, sortedIndices, (long) indexFirst * Integer.BYTES);
            return ((long) first << 32) | (indexFirst & 0xFFFFFFFFL);
        } catch (RuntimeException | Error e) {
            indexRanges.release(indexFirst, words);
            ranges.release(first, count);
            throw e;
        }
    }

    /** Replaces a section's sorted indices in place through the orphaned staging buffer: no VAO bind and no driver wait. */
    void updateIndices(int staging, int indexFirst, ByteBuffer data) {
        copy(staging, data, sortedIndices, (long) indexFirst * Integer.BYTES);
    }

    /** Moves the vertex store to one of another size. Keep the old store until its replacement is complete. */
    private void resize(int size, int indices) {
        int stride = quads.stride(), buffer = 0, vao = 0, sortedVao = 0;
        try {
            GlState.clearErrors(); // those of other mods are not ours
            buffer = GL32C.glGenBuffers();
            vao = GL32C.glGenVertexArrays();
            if (sortedIndices != 0) {
                sortedVao = GL32C.glGenVertexArrays();
            }
            if (buffer == 0 || vao == 0 || (sortedIndices != 0 && sortedVao == 0)) {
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
            if (sortedIndices != 0) {
                GL32C.glBindVertexArray(sortedVao);
                GL32C.glBindBuffer(GL32C.GL_ARRAY_BUFFER, buffer);
                quads.attributes();
                GL32C.glBindBuffer(GL32C.GL_ELEMENT_ARRAY_BUFFER, sortedIndices);
                check();
            }
        } catch (RuntimeException | Error e) {
            GL32C.glDeleteVertexArrays(sortedVao);
            GL32C.glDeleteVertexArrays(vao);
            GL32C.glDeleteBuffers(buffer);
            throw e;
        } finally {
            GL32C.glBindVertexArray(0);
            GL32C.glBindBuffer(GL32C.GL_ARRAY_BUFFER, 0);
        }
        if (array != 0) {
            GL32C.glDeleteVertexArrays(array);
            GL32C.glDeleteBuffers(vertices);
        }
        if (sortedArray != 0) {
            GL32C.glDeleteVertexArrays(sortedArray);
        }
        array = vao;
        sortedArray = sortedVao;
        vertices = buffer;
        capacity = size;
    }

    /** Moves the sorted index store to one of another size (in 4-byte words). Keep the old store until complete. */
    private void resizeIndices(int size) {
        int buffer = 0, vao = 0;
        try {
            GlState.clearErrors();
            buffer = GL32C.glGenBuffers();
            vao = GL32C.glGenVertexArrays();
            if (buffer == 0 || vao == 0) {
                throw new IllegalStateException("No terrain index buffer or vertex array available");
            }
            GL32C.glBindBuffer(GL32C.GL_COPY_WRITE_BUFFER, buffer);
            GL32C.glBufferData(GL32C.GL_COPY_WRITE_BUFFER, (long) size * Integer.BYTES, GL32C.GL_STATIC_DRAW);
            check();
            if (sortedIndices != 0) {
                GL32C.glBindBuffer(GL32C.GL_COPY_READ_BUFFER, sortedIndices);
                GL32C.glCopyBufferSubData(GL32C.GL_COPY_READ_BUFFER, GL32C.GL_COPY_WRITE_BUFFER, 0L, 0L,
                        (long) Math.min(indexCapacity, size) * Integer.BYTES);
            }
            GL32C.glBindVertexArray(vao);
            GL32C.glBindBuffer(GL32C.GL_ARRAY_BUFFER, vertices);
            check();
            quads.attributes();
            GL32C.glBindBuffer(GL32C.GL_ELEMENT_ARRAY_BUFFER, buffer);
            check();
        } catch (RuntimeException | Error e) {
            GL32C.glDeleteVertexArrays(vao);
            GL32C.glDeleteBuffers(buffer);
            throw e;
        } finally {
            GL32C.glBindVertexArray(0);
            GL32C.glBindBuffer(GL32C.GL_ARRAY_BUFFER, 0);
        }
        if (sortedArray != 0 || sortedIndices != 0) {
            GL32C.glDeleteVertexArrays(sortedArray);
            GL32C.glDeleteBuffers(sortedIndices);
        }
        sortedArray = vao;
        sortedIndices = buffer;
        indexCapacity = size;
    }

    /** Gives back the space that growing left, once nothing has changed for a while. Leaves no vertex array bound if it does. */
    boolean trim(long now, long idle) {
        if (now - changed < idle) {
            return false;
        }
        if (sortedIndices != 0 && indexRanges.end() == 0) {
            GL32C.glDeleteVertexArrays(sortedArray);
            GL32C.glDeleteBuffers(sortedIndices);
            sortedArray = sortedIndices = indexCapacity = 0;
            return true;
        }
        int needed = Math.max(LEAST, ranges.end());
        if (capacity - needed > capacity / 8) {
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
        if (sortedIndices != 0) {
            int neededIndices = Math.max(LEAST, indexRanges.end());
            if (indexCapacity - neededIndices > indexCapacity / 8) {
                int read = GL32C.glGetInteger(GL32C.GL_COPY_READ_BUFFER);
                int write = GL32C.glGetInteger(GL32C.GL_COPY_WRITE_BUFFER);
                int previous = GL32C.glGetInteger(GL32C.GL_ARRAY_BUFFER_BINDING);
                int old = sortedIndices;
                try {
                    resizeIndices(neededIndices);
                    return true;
                } finally {
                    GL32C.glBindBuffer(GL32C.GL_COPY_READ_BUFFER, read == old ? sortedIndices : read);
                    GL32C.glBindBuffer(GL32C.GL_COPY_WRITE_BUFFER, write == old ? sortedIndices : write);
                    GL32C.glBindBuffer(GL32C.GL_ARRAY_BUFFER, previous == old ? sortedIndices : previous);
                }
            }
        }
        return false;
    }

    int capacity() {
        return capacity;
    }

    int indexCapacity() {
        return indexCapacity;
    }

    void draw(RegionCommands.Group<VertexRegion> group, int indexType) {
        GL32C.glBindVertexArray(array);
        GL32C.glMultiDrawElementsBaseVertex(GL32C.GL_TRIANGLES, group.counts, indexType, offsets(group.counts.remaining()), group.bases);
    }

    void drawSorted(IntBuffer counts, PointerBuffer offsets, IntBuffer bases, int indexType) {
        GL32C.glBindVertexArray(sortedArray);
        GL32C.glMultiDrawElementsBaseVertex(GL32C.GL_TRIANGLES, counts, indexType, offsets, bases);
    }

    /** Only when somebody wants to use one section's own buffer again. */
    void read(int first, ByteBuffer data) {
        readBuffer(vertices, (long) first * quads.stride(), data);
    }

    /** Only when somebody wants to use one translucent section's own buffer again. */
    void readIndices(int indexFirst, ByteBuffer data) {
        readBuffer(sortedIndices, (long) indexFirst * Integer.BYTES, data);
    }

    private static void readBuffer(int buffer, long offset, ByteBuffer data) {
        int previous = GL32C.glGetInteger(GL32C.GL_COPY_READ_BUFFER);
        try {
            GlState.clearErrors();
            GL32C.glBindBuffer(GL32C.GL_COPY_READ_BUFFER, buffer);
            GL32C.glGetBufferSubData(GL32C.GL_COPY_READ_BUFFER, offset, data);
            check();
        } finally {
            GL32C.glBindBuffer(GL32C.GL_COPY_READ_BUFFER, previous);
        }
    }

    boolean release(int first, int count) {
        return release(first, count, 0, 0);
    }

    boolean release(int first, int count, int indexFirst, int indexWords) {
        ranges.release(first, count);
        if (indexWords > 0) {
            indexRanges.release(indexFirst, indexWords);
        }
        changed = System.nanoTime();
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
        if (sortedArray != 0 || sortedIndices != 0) {
            GL32C.glDeleteVertexArrays(sortedArray);
            GL32C.glDeleteBuffers(sortedIndices);
            sortedArray = sortedIndices = indexCapacity = 0;
        }
    }
}
