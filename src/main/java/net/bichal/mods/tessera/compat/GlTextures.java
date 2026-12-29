package net.bichal.mods.tessera.compat;

import net.bichal.mods.celeris.platform.Mods;
import net.bichal.mods.tessera.Tessera;
import net.bichal.mods.tessera.mixin.TextureManagerAccessor;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Map;

//? <1.21.10 {
import com.mojang.blaze3d.systems.RenderSystem;
//?}
//? <26.4 {
import net.minecraft.client.renderer.texture.AbstractTexture;
//?} else {
/*import net.bichal.mods.tessera.mixin.TextureEntryAccessor;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureResources;
*///?}

/**
 * The game's textures as OpenGL sees them, on every version: by id up to 1.21.4, {@code GpuTexture}s after. From 1.21.11 on
 * an atlas is a render target, and its animation frames are drawn into it by GPU passes.
 *
 * <p>A texture is passed around here as an {@code Object}: the game's {@code AbstractTexture} up to 26.3. From 26.4 on there is
 * none, and it is an atlas, what {@link #loadedTextures} has for a location, or the {@code TextureResources} of either.
 */
public final class GlTextures {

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

    private GlTextures() {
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
            Class.forName(Mods.hasClass(LATER_VIEW) ? LATER_VIEW : "com.mojang.blaze3d.textures.GpuTextureView", false, GlTextures.class.getClassLoader())
                    .getDeclaredField("tessera$HIDES");
            return true;
        } catch (NoSuchFieldException | LinkageError e) {
            return false; // the mixin did not apply
        } catch (ClassNotFoundException e) {
            return Mods.hasClass("com.mojang.blaze3d.textures.GpuTexture"); // 1.21.5: a texture is bound as it is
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
                textureOf = java.lang.invoke.MethodHandles.publicLookup().unreflect(Class.forName(Mods.hasClass(LATER_VIEW) ? LATER_VIEW
                        : "com.mojang.blaze3d.textures.GpuTextureView").getMethod("texture"))
                        .asType(java.lang.invoke.MethodType.methodType(Object.class, Object.class));
            }
            return (Object) textureOf.invokeExact(view);
        } catch (Throwable e) {
            throw new IllegalStateException("Tessera: no texture of a view", e);
        }
    }
    *///?}

    /**
     * The game's object for a texture's storage, the one its OpenGL code sees: another one each time the texture is loaded.
     * The texture itself up to 1.21.4, which has none.
     *
     * <p>Through reflection: these types moved from com.mojang.blaze3d to com.mojang.renderpearl in 26.3 (the 26.1 build
     * also runs there), and NeoForge's validation layer (dev runs) wraps them: getRealTexture() is the one underneath. Its
     * glId() kept its name. On Fabric the names are intermediary ones.
     */
    public static Object gpuTexture(Object texture) {
        //? >=1.21.10 {
        /*try {
            //? <26.4 {
            Object gpu = method(AbstractTexture.class, "getTexture", "method_68004").invoke(texture);
            //?} else
            /^Object gpu = resources(texture).texture();^/
            for (int depth = 0; depth < 4; depth++) {
                if (method(gpu.getClass(), "glId", "method_68427") != null) {
                    return gpu;
                }
                gpu = method(gpu.getClass(), "getRealTexture").invoke(gpu);
            }
            throw new IllegalStateException("Tessera: not an OpenGL texture: " + gpu.getClass().getName());
        } catch (ReflectiveOperationException | NullPointerException e) {
            throw new IllegalStateException("Tessera: no OpenGL texture for " + texture, e);
        }
        *///?} else
        return texture;
    }

    //? >=26.4 {
    /*private static TextureResources resources(Object texture) {
        return (TextureResources) (texture instanceof TextureAtlas atlas ? atlas.getTexture()
                : texture instanceof TextureEntryAccessor entry ? entry.tessera$current() : texture);
    }
    *///?}

    /** OpenGL name of a texture. */
    public static int glId(Object texture) {
        //? >=1.21.10 {
        /*Object gpu = gpuTexture(texture);
        try {
            return (int) method(gpu.getClass(), "glId", "method_68427").invoke(gpu);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Tessera: no GL id for " + texture, e);
        }
        *///?} else
        return ((AbstractTexture) texture).getId();
    }

    /** Binds a texture to GL_TEXTURE_2D through the game's state cache. */
    public static void bindTexture(int glId) {
        //? >=1.21.10 {
        /*if (Binding.HANDLE != null) {
            try {
                Binding.HANDLE.invokeExact(glId);
                return;
            } catch (Throwable t) {
                throw new IllegalStateException("Tessera: binding a texture failed", t);
            }
        }
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, glId);
        *///?} else
        RenderSystem.bindTexture(glId);
    }

    //? >=1.21.10 {
    /*/^* GlStateManager._bindTexture(int): com.mojang.blaze3d.opengl up to 26.2, com.mojang.renderpearl.backend.opengl after. ^/
    private static final class Binding {

        static final java.lang.invoke.MethodHandle HANDLE = find();

        private static java.lang.invoke.MethodHandle find() {
            java.lang.invoke.MethodHandles.Lookup lookup = java.lang.invoke.MethodHandles.publicLookup();
            java.lang.invoke.MethodType type = java.lang.invoke.MethodType.methodType(void.class, int.class);
            try {
                //? >=26.4 {
                /^Object device = GameDevice.behind("GlDevice");
                Object state = method(device.getClass(), "stateManager").invoke(device);
                Method bind = state.getClass().getMethod("_bindTexture", int.class);
                bind.setAccessible(true);
                return lookup.unreflect(bind).bindTo(state).asType(type);
                ^///?} else {
                String later = "com.mojang.renderpearl.backend.opengl.GlStateManager";
                return lookup.findStatic(Class.forName(Mods.hasClass(later) ? later : "com.mojang.blaze3d.opengl.GlStateManager"),
                        "_bindTexture", type);
                //?}
            } catch (ReflectiveOperationException | RuntimeException e) {
                return null;
            }
        }
    }

    /^* The first of them there is, or null. From 26.4 on the classes of the game's OpenGL code are not public, though their methods are. ^/
    private static Method method(Class<?> type, String... names) {
        for (String name : names) {
            try {
                Method method = type.getMethod(name);
                method.setAccessible(true);
                return method;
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

    /** Runs a read whose destination is an address, one row after another, and not the buffer the game may have bound. */
    public static void intoMemory(Runnable read) {
        int packBuffer = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
        GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 4);
        GL11.glPixelStorei(GL11.GL_PACK_ROW_LENGTH, 0);
        GL11.glPixelStorei(GL11.GL_PACK_SKIP_PIXELS, 0);
        GL11.glPixelStorei(GL11.GL_PACK_SKIP_ROWS, 0);
        try {
            read.run();
        } finally {
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, packBuffer);
        }
    }

    /** Every texture the game has loaded, by location; from 26.4 on, also those it only knows how to load. */
    public static Map<?, ?> loadedTextures(net.minecraft.client.renderer.texture.TextureManager manager) {
        return ((TextureManagerAccessor) manager).tessera$byPath();
    }
}
