package net.bichal.mods.tessera.atlas;

import net.bichal.mods.tessera.compat.GameSprites;
import net.bichal.mods.tessera.compat.ModCompat;
import net.bichal.mods.tessera.compat.Vulkan;
import net.bichal.mods.tessera.compress.CompressedAnimationUploader;
import net.bichal.mods.tessera.compress.CompressionPipeline;
import net.bichal.mods.tessera.config.Config;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.lwjgl.opengl.GL11;
import org.slf4j.LoggerFactory;

import java.util.Collection;
import java.util.Locale;

/**
 * Which atlases Tessera compresses, and how their animated sprites are handled.
 *
 * <ul>
 *   <li>{@link Kind#STATIC}: no animated sprite. Compressed with the smallest format the content
 *       allows (see {@link AtlasFormats}).</li>
 *   <li>{@link Kind#ANIMATED}: at least one animated sprite (the block atlas: water, lava, fire).
 *       Compressed too, by default: every animation frame is encoded once and written into the
 *       atlas as compressed blocks ({@code CompressedAnimationUploader}). Left RGBA8888, exactly as
 *       vanilla uploaded it, when Kerria is installed (it writes those frames as RGBA8888) or when the
 *       {@code compressAnimatedAtlases} setting is off.</li>
 * </ul>
 *
 * <p>The GUI atlas is left alone unless the experimental {@code compressGuiAtlas} setting is on.
 * It is small in vanilla (about a megabyte), and its sprites are drawn with blend modes that
 * expose any texel the encoder does not reproduce exactly: the crosshair inverts the colour behind
 * it using the sprite's RGB, so a "transparent" texel decoded with a trace of colour shows up as a
 * grey bar beside it. With the setting on, its transparent texels are written to decode as exactly
 * zero ({@code ExactTransparency}); ASTC cannot promise that, so there it stays RGBA8888.
 */
public final class AtlasPolicy {

    /** The two halves of the split. */
    public enum Kind {
        /** No animated sprite: compressed. */
        STATIC,
        /** Some animated sprite: compressed with its frames precoded, or left RGBA8888 (see {@link #mayCompressAnimated}). */
        ANIMATED
    }

    private AtlasPolicy() {
    }

    /** @param atlasName the atlas texture location, e.g. {@code minecraft:textures/atlas/gui.png} */
    public static boolean isCompressible(String atlasName) {
        return isCompressible(atlasName, Config.get(
                Config.COMPRESS_GUI_ATLAS));
    }

    /** @param compressGui the {@code compressGuiAtlas} setting */
    public static boolean isCompressible(String atlasName, boolean compressGui) {
        return compressGui || !isGuiAtlas(atlasName);
    }

    /** Whether the atlas is the GUI's, whose transparent texels must decode as exactly zero. */
    public static boolean isGuiAtlas(String atlasName) {
        return atlasName.endsWith("textures/atlas/gui.png");
    }

    /** Which half of the split an atlas with these sprites belongs to. */
    public static Kind classify(Collection<TextureAtlasSprite> sprites) {
        return holdsAnimations(sprites) ? Kind.ANIMATED : Kind.STATIC;
    }

    /**
     * Whether an atlas with animated sprites may be compressed in {@code target}: the setting is on,
     * Kerria (which writes frames as RGBA8888) is not installed, and frames can be written in the
     * format ({@link CompressionPipeline.Target#takesFrames}).
     *
     * @param onGpu whether the GPU encodes the atlas, which it can do with frames in any format
     */
    public static boolean mayCompressAnimated(CompressionPipeline.Target target, boolean onGpu) {
        boolean forced = Boolean.getBoolean("tessera.compressAnimated");
        boolean wanted = forced
                || (Config.get(Config.COMPRESS_ANIMATED_ATLASES)
                && (!integratedIntel() || CompressedAnimationUploader.keepsFramesInVram(target)));
        return wanted && !ModCompat.isKerriaLoaded() && (onGpu || target.takesFrames());
    }

    private static volatile Boolean intel;

    /**
     * Whether the GPU is an Intel one. Their drivers are slow at the small compressed sub-image uploads
     * animated atlases need every frame change (the render thread stalls in the driver while the GPU sits
     * idle: 12 frames per second on an Iris Xe, where copies from a texture run at the 1100 of the game alone),
     * so animated atlases stay RGBA8888 there unless their frames are in VRAM already ({@code animationFramesInVram})
     * or with {@code -Dtessera.compressAnimated=true}.
     * Not cached until a GL context answers.
     */
    private static boolean integratedIntel() {
        if (Vulkan.active()) {
            return false; // it was OpenGL that waited for each upload
        }
        Boolean known = intel;
        if (known != null) {
            return known;
        }
        try {
            String vendor = GL11.glGetString(GL11.GL_VENDOR), renderer = GL11.glGetString(GL11.GL_RENDERER);
            if (vendor == null || renderer == null) {
                return false;
            }
            boolean result = vendor.toLowerCase(Locale.ROOT).contains("intel")
                    && !renderer.toLowerCase(Locale.ROOT).contains("arc");
            intel = result;
            if (result) {
                LoggerFactory.getLogger("Tessera").info(
                        "Intel integrated GPU ({}): animated atlases are compressed only with animationFramesInVram, "
                                + "animationsInShader or everythingOnGpu, as its driver stalls at each upload of a frame; "
                                + "-Dtessera.compressAnimated=true overrides", renderer);
            }
            return result;
        } catch (Throwable noContext) {
            return false;
        }
    }

    /** Whether any sprite of the atlas is animated. */
    public static boolean holdsAnimations(Collection<TextureAtlasSprite> sprites) {
        for (var sprite : sprites) {
            if (GameSprites.isAnimated(sprite.contents())) {
                return true;
            }
        }
        return false;
    }

    /** Whether every frame of every animated sprite is fully opaque (frame 0 alone decides nothing for BC1). */
    public static boolean animationFramesOpaque(Collection<TextureAtlasSprite> sprites) {
        for (TextureAtlasSprite sprite : sprites) {
            var contents = sprite.contents();
            if (!GameSprites.isAnimated(contents)) {
                continue;
            }
            for (int frame : GameSprites.uniqueFrames(contents)) {
                for (int y = 0; y < contents.height(); y++) {
                    for (int x = 0; x < contents.width(); x++) {
                        if ((GameSprites.spriteAbgr(sprite, frame, x, y) >>> 24) != 0xFF) {
                            return false;
                        }
                    }
                }
            }
        }
        return true;
    }

    /** Bytes an RGBA8888 atlas of this size takes with levels 0 to {@code mipLevel}. */
    public static long rgbaChainBytes(int width, int height, int mipLevel) {
        long total = 0;
        for (int level = 0; level <= mipLevel; level++) {
            int levelWidth = Math.max(1, width >> level);
            int levelHeight = Math.max(1, height >> level);
            total += (long) levelWidth * levelHeight * 4;
            if (levelWidth == 1 && levelHeight == 1) {
                break;
            }
        }
        return total;
    }
}
