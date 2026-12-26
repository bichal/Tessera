//? <26.3 {
package net.bichal.mods.tessera.world;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.lwjgl.opengl.GL;

import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL32C.*;

/** Run with TESSERA_TEST_GL=1 on a display or under Xvfb. The game carries GLFW up to 26.2. */
@EnabledIfEnvironmentVariable(named = "TESSERA_TEST_GL", matches = "1")
class RegionCheckTest {

    @Test
    void preservesCallerStateInCoreProfile() {
        assertTrue(glfwInit());
        glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 2);
        glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE);
        glfwWindowHint(GLFW_OPENGL_FORWARD_COMPAT, GLFW_TRUE);
        long window = glfwCreateWindow(16, 16, "terrain", 0, 0);
        try {
            assertNotEquals(0, window);
            glfwMakeContextCurrent(window);
            GL.createCapabilities();
            int array = glGenVertexArrays();
            glBindVertexArray(array);
            int buffer = glGenBuffers();
            for (int target : new int[]{GL_ARRAY_BUFFER, GL_ELEMENT_ARRAY_BUFFER, GL_COPY_READ_BUFFER,
                    GL_COPY_WRITE_BUFFER, GL_PIXEL_PACK_BUFFER, GL_PIXEL_UNPACK_BUFFER}) {
                glBindBuffer(target, buffer);
            }
            glEnable(GL_SCISSOR_TEST);
            glEnablei(GL_BLEND, 0);
            glColorMaski(1, false, true, false, true);
            glPixelStorei(GL_PACK_SKIP_ROWS, 7);
            glActiveTexture(GL_TEXTURE3);
            glViewport(1, 2, 3, 4);
            assertEquals(GL_NO_ERROR, glGetError());
            assertNull(RegionCheck.run());
            assertEquals(GL_NO_ERROR, glGetError());
            assertEquals(array, glGetInteger(GL_VERTEX_ARRAY_BINDING));
            for (int binding : new int[]{GL_ARRAY_BUFFER_BINDING, GL_ELEMENT_ARRAY_BUFFER_BINDING, GL_COPY_READ_BUFFER,
                    GL_COPY_WRITE_BUFFER, GL_PIXEL_PACK_BUFFER_BINDING, GL_PIXEL_UNPACK_BUFFER_BINDING}) {
                assertEquals(buffer, glGetInteger(binding), Integer.toHexString(binding));
            }
            assertTrue(glIsEnabled(GL_SCISSOR_TEST));
            assertTrue(glIsEnabledi(GL_BLEND, 0));
            assertFalse(glIsEnabledi(GL_BLEND, 1));
            int[] values = new int[4];
            glGetIntegeri_v(GL_COLOR_WRITEMASK, 1, values);
            assertArrayEquals(new int[]{0, 1, 0, 1}, values);
            assertEquals(7, glGetInteger(GL_PACK_SKIP_ROWS));
            assertEquals(GL_TEXTURE3, glGetInteger(GL_ACTIVE_TEXTURE));
            glGetIntegerv(GL_VIEWPORT, values);
            assertArrayEquals(new int[]{1, 2, 3, 4}, values);
            failedGrowthKeepsOldStore(buffer);
            sortedRoundTripAndUpdate(buffer);
            glDeleteVertexArrays(array);
            glDeleteBuffers(buffer);
            assertEquals(GL_NO_ERROR, glGetError());
        } finally {
            GL.setCapabilities(null);
            glfwDestroyWindow(window);
            glfwTerminate();
        }
    }

    private static void failedGrowthKeepsOldStore(int staging) {
        class Quads implements VertexRegion.Quads {
            boolean fail;

            public int stride() { return 12; }
            public void attributes() {}
            public boolean hasIndices(int count) { return false; }
            public void bindIndices(int count) {
                assertNotEquals(0, glGetInteger(GL_VERTEX_ARRAY_BINDING));
                if (fail) {
                    throw new IllegalStateException("simulated map failure");
                }
            }
        }
        var quads = new Quads();
        try (VertexRegion region = new VertexRegion(0, 0, 0, quads)) {
            var mesh = org.lwjgl.BufferUtils.createByteBuffer(48).putFloat(0, 17f);
            assertEquals(0, region.upload(staging, mesh));
            quads.fail = true;
            assertThrows(IllegalStateException.class, () -> region.upload(staging, mesh));
            assertEquals(0, glGetInteger(GL_VERTEX_ARRAY_BINDING));
            var large = org.lwjgl.BufferUtils.createByteBuffer(4096 * 12);
            assertThrows(IllegalStateException.class, () -> region.upload(staging, large));
            assertEquals(0, glGetInteger(GL_VERTEX_ARRAY_BINDING));
            assertEquals(4096, region.capacity());
            mesh.putFloat(0, 0);
            region.read(0, mesh);
            assertEquals(17f, mesh.getFloat(0));
            assertTrue(region.release(0, 4));
        }
    }

    private static void sortedRoundTripAndUpdate(int staging) {
        VertexRegion.Quads quads = new VertexRegion.Quads() {
            public int stride() { return 12; }
            public void attributes() {}
            public boolean hasIndices(int count) { return true; }
            public void bindIndices(int count) {}
        };
        try (VertexRegion region = new VertexRegion(0, 0, 0, quads)) {
            var vertices = org.lwjgl.BufferUtils.createByteBuffer(48).putFloat(0, 23f);
            var indices = org.lwjgl.BufferUtils.createByteBuffer(12);
            indices.putShort(0, (short) 0).putShort(2, (short) 1).putShort(4, (short) 2)
                    .putShort(6, (short) 2).putShort(8, (short) 3).putShort(10, (short) 0);
            long slot = region.uploadSorted(staging, vertices, indices);
            assertTrue(slot >= 0);
            assertEquals(4096, region.capacity());
            assertEquals(4096, region.indexCapacity());

            // Cross the 16-bit limit, grow both stores once more, then give the tail back.
            int count = 65540, words = count / 4 * 6;
            var large = org.lwjgl.BufferUtils.createByteBuffer(count * 12).putFloat(0, -17f);
            var wide = org.lwjgl.BufferUtils.createByteBuffer(words * 4).putInt(0, 65539);
            long second = region.uploadSorted(staging, large, wide);
            assertEquals(4, VertexRegion.vertexFirst(second));
            assertEquals(3, VertexRegion.indexFirst(second));
            long tail = region.uploadSorted(staging, large, wide);
            assertFalse(region.release(VertexRegion.vertexFirst(tail), count, VertexRegion.indexFirst(tail), words));
            assertTrue(region.trim(System.nanoTime(), 0));
            assertTrue(region.trim(System.nanoTime(), 0));
            assertFalse(region.trim(System.nanoTime(), 0));
            assertEquals(count + 4, region.capacity());
            assertEquals(words + 3, region.indexCapacity());
            var head = org.lwjgl.BufferUtils.createByteBuffer(4);
            region.read(VertexRegion.vertexFirst(second), head);
            assertEquals(-17f, head.getFloat(0));
            region.readIndices(VertexRegion.indexFirst(second), head);
            assertEquals(65539, head.getInt(0));
            wide.putInt(0, 65537);
            region.updateIndices(staging, VertexRegion.indexFirst(second), wide);
            var updated = org.lwjgl.BufferUtils.createByteBuffer(12);
            updated.putShort(0, (short) 3).putShort(2, (short) 2).putShort(4, (short) 1)
                    .putShort(6, (short) 1).putShort(8, (short) 0).putShort(10, (short) 3);
            region.updateIndices(staging, VertexRegion.indexFirst(slot), updated);
            var readVerts = org.lwjgl.BufferUtils.createByteBuffer(48);
            var readIdx = org.lwjgl.BufferUtils.createByteBuffer(12);
            region.read(VertexRegion.vertexFirst(slot), readVerts);
            region.readIndices(VertexRegion.indexFirst(slot), readIdx);
            assertEquals(23f, readVerts.getFloat(0));
            for (int i = 0; i < 6; i++) {
                assertEquals(updated.getShort(i * 2), readIdx.getShort(i * 2));
            }
            region.readIndices(VertexRegion.indexFirst(second), head);
            assertEquals(65537, head.getInt(0));
            assertFalse(region.release(VertexRegion.vertexFirst(second), count, VertexRegion.indexFirst(second), words));
            assertTrue(region.release(VertexRegion.vertexFirst(slot), 4, VertexRegion.indexFirst(slot), 3));
        }
    }
}
//?}
