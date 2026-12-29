package net.bichal.mods.tessera.compat;

import com.mojang.blaze3d.platform.NativeImage;
import net.bichal.mods.tessera.Tessera;
import net.bichal.mods.tessera.compress.ShaderAnimations;
import net.bichal.mods.tessera.compress.backend.AtlasKernel;
import net.bichal.mods.tessera.mixin.NativeImageAccessor;
import net.bichal.mods.tessera.mixin.TextureAtlasAccessor;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.Collection;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.stream.IntStream;

/** The sprites of an atlas and the pixels of their images, on every version. */
public final class GameSprites {

    private GameSprites() {
    }

    /** Indices of a sprite's distinct animation frames (an IntStream up to 1.21.10, an IntList after). */
    public static int[] uniqueFrames(SpriteContents contents) {
        Object frames = contents.getUniqueFrames();
        if (frames instanceof IntStream stream) {
            return stream.toArray();
        }
        return ((it.unimi.dsi.fastutil.ints.IntCollection) frames).toIntArray();
    }

    /**
     * 1.21.11+: each animation state of the atlas with its sprite. TextureAtlas.upload
     * creates one state per animated sprite, in sprite order. Null when they do not
     * pair up (then animations cannot be drawn on a compressed atlas); empty before 1.21.11.
     */
    public static IdentityHashMap<Object, TextureAtlasSprite> animatedSprites(TextureAtlas atlas) {
        IdentityHashMap<Object, TextureAtlasSprite> result = new IdentityHashMap<>();
        //? >=1.21.11 {
        /*var accessor = (net.bichal.mods.tessera.mixin.TextureAtlasAccessor) atlas;
        var states = accessor.tessera$animationStates();
        int k = 0;
        for (TextureAtlasSprite sprite : accessor.tessera$sprites()) {
            if (sprite.contents().isAnimated()) {
                if (k >= states.size()) {
                    return null;
                }
                result.put(states.get(k++), sprite);
            }
        }
        if (k != states.size()) {
            return null;
        }
        *///?}
        return result;
    }

    /** An atlas's width and height: worked out from its sprites' coordinates, the same on every version. */
    public static int[] size(TextureAtlas atlas) {
        TextureAtlasSprite sprite = textures(atlas).stream().max(Comparator.comparingInt(one -> one.contents().width())).orElseThrow();
        return new int[]{Math.round(sprite.contents().width() / (sprite.getU1() - sprite.getU0())),
                Math.round(sprite.contents().height() / (sprite.getV1() - sprite.getV0()))};
    }

    /**
     * 1.21.11+: frees the textures the game keeps on the GPU with every frame of the atlas's animations, uncompressed, to draw them into it.
     * For an atlas whose animations Tessera shows from now on, until it is uploaded again; the game may not draw them any more.
     * Closing them twice, as the game will then, does nothing.
     */
    public static void closeFrameTextures(TextureAtlas atlas) {
        //? >=1.21.11
        /*((net.bichal.mods.tessera.mixin.TextureAtlasAccessor) atlas).tessera$animationStates().forEach(SpriteContents.AnimationState::close);*/
    }

    /** Every sprite of an atlas, by name. */
    public static Collection<TextureAtlasSprite> textures(TextureAtlas atlas) {
        return ((TextureAtlasAccessor) atlas).tessera$texturesByName().values();
    }

    /** A pixel as ABGR (R in the low byte: R, G, B, A when written little-endian). */
    public static int abgr(NativeImage image, int x, int y) {
        //? >=1.21.10 {
        /*return argbToAbgr(image.getPixel(x, y));
        *///?} else >=1.21 {
        try {
            int pixel = (int) IMAGE_PIXEL.invokeExact(image, x, y);
            return ARGB_PIXELS ? argbToAbgr(pixel) : pixel;
        } catch (Throwable t) {
            throw new IllegalStateException("Tessera: reading an image pixel failed", t);
        }
        //?} else
        /*return image.getPixelRGBA(x, y);*/
    }

    /** A sprite pixel of an animation frame, as ABGR. */
    public static int spriteAbgr(TextureAtlasSprite sprite, int frame, int x, int y) {
        //? if fabric {
        /*// NeoForge adds TextureAtlasSprite.getPixelRGBA; here the frame is located in the strip
        // of all frames (byMipLevel[0]), laid out in rows of strip width / frame width.
        NativeImage strip = sprite.contents().byMipLevel[0];
        int columns = Math.max(1, strip.getWidth() / sprite.contents().width());
        return abgr(strip, x + frame % columns * sprite.contents().width(),
                y + frame / columns * sprite.contents().height());
        *///?} else {
        // Despite the name, getPixelRGBA returns ARGB from 1.21.2 on.
        //? >=1.21.10 {
        /*try {
            return argbToAbgr((int) SPRITE_PIXEL.invokeExact(sprite, frame, x, y));
        } catch (Throwable t) {
            throw new IllegalStateException("Tessera: reading a sprite pixel failed", t);
        }
        *///?} else {
        int pixel = sprite.getPixelRGBA(frame, x, y);
        return ARGB_PIXELS ? argbToAbgr(pixel) : pixel;
        //?}
        //?}
    }

    /** Copies a whole image into {@code dst} from {@code offset} on, as RGBA8 (ABGR ints, little-endian). */
    public static void copyImage(NativeImage image, ByteBuffer dst, int offset) {
        int width = image.getWidth();
        int height = image.getHeight();
        long texels = texels(image);
        if (texels != 0L) {
            dst.put(offset, MemoryUtil.memByteBuffer(texels, width * height * 4), 0, width * height * 4);
            return;
        }
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                dst.putInt(offset + (y * width + x) * 4, abgr(image, x, y));
            }
        }
    }

    /**
     * Address of an open RGBA image's texels (R, G, B, A bytes, rows of {@code image.getWidth()}
     * texels), or 0 when it has another format or is closed. Valid until the image is closed.
     */
    public static long texels(NativeImage image) {
        if (image == null || image.format() != NativeImage.Format.RGBA) {
            return 0L;
        }
        //? >=1.21.10 {
        /*return image.getPointer();
        *///?} else
        return ((NativeImageAccessor) (Object) image).tessera$pixels();
    }

    /** Width of a sprite's whole image, with every frame of an animated one. */
    public static int imageWidth(SpriteContents contents) {
        return contents.byMipLevel[0].getWidth();
    }

    /** Whether an image's pixels are still there: {@code close()} frees them. */
    public static boolean isOpen(NativeImage image) {
        return image.format() != NativeImage.Format.RGBA || texels(image) != 0L;
    }

    /**
     * The sprites (their first frame) as the native bridge reads them, or {@code null} when it is not
     * loaded or cannot read one of them. Valid while their images stay open.
     */
    public static AtlasKernel.Sprites nativeSprites(TextureAtlasSprite[] sprites) {
        return nativeSprites(sprites, null);
    }

    /** @param layout the animations' other frames, which come after the sprites; null when they are not in the atlas */
    public static AtlasKernel.Sprites nativeSprites(TextureAtlasSprite[] sprites, ShaderAnimations.Layout layout) {
        return nativeSprites(sprites, layout, 0);
    }

    /** @param level the mip level of each one's image to read, and to give its place at */
    public static AtlasKernel.Sprites nativeSprites(TextureAtlasSprite[] sprites, ShaderAnimations.Layout layout, int level) {
        if (!AtlasKernel.available()) {
            return null;
        }
        int frames = 0;
        if (layout != null) {
            for (ShaderAnimations.Strip strip : layout.strips()) {
                frames += strip.frames().length;
            }
        }
        AtlasKernel.Sprites result = new AtlasKernel.Sprites(sprites.length + frames);
        for (int i = 0; i < sprites.length; i++) {
            SpriteContents contents = sprites[i].contents();
            if (level >= contents.byMipLevel.length) {
                return null;
            }
            NativeImage strip = contents.byMipLevel[level];
            long texels = texels(strip);
            int w = Math.max(1, contents.width() >> level), h = Math.max(1, contents.height() >> level);
            if (texels == 0L || w > strip.getWidth() || h > strip.getHeight()) {
                return null;
            }
            result.set(i, texels, strip.getWidth(), sprites[i].getX() >> level, sprites[i].getY() >> level, w, h,
                    padding(sprites[i]) >> level);
        }
        if (layout != null) {
            int at = sprites.length;
            for (ShaderAnimations.Strip strip : layout.strips()) {
                SpriteContents contents = strip.sprite().contents();
                if (level >= contents.byMipLevel.length || strip.columns() <= 0) {
                    return null;
                }
                NativeImage image = contents.byMipLevel[level];
                long base = texels(image);
                int w = Math.max(1, contents.width() >> level), h = Math.max(1, contents.height() >> level);
                if (base == 0L || w > image.getWidth() || h > image.getHeight()) {
                    return null;
                }
                int rows = image.getHeight() / h;
                for (int i = 0; i < strip.frames().length; i++) {
                    int frame = strip.frames()[i];
                    if (frame < 0) {
                        return null;
                    }
                    int column = frame % strip.columns(), row = frame / strip.columns();
                    if (row >= rows || (long) (column + 1) * w > image.getWidth()) {
                        return null;
                    }
                    result.set(at++, base + 4L * ((long) row * h * image.getWidth() + (long) column * w), image.getWidth(),
                            strip.at()[i * 2] >> level, strip.at()[i * 2 + 1] >> level, w, h, strip.sprite().padding() >> level);
                }
            }
        }
        return result;
    }

    /** Whether every one of {@code sprites} has an image for a mip level, with room for its first frame. */
    public static boolean haveLevel(TextureAtlasSprite[] sprites, int level) {
        for (TextureAtlasSprite sprite : sprites) {
            NativeImage[] images = sprite.contents().byMipLevel;
            if (level >= images.length || !isOpen(images[level])
                    || Math.max(1, sprite.contents().width() >> level) > images[level].getWidth()
                    || Math.max(1, sprite.contents().height() >> level) > images[level].getHeight()) {
                return false;
            }
        }
        return true;
    }

    /**
     * Row {@code y} of a sprite's first frame at a mip level, as ABGR, into {@code dst[0, width)}. An RGBA image (every
     * stitched sprite) is copied straight from its memory, which holds ABGR ints already, instead of one checked call
     * per pixel.
     *
     * @param width of the frame at that level
     */
    public static void spriteRow(TextureAtlasSprite sprite, int level, int width, int y, int[] dst) {
        NativeImage strip = sprite.contents().byMipLevel[level];
        long texels = texels(strip);
        if (texels != 0L && y >= 0 && y < strip.getHeight() && width <= strip.getWidth()) {
            MemoryUtil.memIntBuffer(texels + (long) y * strip.getWidth() * 4, width)
                    .get(0, dst, 0, width);
            return;
        }
        for (int x = 0; x < width; x++) {
            dst[x] = abgr(strip, x, y);
        }
    }

    //? <1.21
    /*public static final boolean ARGB_PIXELS = false;*/
    //? >=1.21 && <1.21.10 {
    /**
     * 1.21.2 dropped NativeImage.getPixelRGBA (ABGR) for getPixel (ARGB), and the
     * sprite's getPixelRGBA returns ARGB from then on too (the 1.21.1 build also
     * runs on 1.21.2 - 1.21.4). Fabric runs them as method_4315 and method_61940.
     */
    private static final java.lang.invoke.MethodHandle ABGR_PIXEL = imagePixel("getPixelRGBA", "method_4315");
    /** From 1.21.2 on. */
    public static final boolean ARGB_PIXELS = ABGR_PIXEL == null;
    private static final java.lang.invoke.MethodHandle IMAGE_PIXEL = ARGB_PIXELS
            ? imagePixel("getPixel", "method_61940") : ABGR_PIXEL;

    static {
        if (IMAGE_PIXEL == null) {
            throw new IllegalStateException("Tessera: no NativeImage pixel getter");
        }
    }

    private static java.lang.invoke.MethodHandle imagePixel(String... names) {
        var type = java.lang.invoke.MethodType.methodType(int.class, int.class, int.class);
        for (String name : names) {
            try {
                return java.lang.invoke.MethodHandles.publicLookup().findVirtual(NativeImage.class, name, type);
            } catch (ReflectiveOperationException ignored) {
                // the next name
            }
        }
        return null;
    }
    //?}

    //? if neoforge && >=1.21.10 {
    /*// getPixelRGBA(frame, x, y) (ARGB despite the name), renamed getPixelARGB in 26.3.
    private static final java.lang.invoke.MethodHandle SPRITE_PIXEL = spritePixel();

    private static java.lang.invoke.MethodHandle spritePixel() {
        var type = java.lang.invoke.MethodType.methodType(int.class, int.class, int.class, int.class);
        for (String name : new String[]{"getPixelARGB", "getPixelRGBA"}) {
            try {
                return java.lang.invoke.MethodHandles.publicLookup().findVirtual(TextureAtlasSprite.class, name, type);
            } catch (ReflectiveOperationException ignored) {
                // the other name
            }
        }
        throw new IllegalStateException("Tessera: no TextureAtlasSprite pixel getter");
    }
    *///?}

    public static int argbToAbgr(int argb) {
        return (argb & 0xFF00FF00) | ((argb >>> 16) & 0xFF) | ((argb & 0xFF) << 16);
    }

    /** More than one distinct animation frame. */
    public static boolean isAnimated(SpriteContents contents) {
        //? >=1.21.11 {
        /*return contents.isAnimated();
        *///?} else
        return contents.getUniqueFrames().limit(2).count() > 1;
    }

    /**
     * Width of the ring around a sprite's pixels in the atlas (1.21.11+):
     * the sprite occupies {@code (x, y, width + 2p, height + 2p)} and the ring
     * repeats its edge pixels.
     */
    public static int padding(TextureAtlasSprite sprite) {
        //? >=1.21.11 {
        /*return ((net.bichal.mods.tessera.mixin.TextureAtlasSpriteAccessor) sprite).tessera$padding();
        *///?} else
        return 0;
    }
}
