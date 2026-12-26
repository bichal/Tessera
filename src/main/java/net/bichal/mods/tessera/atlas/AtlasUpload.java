package net.bichal.mods.tessera.atlas;

import net.bichal.mods.tessera.compat.GlTextures;
import net.bichal.mods.tessera.compress.gpu.GpuCapabilities;
import net.bichal.mods.tessera.gui.DebugOverlay;
import net.bichal.mods.tessera.vram.VramBudgetEngine;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GLCapabilities;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Puts an encoded atlas in the texture the game made for it. Render thread. */
public final class AtlasUpload {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/AtlasUpload");

    private AtlasUpload() {
    }

    /** What an atlas takes in VRAM, and what the game's own would have taken: every level, those a streamed one lacks included. */
    public record Footprint(long resident, long uncompressed) {

        public long saved() {
            return uncompressed - resident;
        }
    }

    /**
     * Replaces every level of an OpenGL texture.
     *
     * @return null when the texture is as it was: the driver, or whoever made the texture, does not let it be replaced
     * @throws IllegalStateException when only some of its levels could be replaced, and it cannot be drawn with those
     */
    public static Footprint toTexture(int textureId, CompressedAtlas compressed) {
        // What the driver says of these calls has the atlas's name, where it can (not on macOS, nor over OpenGL ES).
        GLCapabilities caps = GL.getCapabilities();
        boolean debugGroups = caps.OpenGL43 || caps.GL_KHR_debug;
        GpuCapabilities.clearGlErrors();
        if (debugGroups) {
            GL43.glPushDebugGroup(GL43.GL_DEBUG_SOURCE_APPLICATION, 0, "tessera:upload:" + compressed.atlasLocation());
        }
        try {
            return record(compressed, replaceLevels(textureId, compressed) ? footprint(compressed) : null);
        } finally {
            if (debugGroups) {
                GL43.glPopDebugGroup();
            }
            // Once per atlas, and only to say so: which call failed is in what the game logs of the driver's messages.
            int error = GL11.glGetError();
            if (error != GL11.GL_NO_ERROR) {
                LOGGER.debug("OpenGL error {} during the upload of {}", error, compressed.atlasLocation());
            }
        }
    }

    /** The same for an atlas that is in VRAM by other means (Vulkan), or is not. */
    public static Footprint elsewhere(CompressedAtlas compressed, boolean done) {
        return record(compressed, done ? footprint(compressed) : null);
    }

    /** For the budget, the F3 screen and the log. */
    private static Footprint record(CompressedAtlas compressed, Footprint footprint) {
        String name = compressed.atlasLocation();
        VramBudgetEngine.recordResident(name, footprint == null ? 0 : footprint.resident());
        if (footprint != null) {
            DebugOverlay.recordCompression(name, footprint.saved(), footprint.resident());
            net.bichal.mods.tessera.util.TesseraLogs.detail(LOGGER, "Atlas {} compressed to {}: {} MB of VRAM instead of {}.", name, compressed.target(),
                    String.format("%.1f", footprint.resident() / 1048576.0), String.format("%.1f", footprint.uncompressed() / 1048576.0));
        }
        return footprint;
    }

    static Footprint footprint(CompressedAtlas compressed) {
        long resident = 0, uncompressed = 0;
        for (CompressedLevel level : compressed.levels()) {
            resident += level.bytes();
            uncompressed += 4L * level.width() * level.height();
        }
        CompressedLevel first = compressed.levels().get(0);
        for (int level = first.level(); level > 0; level--) {
            uncompressed += 4L * ((long) first.width() << level) * ((long) first.height() << level);
        }
        return new Footprint(resident, uncompressed);
    }

    private static boolean replaceLevels(int textureId, CompressedAtlas compressed) {
        String name = compressed.atlasLocation();
        // A level left in RGBA next to compressed ones would make the texture incomplete: it samples as black.
        if (!compressed.isComplete() || !compressed.target().gpuSupported()) {
            LOGGER.warn("Atlas {}: {} of its {} mip levels in {}; keeping it uncompressed.", name, compressed.levels().size(),
                    compressed.requestedMaxLevel() + 1, compressed.target());
            return false;
        }
        GlTextures.bindTexture(textureId);
        GlTextures.resetUnpackState();
        // Immutable storage (glTexStorage2D, as from another mod) cannot be replaced.
        GLCapabilities caps = GL.getCapabilities();
        if ((caps.OpenGL42 || caps.GL_ARB_texture_storage)
                && GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL42.GL_TEXTURE_IMMUTABLE_FORMAT) != GL11.GL_FALSE) {
            net.bichal.mods.tessera.util.TesseraLogs.detail(LOGGER, "Atlas {} has immutable texture storage; keeping it uncompressed.", name);
            return false;
        }

        // Whole images, not parts of the ones the game made: compressed blocks do not go into an RGBA8 level.
        int first = compressed.levels().get(0).level(), last = compressed.requestedMaxLevel();
        for (CompressedLevel level : compressed.levels()) {
            level.upload(compressed.target().glFormat());
            if (isCompressed(level.level())) {
                continue;
            }
            if (level.level() == first) { // nothing has changed yet: uploading the others would
                LOGGER.warn("Atlas {}: the driver did not take {} for the base level; keeping it uncompressed.", name, compressed.target());
                return false;
            }
            throw new IllegalStateException("the driver took level " + first + " of " + name + " in " + compressed.target() + ", but not " + level.level());
        }
        // Those of a streamed atlas before its first one.
        for (int level = 0; level < first; level++) {
            GL11.nglTexImage2D(GL11.GL_TEXTURE_2D, level, GL11.GL_RGBA8, 0, 0, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 0L);
        }
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_BASE_LEVEL, first);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, last);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, last > 0 ? GL11.GL_NEAREST_MIPMAP_LINEAR : GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        return true;
    }

    /** Whether that level of the bound texture is block-compressed; some drivers call BC1 without alpha by the name of the one with it. */
    private static boolean isCompressed(int level) {
        return GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, level, GL13.GL_TEXTURE_COMPRESSED) != GL11.GL_FALSE;
    }
}
