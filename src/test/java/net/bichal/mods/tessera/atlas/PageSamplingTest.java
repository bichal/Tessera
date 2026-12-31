//? if =1.21.1 {
package net.bichal.mods.tessera.atlas;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.lwjgl.opengl.GL;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL42C.*;

class PageSamplingTest {
    private static int compile(int stage, String source) {
        int shader = glCreateShader(stage);
        glShaderSource(shader, source);
        glCompileShader(shader);
        assertEquals(GL_TRUE, glGetShaderi(shader, GL_COMPILE_STATUS), glGetShaderInfoLog(shader));
        return shader;
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "TESSERA_GL_TEST", matches = "1")
    void sampleLiveAndStaticPages() {
        assertEquals(256, PagedBlocks.SIDE, "Run with -Dtessera.pageSize=256");
        assertTrue(glfwInit());
        glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE);
        long window = glfwCreateWindow(64, 64, "Page test", 0, 0);
        assertNotEquals(0, window);
        try {
            glfwMakeContextCurrent(window);
            GL.createCapabilities();
            int program = glCreateProgram();
            glAttachShader(program, compile(GL_VERTEX_SHADER, """
                    #version 150
                    out vec2 uv;
                    void main(){
                        uv = vec2((gl_VertexID<<1)&2,gl_VertexID&2);
                        gl_Position=vec4(uv*2.0-1.0,0,1);
                    }
                    """));
            glAttachShader(program, compile(GL_FRAGMENT_SHADER, PageShader.rewrite("""
                    #version 150
                    #extension GL_ARB_explicit_attrib_location : enable
                    in vec2 uv;
                    uniform sampler2D Sampler0;
                    out vec4 color;
                    void main(){color=texture(Sampler0,uv);}
                    """)));
            glLinkProgram(program);
            assertEquals(GL_TRUE, glGetProgrami(program, GL_LINK_STATUS), glGetProgramInfoLog(program));
            glUseProgram(program);
            glBindVertexArray(glGenVertexArrays());
            glBindTexture(GL_TEXTURE_2D, glGenTextures());
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
            int[] pixels = new int[256 * 256];
            Arrays.fill(pixels, 0xff0000ff);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, 256, 240, 0, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
            glActiveTexture(GL_TEXTURE0 + PagedBlocks.UNIT);
            glBindTexture(GL_TEXTURE_2D_ARRAY, glGenTextures());
            glTexStorage3D(GL_TEXTURE_2D_ARRAY, 1, GL_RGBA8, 256, 256, 3);
            int[] colors = {0xff0000ff, 0xff00ff00, 0xffff0000, 0xffffffff};
            for (int i = 0; i < 3; i++) {
                Arrays.fill(pixels, colors[i + 1]);
                glTexSubImage3D(GL_TEXTURE_2D_ARRAY, 0, 0, 0, i, 256, 256, 1, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
            }
            glDrawArrays(GL_TRIANGLES, 0, 3);
            glReadPixels(0, 0, 64, 64, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
            assertEquals(GL_NO_ERROR, glGetError());
            for (int y : new int[]{1, 28, 32, 63}) {
                for (int x : new int[]{0, 31, 32, 63}) {
                    assertEquals(colors[x / 32 + y / 32 * 2], pixels[y * 64 + x], x + "," + y);
                }
            }

            // Same five-by-five grid as the Scatternauts replay, with three unused cells.
            glBindTexture(GL_TEXTURE_2D_ARRAY, glGenTextures());
            glTexStorage3D(GL_TEXTURE_2D_ARRAY, 1, GL_RGBA8, 256, 256, 21);
            for (int page = 1; page <= 21; page++) {
                Arrays.fill(pixels, 0xff000000 | (page * 10));
                glTexSubImage3D(GL_TEXTURE_2D_ARRAY, 0, 0, 0, page - 1, 256, 256, 1,
                        GL_RGBA, GL_UNSIGNED_BYTE, pixels);
            }
            glViewport(0, 0, 60, 60);
            glDrawArrays(GL_TRIANGLES, 0, 3);
            glReadPixels(0, 0, 60, 60, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
            assertEquals(GL_NO_ERROR, glGetError());
            for (int page = 1; page <= 21; page++) {
                for (int offset : new int[]{0, 6, 11}) {
                    int x = (page % 5) * 12 + offset;
                    int y = (page / 5) * 12 + offset;
                    assertEquals(0xff000000 | (page * 10), pixels[y * 60 + x], "page " + page);
                }
            }
        } finally {
            glfwDestroyWindow(window);
            glfwTerminate();
        }
    }
}
//?}
