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
            for (int previous : new int[]{0, array}) {
                glBindVertexArray(previous);
                int[] scratch = new int[1];
                assertThrows(IllegalStateException.class, () -> RegionArena.withUploadArray(() -> {
                    scratch[0] = glGetInteger(GL_VERTEX_ARRAY_BINDING);
                    assertNotEquals(0, scratch[0]);
                    assertNotEquals(previous, scratch[0]);
                    glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, 0);
                    glBindBuffer(GL_ARRAY_BUFFER, 0);
                    throw new IllegalStateException("simulated failure creating an index buffer");
                }));
                assertFalse(glIsVertexArray(scratch[0]));
                assertEquals(previous, glGetInteger(GL_VERTEX_ARRAY_BINDING));
                assertEquals(buffer, glGetInteger(GL_ARRAY_BUFFER_BINDING));
            }
            assertEquals(buffer, glGetInteger(GL_ELEMENT_ARRAY_BUFFER_BINDING));
            sequentialIndicesAcrossGrowth();
            failedGrowthKeepsOldStore(buffer);
            sortedRoundTripAndUpdate(buffer);
            uboRangeMultiDraw(buffer);
            glDeleteVertexArrays(array);
            glDeleteBuffers(buffer);
            assertEquals(GL_NO_ERROR, glGetError());
        } finally {
            GL.setCapabilities(null);
            glfwDestroyWindow(window);
            glfwTerminate();
        }
    }

    private static void sequentialIndicesAcrossGrowth() {
        int vao = glGenVertexArrays();
        glBindVertexArray(vao);
        int id;
        try (RegionArena.QuadIndices indices = new RegionArena.QuadIndices()) {
            int lastShort = 65536 / 4 * 6;
            indices.bind(lastShort);
            id = glGetInteger(GL_ELEMENT_ARRAY_BUFFER_BINDING);
            assertEquals(GL_UNSIGNED_SHORT, indices.type());
            assertEquals(lastShort * 2, glGetBufferParameteri(GL_ELEMENT_ARRAY_BUFFER, GL_BUFFER_SIZE));
            glEnable(-1);
            assertThrows(IllegalStateException.class, () -> indices.bind(lastShort + 6));
            assertFalse(indices.hasStorage(lastShort + 6));
            assertEquals(GL_UNSIGNED_SHORT, indices.type());
            indices.bind(lastShort + 6);
            assertEquals(id, glGetInteger(GL_ELEMENT_ARRAY_BUFFER_BINDING));
            assertEquals(GL_UNSIGNED_INT, indices.type());
            int[] quad = new int[6];
            glGetBufferSubData(GL_ELEMENT_ARRAY_BUFFER, (long) lastShort * 4, quad);
            assertArrayEquals(new int[]{65536, 65537, 65538, 65538, 65539, 65536}, quad);
            assertThrows(IllegalArgumentException.class, () -> indices.bind(Integer.MAX_VALUE));
        } finally {
            glDeleteVertexArrays(vao);
        }
        assertFalse(glIsBuffer(id));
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

    /** Verifies per-region UBO range binding (as in 1.21.6–1.21.11 ChunkSection/DynamicTransforms) with VertexRegion multi-draw. */
    private static void uboRangeMultiDraw(int staging) {
        String vs = """
                #version 150
                in vec3 Position;
                layout(std140) uniform RegionBlock {
                    vec2 Offset;
                    float Vis;
                };
                out float vVis;
                void main() {
                    gl_Position = vec4(Position.xy + Offset, 0.0, 1.0);
                    vVis = Vis;
                }
                """;
        String fs = """
                #version 150
                in float vVis;
                out vec4 color;
                void main() {
                    color = vec4(vVis, 0.0, 0.0, 1.0);
                }
                """;
        int align = Math.max(16, glGetInteger(GL_UNIFORM_BUFFER_OFFSET_ALIGNMENT));
        int blockSize = ((16 + align - 1) / align) * align;
        int ubo = glGenBuffers();
        int indices = glGenBuffers();
        int tex = glGenTextures();
        int fbo = glGenFramebuffers();
        var program = new net.bichal.mods.tessera.compress.gpu.GpuProgram("ubo check", vs, fs, "color", "Position");
        VertexRegion.Quads quads = new VertexRegion.Quads() {
            public int stride() { return 12; }
            public boolean hasIndices(int count) { return true; }
            public void attributes() {
                glEnableVertexAttribArray(0);
                glVertexAttribPointer(0, 3, GL_FLOAT, false, 12, 0L);
            }
            public void bindIndices(int count) {
                glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, indices);
            }
        };
        try (var state = new net.bichal.mods.tessera.compress.gpu.GlState(false);
             var region = new VertexRegion(0, 0, 0, quads);
             var stack = org.lwjgl.system.MemoryStack.stackPush()) {
            glBindBuffer(GL_COPY_WRITE_BUFFER, indices);
            glBufferData(GL_COPY_WRITE_BUFFER, stack.shorts((short) 0, (short) 1, (short) 2, (short) 2, (short) 3, (short) 0), GL_STATIC_DRAW);
            var uboData = org.lwjgl.BufferUtils.createByteBuffer(blockSize * 2);
            // Slice 0: lower-left quadrant, vis = 1.0
            uboData.putFloat(0, -1f).putFloat(4, -1f).putFloat(8, 1.0f);
            // Slice 1: upper-right quadrant, vis = 0.5
            uboData.putFloat(blockSize, 0f).putFloat(blockSize + 4, 0f).putFloat(blockSize + 8, 0.5f);
            glBindBuffer(GL_UNIFORM_BUFFER, ubo);
            glBufferData(GL_UNIFORM_BUFFER, uboData, GL_STATIC_DRAW);

            var quad = stack.floats(0, 0, 0, 1, 0, 0, 1, 1, 0, 0, 1, 0);
            var quadBytes = org.lwjgl.BufferUtils.createByteBuffer(48);
            quadBytes.asFloatBuffer().put(quad);
            int first = region.upload(staging, quadBytes);
            var cmds = new RegionCommands<VertexRegion>();
            cmds.add(region, first, 6);

            glBindTexture(GL_TEXTURE_2D, tex);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, 8, 8, 0, GL_RGBA, GL_UNSIGNED_BYTE, 0L);
            glBindFramebuffer(GL_FRAMEBUFFER, fbo);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex, 0);
            assertEquals(GL_FRAMEBUFFER_COMPLETE, glCheckFramebufferStatus(GL_FRAMEBUFFER));
            glViewport(0, 0, 8, 8);
            glClearBufferfv(GL_COLOR, 0, stack.floats(0, 0, 0, 0));

            program.use();
            int progId = glGetInteger(GL_CURRENT_PROGRAM);
            int blockIdx = glGetUniformBlockIndex(progId, "RegionBlock");
            assertNotEquals(GL_INVALID_INDEX, blockIdx);
            glUniformBlockBinding(progId, blockIdx, 0);

            glBindBufferRange(GL_UNIFORM_BUFFER, 0, ubo, 0, blockSize);
            region.draw(cmds.get(0), GL_UNSIGNED_SHORT);
            glBindBufferRange(GL_UNIFORM_BUFFER, 0, ubo, blockSize, blockSize);
            region.draw(cmds.get(0), GL_UNSIGNED_SHORT);
            glBindVertexArray(0);
            RepeatedBinds.invalidate();

            var pixels = stack.malloc(8 * 8 * 4);
            glReadPixels(0, 0, 8, 8, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
            assertEquals(GL_NO_ERROR, glGetError());
            // Lower-left (x=1,y=1) should be ~255; upper-right (x=6,y=6) should be ~128; upper-left (x=1,y=6) should be 0.
            assertEquals(255, pixels.get((1 + 1 * 8) * 4) & 0xFF);
            int mid = pixels.get((6 + 6 * 8) * 4) & 0xFF;
            assertTrue(mid >= 126 && mid <= 129, "expected ~128 for vis=0.5, got " + mid);
            assertEquals(0, pixels.get((1 + 6 * 8) * 4) & 0xFF);
        } finally {
            program.delete();
            glDeleteBuffers(new int[]{ubo, indices});
            glDeleteFramebuffers(fbo);
            glDeleteTextures(tex);
        }
    }
}
//?}
