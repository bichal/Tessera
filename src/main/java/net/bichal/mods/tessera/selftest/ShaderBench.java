package net.bichal.mods.tessera.selftest;

import net.bichal.mods.tessera.compat.GlTextures;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Collections;
import java.util.List;
import java.util.function.IntBinaryOperator;
import java.util.function.IntConsumer;

/** Draws rectangles of a texture through a pair of shaders written like the game's, into an image of its own. */
final class ShaderBench {

    /**
     * @param u    left edge in the texture, 0 to 1, as {@code v}; {@code du} and {@code dv} how far it goes
     * @param x    left edge in the image, as {@code y}
     * @param away how far from the camera: what gl_Position.w is
     */
    record Rectangle(float u, float v, float du, float dv, int x, int y, int width, int height, float away) {
    }

    private static final int[] TOGGLES = {GL11.GL_BLEND, GL11.GL_DEPTH_TEST, GL11.GL_CULL_FACE, GL11.GL_SCISSOR_TEST};

    static final String VERTEX = """
            #version 150
            uniform mat4 ProjMat;
            uniform vec4 Rect;
            uniform float Away;
            out vec2 texCoord0;
            void main() {
                vec2 corner = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1));
                gl_Position = vec4((corner * 2.0 - 1.0) * Away, 0.0, Away) + ProjMat * vec4(0.0);
                texCoord0 = Rect.xy + Rect.zw * corner;
            }
            """;
    static final String FRAGMENT = """
            #version 150
            uniform sampler2D Sampler0;
            in vec2 texCoord0;
            out vec4 fragColor;
            void main() {
                fragColor = texture(Sampler0, texCoord0);
            }
            """;

    private ShaderBench() {
    }

    /** The image, {@code side} pixels each way, RGBA, to be freed; null when the shaders do not compile or link. */
    static ByteBuffer draw(String vertex, String fragment, int texture, int side, List<Rectangle> rectangles) {
        return draw(vertex, fragment, Collections.nCopies(rectangles.size(), texture), side, rectangles);
    }

    /** The same with a texture for each rectangle. */
    static ByteBuffer draw(String vertex, String fragment, List<Integer> textures, int side, List<Rectangle> rectangles) {
        return draw(vertex, fragment, side, side, program -> {
            GL20.glUniformMatrix4fv(GL20.glGetUniformLocation(program, "ProjMat"), false,
                    new float[]{1.43F, 0, 0, 0, 0, 1.43F, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1});
            int rect = GL20.glGetUniformLocation(program, "Rect"), away = GL20.glGetUniformLocation(program, "Away");
            for (int i = 0; i < rectangles.size(); i++) {
                Rectangle one = rectangles.get(i);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, textures.get(i));
                GL20.glUniform4f(rect, one.u(), one.v(), one.du(), one.dv());
                GL20.glUniform1f(away, one.away());
                GL11.glViewport(one.x(), one.y(), one.width(), one.height());
                GL11.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
            }
        });
    }

    /**
     * Whatever {@code drawing} draws into an image of this size, RGBA, to be freed; null when the shaders do not
     * compile or link. OpenGL is left as it was.
     *
     * @param drawing gets the program, already in use with an empty vertex array and with Sampler0 on texture unit 0,
     *                the active one; it binds the texture, and sets the viewport and the program's own uniforms
     */
    static ByteBuffer draw(String vertex, String fragment, int width, int height, IntConsumer drawing) {
        int program = link(vertex, fragment);
        if (program == 0) {
            return null;
        }
        int[] viewport = new int[4];
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
        int previousProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM), array = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING),
                framebuffer = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING), read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING),
                renderbuffer = GL11.glGetInteger(GL30.GL_RENDERBUFFER_BINDING), active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        boolean[] on = new boolean[TOGGLES.length];
        for (int i = 0; i < TOGGLES.length; i++) {
            on[i] = GL11.glIsEnabled(TOGGLES[i]);
            GL11.glDisable(TOGGLES[i]);
        }
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        int bound = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D), sampler = GL11.glGetInteger(GL33.GL_SAMPLER_BINDING);
        int target = GL30.glGenRenderbuffers(), ours = GL30.glGenFramebuffers(), empty = GL30.glGenVertexArrays();
        ByteBuffer drawn = MemoryUtil.memAlloc(width * height * 4).order(ByteOrder.LITTLE_ENDIAN);
        try {
            GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, target);
            GL30.glRenderbufferStorage(GL30.GL_RENDERBUFFER, GL11.GL_RGBA8, width, height);
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, ours);
            GL30.glFramebufferRenderbuffer(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL30.GL_RENDERBUFFER, target);
            GL11.glViewport(0, 0, width, height);
            GL30.glBindVertexArray(empty);
            GL33.glBindSampler(0, 0);
            GL20.glUseProgram(program);
            GL20.glUniform1i(GL20.glGetUniformLocation(program, "Sampler0"), 0);
            drawing.accept(program);
            GlTextures.intoMemory(() -> GL11.glReadPixels(0, 0, width, height, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, drawn));
            return drawn;
        } catch (RuntimeException e) {
            MemoryUtil.memFree(drawn);
            throw e;
        } finally {
            GL33.glBindSampler(0, sampler);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, bound);
            GL13.glActiveTexture(active);
            GL20.glUseProgram(previousProgram);
            GL30.glBindVertexArray(array);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, framebuffer);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
            GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, renderbuffer);
            GL11.glViewport(viewport[0], viewport[1], viewport[2], viewport[3]);
            for (int i = 0; i < TOGGLES.length; i++) {
                if (on[i]) {
                    GL11.glEnable(TOGGLES[i]);
                }
            }
            GL30.glDeleteFramebuffers(ours);
            GL30.glDeleteRenderbuffers(target);
            GL30.glDeleteVertexArrays(empty);
            GL20.glDeleteProgram(program);
        }
    }

    /** 0 when they do not compile or link; the log says why. */
    private static int link(String vertex, String fragment) {
        int program = GL20.glCreateProgram();
        for (int type : new int[]{GL20.GL_VERTEX_SHADER, GL20.GL_FRAGMENT_SHADER}) {
            int shader = GL20.glCreateShader(type);
            String source = type == GL20.GL_VERTEX_SHADER ? vertex : fragment;
            GL20.glShaderSource(shader, source);
            GL20.glCompileShader(shader);
            if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == 0) {
                TesseraSelfTest.LOGGER.error("{}\n{}", GL20.glGetShaderInfoLog(shader), source);
            }
            GL20.glAttachShader(program, shader);
            GL20.glDeleteShader(shader);
        }
        GL20.glLinkProgram(program);
        if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) == 0) {
            TesseraSelfTest.LOGGER.error(GL20.glGetProgramInfoLog(program));
            GL20.glDeleteProgram(program);
            return 0;
        }
        return program;
    }

    /** How close a rectangle of the image is to the pixels {@code expected} gives as ABGR, colours where both can be seen, in dB. */
    static double psnr(ByteBuffer image, int side, int x0, int y0, int width, int height, IntBinaryOperator expected) {
        Pixels.Error error = new Pixels.Error();
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int a = expected.applyAsInt(x, y), b = image.getInt(((y0 + y) * side + x0 + x) * 4);
                error.add((a >>> 24) - (b >>> 24));
                if (a >>> 24 != 0 && b >>> 24 != 0) {
                    error.addColour(a, b);
                }
            }
        }
        return error.psnr();
    }
}
