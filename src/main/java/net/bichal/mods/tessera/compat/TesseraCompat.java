package net.bichal.mods.tessera.compat;

import com.mojang.blaze3d.platform.NativeImage;
import net.bichal.mods.tessera.Tessera;
import net.bichal.mods.tessera.compress.ShaderAnimations;
import net.bichal.mods.tessera.compress.backend.AtlasKernel;
import net.bichal.mods.tessera.mixin.NativeImageAccessor;
import net.bichal.mods.tessera.mixin.TextureAtlasAccessor;
import net.bichal.mods.tessera.mixin.TextureManagerAccessor;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.system.MemoryUtil;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.stream.IntStream;

//? <1.21.10 {
import com.mojang.blaze3d.systems.RenderSystem;
//?}
//? >=1.21.11 {
/*import net.minecraft.util.Util;
*///?} else
import net.minecraft.Util;

/**
 * The Minecraft API differences between the versions Tessera is built for, in
 * one place (Stonecutter comments pick the branch per version).
 *
 * <ul>
 *   <li>1.21.1: GL textures by id, sprites and animation frames uploaded from
 *       the CPU.</li>
 *   <li>1.21.10: {@code GpuTexture}s; still CPU uploads.</li>
 *   <li>1.21.11+: the atlas is a render target. Sprites (with a padding ring)
 *       and animation frames are drawn into it by GPU passes.</li>
 * </ul>
 */
public final class TesseraCompat {

    /**
     * Whether the whole compressed mip chain must be uploaded or none of it.
     * From 1.21.10 binding a texture view resets {@code GL_TEXTURE_MAX_LEVEL}
     * to the full chain, so a level left in RGBA would make the texture
     * incomplete (sampled as black).
     */
    public static final boolean FULL_CHAIN_REQUIRED =
            //? >=1.21.10 {
            /*true;
            *///?} else
            false;

    /** Animation frames are drawn into the atlas by GPU passes (TextureAtlas.uploadAnimationFrames). */
    public static final boolean GPU_ANIMATION =
            //? >=1.21.11 {
            /*true;
            *///?} else
            false;

    private TesseraCompat() {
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

    //? <1.21.10 {
    /** What a texture was read from, as text; empty when it does not say. Its field moved to a class above in 1.21.4. */
    public static String locationOf(net.minecraft.client.renderer.texture.SimpleTexture texture) {
        for (Class<?> type = texture.getClass(); type != AbstractTexture.class && type != Object.class; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (field.getType() == net.minecraft.resources.ResourceLocation.class && !Modifier.isStatic(field.getModifiers())) {
                    try {
                        field.setAccessible(true);
                        return String.valueOf(field.get(texture));
                    } catch (IllegalAccessException | RuntimeException e) {
                        return "";
                    }
                }
            }
        }
        return "";
    }
    //?}

    /** Whether a texture's first mip levels can be left out: from 1.21.6 on the game sets the first level again and again. */
    public static boolean canHideLevels() {
        //? >=1.21.10 {
        /*try {
            Class.forName(hasClass(LATER_VIEW) ? LATER_VIEW : "com.mojang.blaze3d.textures.GpuTextureView", false, TesseraCompat.class.getClassLoader())
                    .getDeclaredField("tessera$HIDES");
            return true;
        } catch (NoSuchFieldException | LinkageError e) {
            return false; // the mixin did not apply
        } catch (ClassNotFoundException e) {
            return hasClass("com.mojang.blaze3d.textures.GpuTexture"); // 1.21.5: a texture is bound as it is
        }
        *///?} else
        return true;
    }

    //? >=1.21.10 {
    /*private static final String LATER_VIEW = "com.mojang.renderpearl.backend.common.BaseGpuTextureView"; // from 26.3 on
    private static java.lang.invoke.MethodHandle textureOf;

    /^* The texture of a view: its class has another package from 26.3 on. Render thread. ^/
    public static Object textureOf(Object view) {
        try {
            if (textureOf == null) {
                textureOf = java.lang.invoke.MethodHandles.publicLookup().unreflect(Class.forName(hasClass(LATER_VIEW) ? LATER_VIEW
                        : "com.mojang.blaze3d.textures.GpuTextureView").getMethod("texture"))
                        .asType(java.lang.invoke.MethodType.methodType(Object.class, Object.class));
            }
            return (Object) textureOf.invokeExact(view);
        } catch (Throwable e) {
            throw new IllegalStateException("Tessera: no texture of a view", e);
        }
    }
    *///?}

    /** The game's object for a texture's storage (1.21.5+), the one its OpenGL code sees; null before. */
    public static Object gpuTexture(AbstractTexture texture) {
        //? >=1.21.10 {
        /*try {
            Object gpu = method(AbstractTexture.class, "getTexture", "method_68004").invoke(texture);
            for (int depth = 0; depth < 4 && method(gpu.getClass(), "glId", "method_68427") == null; depth++) {
                gpu = method(gpu.getClass(), "getRealTexture").invoke(gpu);
            }
            return gpu;
        } catch (ReflectiveOperationException | NullPointerException e) {
            throw new IllegalStateException("Tessera: no GL texture for " + texture, e);
        }
        *///?} else
        return null;
    }

    /** An atlas's width and height: worked out from its sprites' coordinates, the same on every version. */
    public static int[] size(TextureAtlas atlas) {
        TextureAtlasSprite sprite = textures(atlas).stream().max(Comparator.comparingInt(one -> one.contents().width())).orElseThrow();
        return new int[]{Math.round(sprite.contents().width() / (sprite.getU1() - sprite.getU0())),
                Math.round(sprite.contents().height() / (sprite.getV1() - sprite.getV0()))};
    }

    /** OpenGL name of a texture. */
    public static int glId(AbstractTexture texture) {
        //? >=1.21.10 {
        /*// Through reflection: the GPU texture types moved from com.mojang.blaze3d to
        // com.mojang.renderpearl in 26.3 (the 26.1 build also runs there), and
        // NeoForge's validation layer (dev runs) wraps them: getRealTexture() is the
        // GL texture underneath. Its glId() kept its name. On Fabric the names are
        // intermediary ones (method_68004, method_68427).
        try {
            Method getTexture = method(AbstractTexture.class, "getTexture", "method_68004");
            if (getTexture == null) {
                throw new NoSuchMethodException("AbstractTexture.getTexture");
            }
            Object gpu = getTexture.invoke(texture);
            for (int depth = 0; depth < 4; depth++) {
                Method glId = method(gpu.getClass(), "glId", "method_68427");
                if (glId != null) {
                    return (int) glId.invoke(gpu);
                }
                Method real = method(gpu.getClass(), "getRealTexture");
                if (real == null) {
                    break;
                }
                gpu = real.invoke(gpu);
            }
            throw new IllegalStateException("not an OpenGL texture: " + gpu.getClass().getName());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Tessera: no GL id for " + texture, e);
        }
        *///?} else
        return texture.getId();
    }

    /** Binds a texture to GL_TEXTURE_2D through the game's state cache. */
    public static void bindTexture(int glId) {
        //? >=1.21.10 {
        /*if (BIND_TEXTURE != null) {
            try {
                BIND_TEXTURE.invokeExact(glId);
                return;
            } catch (Throwable t) {
                throw new IllegalStateException("Tessera: binding a texture failed", t);
            }
        }
        org.lwjgl.opengl.GL11.glBindTexture(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, glId);
        *///?} else
        RenderSystem.bindTexture(glId);
    }

    //? >=1.21.10 {
    /*// GlStateManager._bindTexture(int): com.mojang.blaze3d.opengl up to 26.2, com.mojang.renderpearl.backend.opengl after.
    private static final java.lang.invoke.MethodHandle BIND_TEXTURE = bindTextureHandle();

    private static java.lang.invoke.MethodHandle bindTextureHandle() {
        try {
            String later = "com.mojang.renderpearl.backend.opengl.GlStateManager";
            Class<?> state = Class.forName(hasClass(later) ? later : "com.mojang.blaze3d.opengl.GlStateManager");
            return java.lang.invoke.MethodHandles.publicLookup().findStatic(state, "_bindTexture",
                    java.lang.invoke.MethodType.methodType(void.class, int.class));
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    private static Method method(Class<?> type, String... names) {
        for (String name : names) {
            try {
                return type.getMethod(name);
            } catch (NoSuchMethodException ignored) {
                // the next name
            }
        }
        return null;
    }
    *///?}

    /**
     * Pixel unpack state as compressed uploads expect it. Vanilla sets GL_UNPACK_ROW_LENGTH and the
     * skips for each image it uploads and leaves them set; the GL ignores them for compressed images,
     * but some drivers (Intel on Windows) apply them anyway and read past the end of the data.
     */
    public static void resetUnpackState() {
        GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
        GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 0);
        GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, 0);
        GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, 0);
        GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
        // For textures of three dimensions; 26.3 leaves the first one as its last upload had it.
        GL11.glPixelStorei(GL12.GL_UNPACK_IMAGE_HEIGHT, 0);
        GL11.glPixelStorei(GL12.GL_UNPACK_SKIP_IMAGES, 0);
    }

    /** Shows a screen, or with null what is behind it. */
    public static void setScreen(net.minecraft.client.gui.screens.Screen screen) {
        var game = net.minecraft.client.Minecraft.getInstance();
        try {
            game.setScreen(screen);
        } catch (NoSuchMethodError moved) { // from 26.2 on
            try {
                net.minecraft.client.gui.Gui.class.getMethod("setScreen", net.minecraft.client.gui.screens.Screen.class)
                        .invoke(game.gui, screen);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("this version of Minecraft shows screens in another way", e);
            }
        }
    }

    /** Opens a folder in the system's file manager. */
    public static void openFolder(Path folder) throws IOException {
        try {
            Util.getPlatform().openPath(folder.toAbsolutePath());
        } catch (NoSuchMethodError moved) { // from 26.3 on
            try {
                Class.forName("com.mojang.blaze3d.Blaze3D").getMethod("openPath", Path.class)
                        .invoke(null, folder.toAbsolutePath());
            } catch (ReflectiveOperationException e) {
                throw new IOException("this version of Minecraft opens folders in another way", e);
            }
        }
    }

    /** Every sprite of an atlas, by name. */
    public static Collection<TextureAtlasSprite> textures(TextureAtlas atlas) {
        return ((TextureAtlasAccessor) atlas).tessera$texturesByName().values();
    }

    /** A pixel as ABGR (R in the low byte: R, G, B, A when written little-endian). */
    public static int abgr(NativeImage image, int x, int y) {
        //? >=1.21.10 {
        /*return argbToAbgr(image.getPixel(x, y));
        *///?} else {
        try {
            int pixel = (int) IMAGE_PIXEL.invokeExact(image, x, y);
            return ARGB_PIXELS ? argbToAbgr(pixel) : pixel;
        } catch (Throwable t) {
            throw new IllegalStateException("Tessera: reading an image pixel failed", t);
        }
        //?}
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

    /** Every texture the game has loaded, by location. */
    public static Map<?, AbstractTexture> loadedTextures(net.minecraft.client.renderer.texture.TextureManager manager) {
        return ((TextureManagerAccessor) manager).tessera$byPath();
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
                NativeImage image = contents.byMipLevel[level];
                int w = Math.max(1, contents.width() >> level), h = Math.max(1, contents.height() >> level), rows = image.getHeight() / h;
                for (int i = 0; i < strip.frames().length; i++) {
                    int column = strip.frames()[i] % strip.columns(), row = strip.frames()[i] / strip.columns();
                    if (row >= rows) {
                        return null;
                    }
                    result.set(at++, texels(image) + 4L * ((long) row * h * image.getWidth() + (long) column * w), image.getWidth(),
                            strip.at()[i * 2] >> level, strip.at()[i * 2 + 1] >> level, w, h, strip.sprite().padding() >> level);
                }
            }
        }
        return result;
    }

    /**
     * Row {@code y} of a sprite's first frame, as ABGR, into {@code dst[0, width)}. From 1.21.10 on,
     * an RGBA image (every stitched sprite) is copied straight from its memory, which holds ABGR
     * ints already, instead of one checked call per pixel.
     */
    public static void spriteRow(TextureAtlasSprite sprite, int y, int[] dst) {
        int width = sprite.contents().width();
        //? >=1.21.10 {
        /*NativeImage strip = sprite.contents().byMipLevel[0];
        if (strip.format() == NativeImage.Format.RGBA && y >= 0 && y < strip.getHeight() && width <= strip.getWidth()) {
            MemoryUtil.memIntBuffer(strip.getPointer() + (long) y * strip.getWidth() * 4, width)
                    .get(0, dst, 0, width);
            return;
        }
        *///?}
        for (int x = 0; x < width; x++) {
            dst[x] = spriteAbgr(sprite, 0, x, y);
        }
    }

    //? <1.21.10 {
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

    /** {@code tessera:<path>} (ResourceLocation up to 1.21.10, Identifier from 1.21.11). */
    //? >=1.21.11 {
    /*public static net.minecraft.resources.Identifier id(String path) {
        return id(net.bichal.mods.tessera.Tessera.MOD_ID, path);
    }

    public static net.minecraft.resources.Identifier id(String namespace, String path) {
        return net.minecraft.resources.Identifier.fromNamespaceAndPath(namespace, path);
    }
    *///?} else {
    public static net.minecraft.resources.ResourceLocation id(String path) {
        return id(Tessera.MOD_ID, path);
    }

    public static net.minecraft.resources.ResourceLocation id(String namespace, String path) {
        return net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(namespace, path);
    }
    //?}

    /** Whether the game is loading its resources, behind its loading screen. Render thread. */
    public static boolean isLoading() {
        var game = net.minecraft.client.Minecraft.getInstance();
        try {
            return game.getOverlay() != null;
        } catch (NoSuchMethodError moved) { // from 26.2 on
            try {
                Object gui = net.minecraft.client.Minecraft.class.getField("gui").get(game);
                return gui.getClass().getMethod("overlay").invoke(gui) != null;
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("this version of Minecraft shows its loading screen in another way", e);
            }
        }
    }

    /** Whether a class exists in the running game/loader (APIs that come and go between versions). */
    public static boolean hasClass(String name) {
        try {
            Class.forName(name, false, TesseraCompat.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException | LinkageError e) {
            return false;
        }
    }

    private static volatile Executor background;

    /**
     * {@code Util.backgroundExecutor()}: an ExecutorService up to 1.21.1, a
     * TracingExecutor from 1.21.2 (the 1.21.1 build also runs there), so it is
     * looked up by name (method_18349 on Fabric); both are Executors.
     */
    public static Executor backgroundExecutor() {
        Executor executor = background;
        if (executor == null) {
            ReflectiveOperationException failure = null;
            for (String name : new String[]{"backgroundExecutor", "method_18349"}) {
                try {
                    executor = (Executor) Util.class.getMethod(name).invoke(null);
                    break;
                } catch (ReflectiveOperationException e) {
                    failure = e;
                }
            }
            if (executor == null) {
                throw new IllegalStateException("Tessera: no Util.backgroundExecutor()", failure);
            }
            background = executor;
        }
        return executor;
    }
}
