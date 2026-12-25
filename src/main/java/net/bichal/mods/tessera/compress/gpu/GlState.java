package net.bichal.mods.tessera.compress.gpu;

import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL33;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Everything the GPU pipeline changes in OpenGL, as it was: the game and other mods keep their own notes of that
 * state and would not know. While one is open, the state is set for drawing over a whole target: no blending,
 * depth, scissor, culling or anything else in the way, pixels packed and unpacked without gaps, and a vertex
 * array without attributes. Render thread.
 */
public final class GlState implements AutoCloseable {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/GpuPipeline");

    /** Texture units the pipeline uses, from the first. */
    static final int UNITS = 2;
    private static final int[] SWITCHES = {GL11.GL_DEPTH_TEST, GL11.GL_CULL_FACE, GL11.GL_SCISSOR_TEST,
            GL11.GL_STENCIL_TEST, GL11.GL_COLOR_LOGIC_OP, GL30.GL_RASTERIZER_DISCARD, GL30.GL_FRAMEBUFFER_SRGB,
            GL13.GL_SAMPLE_ALPHA_TO_COVERAGE, GL13.GL_SAMPLE_COVERAGE, GL32.GL_SAMPLE_MASK};
    private static final int[] PIXELS = {GL11.GL_PACK_ALIGNMENT, GL11.GL_PACK_ROW_LENGTH, GL11.GL_PACK_SKIP_ROWS,
            GL11.GL_PACK_SKIP_PIXELS, GL11.GL_UNPACK_ALIGNMENT, GL11.GL_UNPACK_ROW_LENGTH, GL11.GL_UNPACK_SKIP_ROWS,
            GL11.GL_UNPACK_SKIP_PIXELS};

    private static int emptyArray;

    private final int program = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
    private final int vertexArray = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
    private final int drawTarget = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
    private final int readTarget = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
    private final int packBuffer = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
    private final int unpackBuffer = GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING);
    private final int activeUnit = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
    private final int[] viewport = new int[4], colorMask = new int[4], polygonMode = new int[2];
    private final int[] pixels = new int[PIXELS.length];
    private final boolean[] switches = new boolean[SWITCHES.length];
    private final int[] textures = new int[UNITS], samplers = new int[UNITS];
    private final boolean hasSamplers = GL.getCapabilities().OpenGL33 || GL.getCapabilities().GL_ARB_sampler_objects;

    private final boolean blend = GL30.glIsEnabledi(GL11.GL_BLEND, 0);

    public GlState() {
        this(true);
    }

    /** A draw with its own attributes supplies its own vertex array. */
    public GlState(boolean needEmptyArray) {
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
        GL11.glGetIntegerv(GL11.GL_COLOR_WRITEMASK, colorMask);
        GL11.glGetIntegerv(GL11.GL_POLYGON_MODE, polygonMode);
        for (int i = 0; i < SWITCHES.length; i++) {
            switches[i] = GL11.glIsEnabled(SWITCHES[i]);
            if (switches[i]) {
                GL11.glDisable(SWITCHES[i]);
            }
        }
        for (int i = 0; i < PIXELS.length; i++) {
            pixels[i] = GL11.glGetInteger(PIXELS[i]);
        }
        tightPixels();
        for (int unit = 0; unit < UNITS; unit++) {
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit);
            textures[unit] = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
            if (hasSamplers) {
                samplers[unit] = GL11.glGetInteger(GL33.GL_SAMPLER_BINDING);
                GL33.glBindSampler(unit, 0);
            }
        }
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        if (blend) {
            GL30.glDisablei(GL11.GL_BLEND, 0);
        }
        GL30.glColorMaski(0, true, true, true, true);
        if (polygonMode[0] != GL11.GL_FILL) {
            GL11.glPolygonMode(GL11.GL_FRONT_AND_BACK, GL11.GL_FILL);
        }
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
        GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
        if (needEmptyArray) {
            if (emptyArray == 0) {
                emptyArray = GL30.glGenVertexArrays();
            }
            GL30.glBindVertexArray(emptyArray);
        }
    }

    /**
     * Whether the current program can be changed and put back. One the game has deleted, as it does with all of them
     * in a reload, lives on until another is used; it could not be put back then, and its name could go to a new one
     * that the game believes to be current. By the next frame the game has moved on.
     */
    public static boolean canDraw() {
        int current = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        return current == 0 || GL20.glGetProgrami(current, GL20.GL_DELETE_STATUS) == GL11.GL_FALSE;
    }

    /** Forgets the errors of others, which would be taken for those of what comes next. */
    public static void clearErrors() {
        for (int i = 0; i < 16 && GL11.glGetError() != GL11.GL_NO_ERROR; i++) {
            LOGGER.trace("an error from before");
        }
    }

    /** Rows of pixels one after the other, from the start. */
    static void tightPixels() {
        for (int name : PIXELS) {
            GL11.glPixelStorei(name, name == GL11.GL_PACK_ALIGNMENT || name == GL11.GL_UNPACK_ALIGNMENT ? 4 : 0);
        }
    }

    @Override
    public void close() {
        if (GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM) != program) {
            GL20.glUseProgram(program);
        }
        GL30.glBindVertexArray(vertexArray);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawTarget);
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, readTarget);
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, packBuffer);
        GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, unpackBuffer);
        for (int unit = 0; unit < UNITS; unit++) {
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, textures[unit]);
            if (hasSamplers) {
                GL33.glBindSampler(unit, samplers[unit]);
            }
        }
        GL13.glActiveTexture(activeUnit);
        GL11.glViewport(viewport[0], viewport[1], viewport[2], viewport[3]);
        if (blend) {
            GL30.glEnablei(GL11.GL_BLEND, 0);
        }
        GL30.glColorMaski(0, colorMask[0] != 0, colorMask[1] != 0, colorMask[2] != 0, colorMask[3] != 0);
        if (polygonMode[0] != GL11.GL_FILL) {
            GL11.glPolygonMode(GL11.GL_FRONT_AND_BACK, polygonMode[0]);
        }
        for (int i = 0; i < SWITCHES.length; i++) {
            if (switches[i]) {
                GL11.glEnable(SWITCHES[i]);
            }
        }
        for (int i = 0; i < PIXELS.length; i++) {
            GL11.glPixelStorei(PIXELS[i], pixels[i]);
        }
    }
}
