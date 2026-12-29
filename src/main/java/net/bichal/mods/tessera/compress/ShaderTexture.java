package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.compat.GlTextures;
import net.bichal.mods.tessera.compat.Vulkan;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;

import java.nio.Buffer;

/** A texture of Tessera's own for the rewritten shaders ({@link AtlasShaders}), in the unit it is for ({@link ShaderUnits}). Render thread. */
abstract class ShaderTexture {

    /** What a texel of it is. */
    enum Kind {
        R16UI(2, GL30.GL_R16UI, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_SHORT, "R16_UINT"),
        RGBA16UI(8, GL30.GL_RGBA16UI, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_SHORT, "RGBA16_UINT"),
        RG32UI(8, GL30.GL_RG32UI, GL30.GL_RG_INTEGER, GL11.GL_UNSIGNED_INT, "RG32_UINT"),
        RGBA32F(16, GL30.GL_RGBA32F, GL11.GL_RGBA, GL11.GL_FLOAT, "RGBA32_FLOAT"),
        RGBA8(4, GL11.GL_RGBA8, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, "RGBA8_UNORM");

        final int bytes;
        final String vulkan;
        private final int stored, format, type;

        Kind(int bytes, int stored, int format, int type, String vulkan) {
            this.bytes = bytes;
            this.stored = stored;
            this.format = format;
            this.type = type;
            this.vulkan = vulkan;
        }
    }

    /** One level, read texel by texel. Its unit has it afterwards. */
    static ShaderTexture of(int unit, Kind kind, int width, int height, Buffer texels) {
        ShaderTexture texture = of(unit, kind, width, height, 0, false);
        texture.write(0, 0, 0, width, height, MemoryUtil.memAddress0(texels), width);
        texture.bind();
        return texture;
    }

    /**
     * With nothing in it yet.
     *
     * @param last   its last mip level
     * @param linear whether neighbouring texels are blended
     */
    static ShaderTexture of(int unit, Kind kind, int width, int height, int last, boolean linear) {
        return Vulkan.active() ? new VulkanShaders.Image(unit, kind, width, height, last, linear) : new Gl(unit, kind, width, height, last, linear);
    }

    /**
     * Writes to a part of it, not in the middle of a render pass.
     *
     * @param address of the first texel
     * @param stride  texels from one row to the next
     */
    abstract void write(int level, int x, int y, int width, int height, long address, int stride);

    /** Has the shaders read it. */
    abstract void bind();

    /** Safe to call twice. */
    abstract void close();

    private static final class Gl extends ShaderTexture {

        private final int unit;
        private final Kind kind;
        private int texture = GL11.glGenTextures();

        Gl(int unit, Kind kind, int width, int height, int last, boolean linear) {
            this.unit = unit;
            this.kind = kind;
            ShaderUnits.write(texture, unit, () -> {
                for (int level = 0; level <= last; level++) {
                    GL11.glTexImage2D(GL11.GL_TEXTURE_2D, level, kind.stored, width >> level, height >> level, 0, kind.format, kind.type, 0L);
                }
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, last == 0 ? linear ? GL11.GL_LINEAR : GL11.GL_NEAREST
                        : linear ? GL11.GL_LINEAR_MIPMAP_LINEAR : GL11.GL_NEAREST_MIPMAP_LINEAR);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, linear ? GL11.GL_LINEAR : GL11.GL_NEAREST);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, last);
            });
        }

        @Override
        void write(int level, int x, int y, int width, int height, long address, int stride) {
            GlTextures.resetUnpackState();
            GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, Math.min(kind.bytes, 4)); // a row of an odd number of texels is not padded
            GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, stride);
            ShaderUnits.write(texture, unit, level, x, y, width, height, kind.format, kind.type, address);
            GlTextures.resetUnpackState();
        }

        @Override
        void bind() {
            ShaderUnits.bind(unit, texture, 0);
        }

        @Override
        void close() {
            if (texture != 0) {
                GL11.glDeleteTextures(texture);
                texture = 0;
            }
        }
    }
}
