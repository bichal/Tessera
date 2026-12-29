package net.bichal.mods.tessera.compress;

import com.mojang.blaze3d.platform.NativeImage;
import net.bichal.mods.tessera.atlas.SpriteMips;
import net.bichal.mods.tessera.compat.GameSprites;
import net.bichal.mods.tessera.compat.GlTextures;
import net.bichal.mods.tessera.compat.Vulkan;
import net.bichal.mods.tessera.config.Config;
//? >=26.4 {
/*import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import net.minecraft.client.renderer.texture.TextureResources;
*///?}
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Arrays;
import java.util.Map;
import java.util.WeakHashMap;
//? >=26.4 {
/*import java.util.function.Supplier;
*///?}

/**
 * {@code entityMipmaps}: the game gives the textures of mobs and armor no mip levels, so from afar they flicker. Here they
 * get some as they are loaded, made like those of blocks ({@link SpriteMips}), and the shaders filter them with the same
 * settings ({@link FilterShaders}).
 *
 * <p>A mob's texture has its sides next to each other. Levels stop where a side would be a texel or two: the head of a
 * 64x64 texture, 8 texels wide, is 2 in the last one. After it comes one more, of a single colour, which no filter reads:
 * it tells the shaders that these levels are ours, and whether the texture has only opaque and invisible texels.
 *
 * <p>Render thread only.
 */
public final class EntityMipmaps {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/EntityMipmaps");

    static final int MARK_RED = 83, MARK_GREEN = 169;
    /** Blue: for textures with partly transparent texels, and without. */
    private static final int BLENDED = 40, CUTOUT = 215;
    /** Texels across the smallest level that is drawn. */
    private static final int SMALLEST = 16;

    private static int made;
    /** Which textures have them ({@link GlTextures#gpuTexture}), and in which texture of OpenGL. */
    private static final Map<Object, Integer> OURS = new WeakHashMap<>();
    private static long nanos;
    /** The game makes such textures in a way that is not known here: no use in making levels for them. */
    private static boolean noRoom;

    private EntityMipmaps() {
    }

    /** Whether the settings ask for them. Any thread. */
    public static boolean wanted() {
        return Config.get(Config.ENTITY_MIPMAPS) && AtlasShaders.possibleHere();
    }

    /** Textures that have them now or had them before the last reload (self-test). */
    public static int made() {
        return made;
    }

    /** Whether an ABGR texel of a texture's last level is the mark, as the shaders see it: compression may change it a little. */
    public static boolean isMark(int abgr) {
        return Math.abs((abgr & 255) - MARK_RED) <= 3 && Math.abs((abgr >>> 8 & 255) - MARK_GREEN) <= 3 && abgr >>> 24 >= 252;
    }

    /** Levels to halve a texture of this size to, the mark included, or 0 for none. */
    static int levels(int width, int height) {
        int levels = 0;
        while (width >> levels + 1 >= SMALLEST && (width >> levels & 1) == 0 && (height >> levels & 1) == 0 && height >> levels + 1 >= 4) {
            levels++;
        }
        // The mark is half of the last one.
        return levels == 0 || ((width | height) >> levels & 1) != 0 ? 0 : levels + 1;
    }

    /** Whether a texture is one of an entity: not those that are read as numbers by shader packs. */
    static boolean isEntity(String location) {
        String path = location.substring(location.indexOf(':') + 1);
        return (path.startsWith("textures/entity/") || path.startsWith("textures/models/")) && !path.endsWith("_n.png") && !path.endsWith("_s.png");
    }

    /**
     * The game is about to make a texture of {@code image}, which it has read from a resource pack: the levels to add to
     * it, for {@link #upload}, or null for none.
     */
    public static NativeImage[] make(String location, NativeImage image) {
        if (image == null || noRoom || !wanted() || !isEntity(location) || !ShaderUnits.supported() || !supported()) {
            return null;
        }
        long start = System.nanoTime();
        int width = image.getWidth(), height = image.getHeight(), count = levels(width, height);
        NativeImage[] levels = count == 0 ? null
                : SpriteMips.halve(image, width, height, count, SpriteMips.weights(), SpriteMips.KEEP_COVERAGE);
        if (levels == null) {
            return null;
        }
        boolean cutout = SpriteMips.noneBetween(MemoryUtil.memIntBuffer(GameSprites.texels(image), width * height));
        int mark = MARK_RED | MARK_GREEN << 8 | (cutout ? CUTOUT : BLENDED) << 16 | 0xFF << 24;
        MemoryUtil.memIntBuffer(GameSprites.texels(levels[count]), (width >> count) * (height >> count)).put(filled(mark, (width >> count) * (height >> count)));
        levels[0] = null; // the game's own
        nanos += System.nanoTime() - start;
        return levels;
    }

    /** Time spent making them, in ms (self-test). */
    public static long millis() {
        return nanos / 1_000_000;
    }

    private static int[] filled(int value, int count) {
        int[] all = new int[count];
        Arrays.fill(all, value);
        return all;
    }

    /** Whether the shaders can tell such a texture: how many levels it has. Where {@link ShaderUnits#supported}. */
    static boolean supported() {
        if (Vulkan.active()) {
            return true;
        }
        GLCapabilities caps = GL.getCapabilities();
        return caps.OpenGL43 || caps.GL_ARB_texture_query_levels;
    }

    /** Whether a texture has levels of ours now, and no others. */
    static boolean has(Object texture, int glId) {
        return OURS.getOrDefault(image(texture), 0) == glId;
    }

    /** What the game has for a texture on the GPU. */
    private static Object image(Object texture) {
        return Vulkan.active() ? VulkanTextures.imageOf(texture) : GlTextures.gpuTexture(texture);
    }

    /** With Vulkan: the same texture, compressed, is another image. */
    static void replaced(Object texture) {
        OURS.put(image(texture), LooseTextures.glIdOf(texture));
    }

    //? <1.21.10 {
    /** The game is about to make the texture anew, which from 1.21.5 on is another object. */
    public static void forget(Object texture) {
        OURS.remove(GlTextures.gpuTexture(texture));
    }
    //?}

    //? <26.4 {
    /** The game has made the texture, with room for the levels. Closes them. */
    public static void upload(Object texture, NativeImage[] levels) {
        try {
            int count = levels.length - 1;
            if (Vulkan.active()) {
                uploadToVulkan(texture, levels, count);
                return;
            }
            int glId = GlTextures.glId(texture);
            GlTextures.bindTexture(glId);
            if (GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, count, GL11.GL_TEXTURE_WIDTH) != levels[count].getWidth()) {
                noRoom = made == 0;
                if (noRoom) {
                    LOGGER.info("This version of the game, or another mod, leaves no room for mip levels in the textures of entities.");
                }
                return;
            }
            GlTextures.resetUnpackState();
            for (int level = 1; level <= count; level++) {
                GL11.nglTexSubImage2D(GL11.GL_TEXTURE_2D, level, 0, 0, levels[level].getWidth(), levels[level].getHeight(), GL11.GL_RGBA,
                        GL11.GL_UNSIGNED_BYTE, GameSprites.texels(levels[level]));
            }
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, count);
            made++;
            OURS.put(GlTextures.gpuTexture(texture), glId);
        } finally {
            close(levels);
        }
    }

    private static void uploadToVulkan(Object texture, NativeImage[] levels, int count) {
        int[] size = VulkanTextures.sizeOf(texture);
        if (size == null || size[3] != count + 1) {
            noRoom = made == 0;
            return;
        }
        Object image = VulkanTextures.imageOf(texture);
        for (int level = 1; level <= count; level++) {
            int width = levels[level].getWidth(), height = levels[level].getHeight();
            VulkanTextures.write(image, 0, level, 0, 0, width, height, MemoryUtil.memByteBuffer(GameSprites.texels(levels[level]), width * height * 4));
        }
        made++;
        replaced(texture);
    }
    //?} else {
    /*/^*
     * The texture the game is about to make of {@code image}, which it has read from a resource pack, with levels; or null for
     * it to make its own.
     ^/
    public static TextureResources load(String location, Supplier<String> label, NativeImage image, GpuSampler sampler) {
        NativeImage[] levels = make(location, image);
        if (levels == null) {
            return null;
        }
        try {
            GpuDevice device = RenderSystem.getDevice();
            GpuTexture texture = device.createTexture(label, GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING, GpuFormat.RGBA8_UNORM,
                    image.getWidth(), image.getHeight(), 1, levels.length);
            TextureResources loaded = null;
            try {
                loaded = new TextureResources(texture, device.createTextureView(texture), sampler);
                for (int level = 0; level < levels.length; level++) {
                    (level == 0 ? image : levels[level]).writeToGpuTexture(device.createCommandEncoder(), texture, level, 0, 0, 0);
                }
                OURS.put(Vulkan.active() ? texture : GlTextures.gpuTexture(loaded), Vulkan.active() ? VulkanTextures.numberOfImage(texture) : GlTextures.glId(loaded));
            } catch (Throwable e) {
                if (loaded != null) {
                    loaded.close();
                } else {
                    texture.close();
                }
                throw e; // the game makes its own
            }
            made++;
            return loaded;
        } finally {
            close(levels);
        }
    }
    *///?}

    public static void close(NativeImage[] levels) {
        for (NativeImage level : levels) {
            if (level != null) {
                level.close();
            }
        }
    }
}
