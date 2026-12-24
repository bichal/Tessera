package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.compat.TesseraCompat;
import net.bichal.mods.tessera.compress.CompressionPipeline.Target;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A texture that {@link LooseTextures} is compressing, as it was when that began.
 *
 * @param cube       it has six faces, and no mip levels
 * @param levels     how many mip levels it has, the first included
 * @param generation of the game's textures; see {@link #outdated}
 */
record LooseTexture(LooseTextures.Candidate candidate, int glId, boolean cube, int width, int height, int levels, Target target, int generation) {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/LooseTextures");

    String name() {
        return String.valueOf(candidate.key());
    }

    int faces() {
        return cube ? 6 : 1;
    }

    /** What to call a face in OpenGL. */
    int face(int face) {
        return cube ? GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X + face : GL11.GL_TEXTURE_2D;
    }

    int width(int level) {
        return size(width, level);
    }

    int height(int level) {
        return size(height, level);
    }

    static int size(int size, int level) {
        return Math.max(1, size >> level);
    }

    /** Of the first {@code levels} levels of a face, 4 bytes per texel. */
    long plainBytes(int levels) {
        long bytes = 0;
        for (int level = 0; level < levels; level++) {
            bytes += 4L * width(level) * height(level);
        }
        return bytes;
    }

    /** Of all its faces and levels, 4 bytes per texel. */
    long plainBytes() {
        return plainBytes(levels) * faces();
    }

    long compressedBytes() {
        long bytes = 0;
        for (int level = 0; level < levels; level++) {
            bytes += target.levelBytes(width(level), height(level));
        }
        return bytes * faces();
    }

    /** Whether the game has begun to load its textures again: it is looked at again then, should the reload not touch it. */
    boolean outdated() {
        boolean outdated = generation != LooseTextures.generation();
        if (outdated) {
            candidate.seen().handled = false;
        }
        return outdated;
    }

    /** Gives one image its blocks; the texture is bound. */
    interface Upload {
        void image(int face, int level);
    }

    /** Makes it a compressed one, if it is still the one that was read. */
    void replace(Upload upload) {
        if (candidate.glId() != glId) {
            return; // released or loaded again meanwhile
        }
        BoundTexture bound = new BoundTexture(glId, cube);
        try {
            if (bound.level(0, GL11.GL_TEXTURE_WIDTH) != width || bound.level(0, GL11.GL_TEXTURE_HEIGHT) != height
                    || !bound.isPlainRgba() || bound.levels() != levels) {
                return;
            }
            TesseraCompat.resetUnpackState();
            for (int face = 0; face < faces(); face++) {
                for (int level = 0; level < levels; level++) {
                    upload.image(face, level);
                }
            }
            if (bound.level(0, GL13.GL_TEXTURE_COMPRESSED) == GL11.GL_FALSE) {
                LOGGER.warn("The driver did not take {} for {}", target, name());
                return;
            }
        } finally {
            bound.restore();
        }
        LooseTextures.compressed(this);
        LOGGER.debug("Compressed {} ({}x{}{}) to {}", name(), width, height, cube ? ", 6 faces" : "", target);
    }
}
