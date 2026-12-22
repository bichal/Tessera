package net.bichal.mods.tessera.compress.gpu;

import net.bichal.mods.tessera.compress.CompressionPipeline.Target;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;

import java.util.EnumMap;
import java.util.Map;

/**
 * What the GPU pipeline draws with: the programs that encode blocks, one per format, and the targets they draw
 * to. A block is a pixel of an integer texture, whose channels are the block's bytes; from there it goes to a
 * buffer, and from the buffer to a compressed texture, all within the GPU.
 *
 * <p>Every texture is read with {@code texelFetch}, from whatever the game filters it with, so none of the game's
 * parameters matter as long as the texture is complete. Programs are compiled when first asked for, and kept.
 * Render thread.
 */
public final class GpuBlocks {

    /** How texels with alpha 0 are encoded ({@code uHidden} in blocks.fsh). */
    public static final int HIDDEN_BLED = 1, HIDDEN_EXACT = 2;

    private static final Map<Target, GpuProgram> LEVELS = new EnumMap<>(Target.class), FRAMES = new EnumMap<>(Target.class);
    private static GpuProgram copy, probe, check, sum;
    private static int framebuffer;

    private GpuBlocks() {
    }

    /** Whether the pipeline can encode a format. ASTC only in 4x4 blocks. */
    public static boolean encodes(Target target) {
        return target.blockWidth() == 4 && target.blockHeight() == 4;
    }

    /** One texel of the target holds one block. */
    public static int internalFormat(Target target) {
        return target.bytesPerBlock() == 8 ? GL30.GL_RG32UI : GL30.GL_RGBA32UI;
    }

    public static int pixelFormat(Target target) {
        return target.bytesPerBlock() == 8 ? GL30.GL_RG_INTEGER : GL30.GL_RGBA_INTEGER;
    }

    static String encoder(Target target) {
        String entry = switch (target) {
            case BC7 -> GpuProgram.source("block.glsl") + GpuProgram.source("bc7.glsl")
                    + "uvec4 encodeBlock(int effort) { return encodeBc7(uint(effort)); }\n";
            case BC1 -> GpuProgram.source("bc1.glsl")
                    + "bool exactZero;\nuvec4 encodeBlock(int effort) { return uvec4(encodeBc1(effort, false), 0u, 0u); }\n";
            case BC1_ALPHA -> GpuProgram.source("bc1.glsl")
                    + "bool exactZero;\nuvec4 encodeBlock(int effort) { return uvec4(encodeBc1(effort, true), 0u, 0u); }\n";
            case ASTC_4X4 -> GpuProgram.source("block.glsl") + GpuProgram.source("astc.glsl")
                    + "uvec4 encodeBlock(int effort) { return encodeAstc(effort); }\n";
            case ASTC_6X6 -> throw new IllegalArgumentException("not encoded on the GPU: " + target);
        };
        return "#version 150\n// the block's texels, 0 to 255\nvec4 px[16];\nivec4 ipx[16];\n" + entry;
    }

    /** Encodes a mip level of a texture (blocks.fsh). */
    public static GpuProgram levels(Target target) {
        return LEVELS.computeIfAbsent(target, key -> new GpuProgram("blocks " + key, GpuProgram.source("screen.vsh"),
                encoder(key) + GpuProgram.source("blocks.fsh"), "fragBlock"));
    }

    /** Encodes frames of animated sprites (frames_blocks.fsh). */
    public static GpuProgram frames(Target target) {
        return FRAMES.computeIfAbsent(target, key -> new GpuProgram("frames " + key, GpuProgram.source("frames.vsh"),
                encoder(key) + GpuProgram.source("frame.glsl") + GpuProgram.source("frames_blocks.fsh"), "fragBlock"));
    }

    /** Draws frames as they are (frames_copy.fsh). */
    public static GpuProgram copy() {
        if (copy == null) {
            copy = new GpuProgram("frames", GpuProgram.source("frames.vsh"),
                    "#version 150\n" + GpuProgram.source("frame.glsl") + GpuProgram.source("frames_copy.fsh"), "fragColor");
        }
        return copy;
    }

    public static GpuProgram probe() {
        if (probe == null) {
            probe = new GpuProgram("probe", GpuProgram.source("frames.vsh"), "#version 150\n" + GpuProgram.source("probe.fsh"),
                    "fragNothing");
        }
        return probe;
    }

    public static GpuProgram check() {
        if (check == null) {
            check = new GpuProgram("check", GpuProgram.source("screen.vsh"), GpuProgram.source("check.fsh"), "fragError");
        }
        return check;
    }

    public static GpuProgram sum() {
        if (sum == null) {
            sum = new GpuProgram("sum", GpuProgram.source("screen.vsh"), GpuProgram.source("sum.fsh"), "fragSum");
        }
        return sum;
    }

    /** {@code uEffort} for a {@code compressionQuality}: how many ways of encoding each block are tried. */
    public static int effort(Target target, int quality) {
        return switch (target) {
            // Partitions with two subsets, and 16 times those with three.
            case BC7 -> new int[]{0x00, 0x01, 0x02, 0x13, 0x33, 0x44, 0x66, 0x88, 0x88}[Math.max(0, Math.min(8, quality))];
            case BC1, BC1_ALPHA -> quality <= 0 ? 0 : quality <= 4 ? 1 : 2;
            // Shapes with two parts.
            case ASTC_4X4 -> new int[]{0, 1, 2, 3, 4, 5, 6, 8, 8}[Math.max(0, Math.min(8, quality))];
            default -> 0;
        };
    }

    // ---- textures and targets ----

    /** A texture read texel by texel, without contents yet; it is left bound to the active unit. */
    public static int texture(int internalFormat, int width, int height, int levels, int format, int type) {
        int id = GL11.glGenTextures();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, id);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER,
                levels > 1 ? GL11.GL_NEAREST_MIPMAP_NEAREST : GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_BASE_LEVEL, 0);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, levels - 1);
        for (int level = 0; level < levels && internalFormat != 0; level++) {
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, level, internalFormat, Math.max(1, width >> level),
                    Math.max(1, height >> level), 0, format, type, 0L);
        }
        return id;
    }

    public static int rgbaTexture(int width, int height, int levels) {
        return texture(GL11.GL_RGBA8, width, height, levels, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE);
    }

    public static int blockTexture(Target target, int width, int height) {
        return texture(internalFormat(target), width, height, 1, pixelFormat(target), GL11.GL_UNSIGNED_INT);
    }

    public static int floatTexture(int width, int height) {
        return texture(GL30.GL_RGBA32F, width, height, 1, GL11.GL_RGBA, GL11.GL_FLOAT);
    }

    private static int plainSampler, levelsSampler;

    /**
     * Binds a texture of the game to be read texel by texel. A texture counts as complete, and can be read, by the
     * filter it is sampled with, which some versions keep apart from it; so it gets one of ours.
     */
    public static void bindSource(int unit, int texture, int levels) {
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        var caps = GL.getCapabilities();
        if (caps.OpenGL33 || caps.GL_ARB_sampler_objects) {
            if (plainSampler == 0) {
                plainSampler = sampler(GL11.GL_NEAREST);
                levelsSampler = sampler(GL11.GL_NEAREST_MIPMAP_NEAREST);
            }
            GL33.glBindSampler(unit, levels > 1 ? levelsSampler : plainSampler);
        }
    }

    private static int sampler(int filter) {
        int id = GL33.glGenSamplers();
        GL33.glSamplerParameteri(id, GL11.GL_TEXTURE_MIN_FILTER, filter);
        GL33.glSamplerParameteri(id, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        return id;
    }

    /** Draws to, and reads from, a level of a texture from now on, over a region from its corner. */
    public static void drawTo(int texture, int level, int width, int height) {
        if (framebuffer == 0) {
            framebuffer = GL30.glGenFramebuffers();
        }
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, texture, level);
        int status = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER);
        if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
            throw new IllegalStateException("this driver cannot draw to that texture (0x" + Integer.toHexString(status) + ")");
        }
        GL11.glViewport(0, 0, width, height);
    }

    /** A copy of one face of a cube map, as a texture of its own. */
    public static int copyOfFace(int cubeMap, int face, int width, int height) {
        GL13.glActiveTexture(GL13.GL_TEXTURE1);
        int copy = rgbaTexture(width, height, 1);
        drawTo(copy, 0, width, height); // for the framebuffer
        GL30.glFramebufferTexture2D(GL30.GL_READ_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X + face, cubeMap, 0);
        GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 0, 0, width, height);
        detach();
        return copy;
    }

    public static void drawScreen() {
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
    }

    /** Lets go of the texture last drawn to: one still attached is not freed when it is deleted. */
    public static void detach() {
        if (framebuffer != 0) {
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, 0, 0);
        }
    }
}
