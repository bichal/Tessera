package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.compat.TesseraCompat;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL42;

/** A texture bound to be looked at or written, and what was bound before. */
final class BoundTexture {

    private final boolean cube;
    private final int previousCube;

    BoundTexture(int glId, boolean cube) {
        this.cube = cube;
        this.previousCube = cube ? GL11.glGetInteger(GL13.GL_TEXTURE_BINDING_CUBE_MAP) : 0;
        if (cube) {
            GL11.glBindTexture(GL13.GL_TEXTURE_CUBE_MAP, glId);
        } else {
            TesseraCompat.bindTexture(glId);
        }
    }

    /** Something OpenGL knows about a mip level, of the first face if there are six. */
    int level(int level, int what) {
        return GL11.glGetTexLevelParameteri(cube ? GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X : GL11.GL_TEXTURE_2D, level, what);
    }

    /** How many mip levels it has, the first included; 0 when they are not each half of the one before, or a cube map's. */
    int levels() {
        int levels = 1;
        for (int width; (width = level(levels, GL11.GL_TEXTURE_WIDTH)) != 0; levels++) {
            if (cube || width != LooseTexture.size(level(0, GL11.GL_TEXTURE_WIDTH), levels)
                    || level(levels, GL11.GL_TEXTURE_HEIGHT) != LooseTexture.size(level(0, GL11.GL_TEXTURE_HEIGHT), levels)) {
                return 0;
            }
        }
        return levels;
    }

    /** 8 bits per channel, mip levels that can be compressed as well, and storage that can be specified again. */
    boolean isPlainRgba() {
        int format = level(0, GL11.GL_TEXTURE_INTERNAL_FORMAT);
        var caps = GL.getCapabilities();
        boolean immutable = (caps.OpenGL42 || caps.GL_ARB_texture_storage) && GL11.glGetTexParameteri(
                cube ? GL13.GL_TEXTURE_CUBE_MAP : GL11.GL_TEXTURE_2D, GL42.GL_TEXTURE_IMMUTABLE_FORMAT) != 0;
        return (format == GL11.GL_RGBA8 || format == GL11.GL_RGBA) && !immutable
                && levels() > 0;
    }

    void restore() {
        if (cube) {
            GL11.glBindTexture(GL13.GL_TEXTURE_CUBE_MAP, previousCube);
        }
    }
}
