//? <26.4 {
package net.bichal.mods.tessera.entity;

import com.mojang.blaze3d.vertex.VertexSorting;
import it.unimi.dsi.fastutil.ints.IntArrays;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.Random;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class QuadIndicesTest {

    private static final int[] CORNERS = {0, 1, 2, 2, 3, 0};

    /** What the game writes. */
    private static int[] game(ByteBuffer vertices, int position, int stride, int quads, boolean depth) {
        float[] distances = new float[quads];
        int[] order = new int[quads];
        for (int i = 0; i < quads; i++) {
            float[] middle = new float[3];
            for (int k = 0; k < 3; k++) {
                int at = position + i * 4 * stride + k * 4;
                middle[k] = (vertices.getFloat(at) + vertices.getFloat(at + 2 * stride)) / 2.0F;
            }
            Vector3f point = new Vector3f(middle[0], middle[1], middle[2]);
            distances[i] = depth ? -point.z() : new Vector3f(0, 0, 0).distanceSquared(point);
            order[i] = i;
        }
        IntArrays.mergeSort(order, (a, b) -> Float.compare(distances[b], distances[a]));
        int[] indices = new int[quads * 6];
        for (int i = 0; i < indices.length; i++) {
            indices[i] = order[i / 6] * 4 + CORNERS[i % 6];
        }
        return indices;
    }

    @Test
    void sameIndicesAsTheGame() {
        Random random = new Random(7);
        for (int quads : new int[]{0, 1, 2, 39, 41, 500, 16384, 20000, 3}) {
            for (int stride : new int[]{24, 28, 32, 36}) {
                for (boolean depth : new boolean[]{false, true}) {
                    boolean ints = quads * 4 >= 65536 || random.nextInt(4) == 0;
                    int position = random.nextInt(2) * 4;
                    int bytes = quads * 6 * (ints ? 4 : 2);
                    ByteBuffer vertices = MemoryUtil.memAlloc(position + quads * 4 * stride + 4);
                    ByteBuffer indices = MemoryUtil.memAlloc(bytes + 1);
                    try {
                        for (int i = 0; i + 4 <= vertices.capacity(); i += 4) {
                            // Many at the same distance: they have to stay in the order they came in.
                            vertices.putFloat(i, quads == 500 ? 1 : quads % 2 == 0 ? random.nextInt(4) - 2 : random.nextFloat() * 90 - 45);
                        }
                        indices.put(bytes, (byte) 99);
                        boolean inOrder = QuadIndices.inOrder(MemoryUtil.memAddress(vertices) + position, stride, quads,
                                depth ? VertexSorting.ORTHOGRAPHIC_Z : VertexSorting.DISTANCE_TO_ORIGIN);
                        QuadIndices.write(quads, MemoryUtil.memAddress(indices), ints);
                        int[] written = new int[quads * 6];
                        for (int i = 0; i < written.length; i++) {
                            written[i] = ints ? indices.getInt(i * 4) : indices.getShort(i * 2) & 0xFFFF;
                        }
                        int[] game = game(vertices, position, stride, quads, depth);
                        assertArrayEquals(game, written, quads + " of " + stride + " bytes");
                        assertEquals(IntStream.range(0, quads * 6).allMatch(i -> game[i] == i / 6 * 4 + CORNERS[i % 6]), inOrder);
                        assertEquals(99, indices.get(bytes));
                    } finally {
                        MemoryUtil.memFree(vertices);
                        MemoryUtil.memFree(indices);
                    }
                }
            }
        }
    }

    @Test
    void onlyWhatTheGameSortsBatchesBy() {
        assertTrue(QuadIndices.knows(VertexSorting.DISTANCE_TO_ORIGIN));
        assertTrue(QuadIndices.knows(VertexSorting.ORTHOGRAPHIC_Z));
        assertFalse(QuadIndices.knows(VertexSorting.byDistance(0, 0, 0)));
    }

    //? >=1.21 && <1.21.10 {
    @Test
    void theGameIndexesThePositionOffsetInFloats() {
        var position = com.mojang.blaze3d.vertex.VertexFormatElement.POSITION;
        var format = com.mojang.blaze3d.vertex.VertexFormat.builder().padding(4).add("Position", position).padding(16).build();
        assertEquals(4, format.getOffset(position));
        try (var store = new com.mojang.blaze3d.vertex.ByteBufferBuilder(1)) {
            var builder = new com.mojang.blaze3d.vertex.BufferBuilder(store,
                    com.mojang.blaze3d.vertex.VertexFormat.Mode.QUADS, format);
            for (int i = 0; i < 8; i++) {
                builder.addVertex(0, 0, 0);
            }
            try (var mesh = builder.buildOrThrow()) {
                ByteBuffer bytes = mesh.vertexBuffer();
                for (int i = 0; i < 8; i++) {
                    // Two possible position offsets. The orders are opposites.
                    bytes.putFloat(i * 32 + 4, i);
                    bytes.putLong(i * 32 + 8, 0);
                    bytes.putFloat(i * 32 + 16, 8 - i);
                    bytes.putLong(i * 32 + 20, 0);
                }
                mesh.sortQuads(store, VertexSorting.DISTANCE_TO_ORIGIN);
                assertEquals(0, mesh.indexBuffer().getShort(0));
                assertFalse(QuadIndices.supported(format.getOffset(position), 32, 8, 256));
            }
        }
    }
    //?}

    @Test
    void requireWholeQuadsWithRoomForEveryPosition() {
        assertTrue(QuadIndices.supported(0, 32, 8, 256));
        assertFalse(QuadIndices.supported(0, 32, 8, 255));
        assertFalse(QuadIndices.supported(0, 8, 8, 64));
        assertFalse(QuadIndices.supported(0, 13, 8, 104));
        assertFalse(QuadIndices.supported(0, 32, 7, 256));
        assertFalse(QuadIndices.supported(0, 32, 1 << 29, 256));
    }
}
//?}
