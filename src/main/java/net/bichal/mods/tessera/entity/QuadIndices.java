//? <26.4 {
package net.bichal.mods.tessera.entity;

//? >=1.21
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.VertexSorting;
import net.bichal.mods.tessera.world.QuadOrder;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteOrder;

/**
 * The order in which the translucent quads of a batch are drawn, from their vertices to the indices in one step. The game makes a
 * vector for the middle of each quad, asks a function for the distance of each, and writes the indices one by one through another.
 */
public final class QuadIndices {

    //? >=1.21 {
    /** What {@code MeshData} is as well. */
    public interface Batch {

        /** False if it has to be sorted as the game does. */
        boolean tessera$sortAtOnce(ByteBufferBuilder target, VertexSorting sorting);
    }
    //?}

    private static final Vector3f ORIGIN = new Vector3f();
    private static final boolean LITTLE_ENDIAN = ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN;

    private QuadIndices() {
    }

    /** Whether it is one of the two ways in which the game sorts what it draws at once: from the eye, or by depth in the interface. */
    public static boolean knows(VertexSorting sorting) {
        return LITTLE_ENDIAN && (sorting == VertexSorting.DISTANCE_TO_ORIGIN || sorting == VertexSorting.ORTHOGRAPHIC_Z);
    }

    /** The game reads a FloatBuffer. Its position offset is a byte count used as a float index. */
    public static boolean supported(int position, int stride, int vertices, int available) {
        return position == 0 && stride >= 12 && (stride & 3) == 0 && vertices >= 0 && (vertices & 3) == 0
                && (long) vertices * stride <= available;
    }

    /**
     * Measures them for {@link #write}. {@code vertices}: where the position of the first vertex is, {@code stride}: bytes from one
     * vertex to the next.
     *
     * @return whether they are in order already, as most of the interface is: then the indices all batches share will do
     */
    public static boolean inOrder(long vertices, int stride, int quads, VertexSorting sorting) {
        if (quads < 2) {
            return true;
        }
        float[] distances = QuadOrder.room(quads);
        boolean depth = sorting == VertexSorting.ORTHOGRAPHIC_Z;
        boolean inOrder = true;
        long third = 2L * stride;
        for (int i = 0; i < quads; i++) {
            long first = vertices + 4L * stride * i;
            float z = (MemoryUtil.memGetFloat(first + 8) + MemoryUtil.memGetFloat(first + third + 8)) / 2.0F;
            distances[i] = depth ? -z : ORIGIN.distanceSquared(
                    (MemoryUtil.memGetFloat(first) + MemoryUtil.memGetFloat(first + third)) / 2.0F,
                    (MemoryUtil.memGetFloat(first + 4) + MemoryUtil.memGetFloat(first + third + 4)) / 2.0F, z);
            inOrder &= i == 0 || Float.compare(distances[i - 1], distances[i]) >= 0;
        }
        return inOrder;
    }

    /** The indices of the quads that were measured last in this thread. */
    public static void write(int quads, long to, boolean ints) {
        int[] order = QuadOrder.farthestFirst(QuadOrder.room(quads), quads);
        // 0, 1, 2 and 2, 3, 0 of each.
        if (ints) {
            for (int quad : order) {
                long at = quad * 4L;
                MemoryUtil.memPutLong(to, at | at + 1 << 32);
                MemoryUtil.memPutLong(to + 8, at + 2 | at + 2 << 32);
                MemoryUtil.memPutLong(to + 16, at + 3 | at << 32);
                to += 24;
            }
        } else {
            for (int quad : order) {
                long at = quad * 4L & 0xFFFF;
                MemoryUtil.memPutLong(to, at | at + 1 << 16 | at + 2 << 32 | at + 2 << 48);
                MemoryUtil.memPutInt(to + 8, (int) (at + 3 | at << 16));
                to += 12;
            }
        }
    }
}
//?}
