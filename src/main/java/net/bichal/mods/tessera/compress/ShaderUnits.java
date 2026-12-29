package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.compat.GlTextures;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL45;
import org.lwjgl.opengl.GLCapabilities;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.FloatBuffer;

/** The texture units the rewritten shaders ({@link AtlasShaders}) read from, which the game does not use, and what is in them. */
final class ShaderUnits {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/ShaderUnits");

    /** The last ones there are: the game uses the first twelve at most. */
    private static final int GAME = 12, OURS = 4;
    /** With those of {@link AtlasStreaming}. */
    private static final int STREAMING = 2;
    /** With those of {@link SceneView} and {@link GroundMap}. */
    private static final int PLACES = 2;
    /** With that of {@link MovingSprites}. */
    private static final int MOVING = 1;
    /** For the buffer the vertex shaders of a streamed atlas write to: OpenGL has eight at least, and the game uses none. */
    static final int IMAGE_UNIT = 7;

    private static volatile boolean known;
    private static volatile int first;
    private static int ours;
    private static boolean directAccess;
    private static volatile boolean streaming;
    private static volatile boolean places;
    private static volatile boolean splits;

    private ShaderUnits() {
    }

    /** Whether the driver has what the rewritten shaders need. The first time, gives every unit of ours something to read. */
    static boolean supported() {
        if (!known) {
            try {
                ask();
            } finally {
                known = true; // last: other threads read the rest once it is
            }
            if (first != 0) {
                ShaderAnimations.bindEmpty();
                TextureFiltering.bindEmpty();
                if (places) {
                    SceneView.bindEmpty();
                    GroundMap.bindEmpty();
                }
            }
        }
        return first != 0;
    }

    private static void ask() {
        GLCapabilities caps;
        try {
            caps = GL.getCapabilities();
        } catch (IllegalStateException e) {
            LOGGER.info("The shaders stay as they are: the game does not draw with OpenGL.");
            return;
        }
        int units = GL11.glGetInteger(GL20.GL_MAX_TEXTURE_IMAGE_UNITS);
        // By what the driver has, not by the version alone: the game asks for OpenGL 3.2, and on Windows that is what it gets.
        if ((caps.OpenGL42 || caps.GL_ARB_shading_language_420pack) && (caps.OpenGL33 || caps.GL_ARB_sampler_objects) && units >= GAME + OURS) {
            directAccess = caps.OpenGL45 || caps.GL_ARB_direct_state_access;
            streaming = (caps.OpenGL42 || caps.GL_ARB_shader_image_load_store) && units >= GAME + OURS + STREAMING
                    && GL11.glGetInteger(GL42.GL_MAX_VERTEX_IMAGE_UNIFORMS) > 0 && GlTextures.canHideLevels();
            places = units >= GAME + OURS + STREAMING + PLACES;
            splits = units >= GAME + OURS + (streaming ? STREAMING : 0) + (places ? PLACES : 0) + MOVING;
            ours = OURS + (streaming ? STREAMING : 0) + (places ? PLACES : 0) + (splits ? MOVING : 0);
            first = Math.min(units, 32) - ours;
        } else {
            LOGGER.info("The shaders stay as they are: this driver cannot (GL_ARB_shading_language_420pack {}, GL_ARB_sampler_objects {}, {} texture units).",
                    caps.GL_ARB_shading_language_420pack, caps.GL_ARB_sampler_objects, units);
        }
    }

    /** Whether the driver was asked and cannot. Any thread. */
    static boolean unsupported() {
        return known && first == 0;
    }

    /** What the driver has said it cannot, once it was asked. Any thread. */
    static boolean cannotStream() {
        return known && !streaming;
    }

    static int mapUnit() {
        return framesUnit() - 1;
    }

    static int framesUnit() {
        return first + ours - 1;
    }

    /** Only where there is one for it ({@link #splits}). */
    static int movingUnit() {
        return mapUnit() - 1;
    }

    /** What the driver has said it cannot, once it was asked. Any thread. */
    static boolean cannotSplit() {
        return known && !splits;
    }

    /** These two only for a {@link #streaming} atlas. */
    static int detailUnit() {
        return first + 2;
    }

    static int poolUnit() {
        return first + 3;
    }

    /** These two only where there are {@link #places}. */
    static int viewUnit() {
        return first + 2 + (streaming ? STREAMING : 0);
    }

    static int groundUnit() {
        return viewUnit() + 1;
    }

    /** What the driver has said it cannot, once it was asked. Any thread. */
    static boolean cannotPlace() {
        return known && !places;
    }

    static int spritesUnit() {
        return first;
    }

    static int atlasUnit() {
        return first + 1;
    }

    /** Puts a texture in one of our units, with a sampler or 0 for the texture's own filter. The game's active unit stays. */
    static void bind(int unit, int texture, int sampler) {
        if (directAccess) {
            GL45.glBindTextureUnit(unit, texture);
        } else {
            in(unit, texture, null);
        }
        GL33.glBindSampler(unit, sampler);
    }

    /** Gives a new texture its data, without filter or mip levels, in the unit it is for. */
    static void fill(int texture, int unit, Runnable upload) {
        in(unit, texture, () -> {
            GlTextures.resetUnpackState();
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, 0);
            upload.run();
        });
        GL33.glBindSampler(unit, 0);
    }

    /** Does something with a texture of ours in its unit, with the game's unpack state out of the way. */
    static void write(int texture, int unit, Runnable upload) {
        GlTextures.resetUnpackState();
        in(unit, texture, upload);
    }

    /** Overwrites a whole table of floats, four to a texel, and leaves it in the unit it is for. */
    static void update(int texture, int unit, int width, int height, FloatBuffer data) {
        GlTextures.resetUnpackState();
        if (directAccess) {
            GL45.glTextureSubImage2D(texture, 0, 0, 0, width, height, GL11.GL_RGBA, GL11.GL_FLOAT, data);
            GL45.glBindTextureUnit(unit, texture);
        } else {
            in(unit, texture, () -> GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, width, height, GL11.GL_RGBA, GL11.GL_FLOAT, data));
        }
        GL33.glBindSampler(unit, 0);
    }

    /** {@link #write} for a texture of three dimensions, which has to be given its size and filter there too. */
    static void write3D(int texture, int unit, Runnable upload) {
        GlTextures.resetUnpackState();
        in(GL12.GL_TEXTURE_3D, unit, texture, upload);
        GL33.glBindSampler(unit, 0);
    }

    static void bind3D(int unit, int texture) {
        if (directAccess) {
            GL45.glBindTextureUnit(unit, texture);
        } else {
            in(GL12.GL_TEXTURE_3D, unit, texture, null);
        }
        GL33.glBindSampler(unit, 0);
    }

    private static void in(int unit, int texture, Runnable then) {
        in(GL11.GL_TEXTURE_2D, unit, texture, then);
    }

    /** Binds a texture to a unit, does something with it there, and makes the game's unit the active one again. */
    private static void in(int kind, int unit, int texture, Runnable then) {
        int active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit);
        GL11.glBindTexture(kind, texture);
        try {
            if (then != null) {
                then.run();
            }
        } finally {
            GL13.glActiveTexture(active);
        }
    }

    /** Whether there are units for a streamed atlas. */
    static boolean streaming() {
        return streaming;
    }

    /** Whether there are units for where in the world a pixel is. */
    static boolean places() {
        return places;
    }
}
