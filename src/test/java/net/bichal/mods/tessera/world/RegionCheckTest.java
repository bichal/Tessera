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
}
//?}
