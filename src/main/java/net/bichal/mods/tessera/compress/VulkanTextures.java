package net.bichal.mods.tessera.compress;

//? >=26.1 {
/*import net.bichal.mods.tessera.atlas.CompressedAtlas;
import net.bichal.mods.tessera.atlas.CompressedLevel;
import net.bichal.mods.tessera.compat.Vulkan;
import net.bichal.mods.tessera.compress.CompressionPipeline.Target;
import net.bichal.mods.tessera.mixin.TextureEntryAccessor;
import net.bichal.mods.tessera.util.TesseraLogs;
import net.minecraft.client.renderer.texture.TextureAtlas;
//? >=26.4 {
/^import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.ExternalTextureProvider;
import net.minecraft.client.renderer.texture.TextureResources;
^///?}
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.IntUnaryOperator;
import java.util.function.Supplier;
import java.util.stream.IntStream;

/^*
 * Compressed atlases where the game draws with Vulkan (from 26.2 on, if the player says so). An image there cannot change
 * its format, as a texture of OpenGL can: the atlas gets a new one, made by the game's own code with another format, and
 * gives up the one it had. The game's code also fills it, and writes the frames of animations.
 *
 * <p>Through reflection: that code moved from com.mojang.blaze3d.vulkan to com.mojang.renderpearl in 26.3, and the version
 * this is compiled against has none. Render thread only.
 ^/
public final class VulkanTextures {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/Vulkan");
    private static final String BC = "textureCompressionBC", ASTC = "textureCompressionASTC_LDR";
    /^* For the game's textures: written to, and read by shaders. ^/
    private static final int USAGE = 1 | 4;
    /^* For a buffer that images are copied to and the CPU reads. ^/
    private static final int READ_BUFFER = 1 | 8;
    /^* Vulkan's own numbers for the use of an image: copied from, copied to, read by shaders. ^/
    private static final int COPIED_FROM = 1, COPIED_TO = 2, SAMPLED = 4;

    /^* The device was asked for compressed formats as it was made ({@link #withCompression}, {@link #askForCompression}). ^/
    private static boolean requested;
    /^* What the images that are being made have to be, as Vulkan's number, whatever the game says; 0 otherwise. ^/
    private static int format;
    /^* The layer that is being read back, whatever the game says; 0 otherwise. ^/
    private static int layer;
    /^* A number for each image that is not an atlas's, for as long as there is one. ^/
    private static final Map<Object, Integer> NUMBERS = new WeakHashMap<>();
    private static int lastNumber;
    /^* Those of them that are made of blocks, whatever the game believes. ^/
    private static final Map<Object, Target> BLOCKS = new WeakHashMap<>();
    /^* The atlases' images, by numbers that stand in for the names OpenGL gives. ^/
    private static final Map<Integer, Object> TEXTURES = new HashMap<>();
    private static int lastHandle;
    private static Method newEncoder;
    private static MethodHandle write;

    private VulkanTextures() {
    }

    // ---- while the game starts ----

    /^* What the game's format is in Vulkan, or 0 for its own answer. ^/
    public static int format() {
        return format;
    }

    /^* The use an image is made for, with being read back if it is only drawn with, which costs nothing. In Vulkan's numbers. ^/
    public static int readable(int usage) {
        return usage == (COPIED_TO | SAMPLED) ? usage | COPIED_FROM : usage;
    }

    /^* Which layer of an image is to be copied. ^/
    public static int layer(int asked) {
        return layer != 0 ? layer : asked;
    }

    /^* 26.3: the sets of features the game asks a device for if it has them, and those for compressed formats. ^/
    public static Set<Object> withCompression(Set<?> featureSets) {
        Set<Object> all = new HashSet<>(featureSets);
        try {
            Class<?> set = all.iterator().next().getClass();
            Class<?> sets = Class.forName("com.mojang.renderpearl.backend.vulkan.VulkanFeatureSets", false, set.getClassLoader());
            Class<?> feature = Class.forName(set.getPackageName() + ".VulkanFeature", false, set.getClassLoader());
            Object struct = sets.getField("VK10_FEATURES_STRUCT").get(null);
            for (String name : new String[]{BC, ASTC}) {
                Object one = feature.getConstructor(struct.getClass(), String.class).newInstance(struct, name);
                all.add(set.getConstructor(String.class, Set.class, Set.class).newInstance("Tessera " + name, Set.of(), Set.of(one)));
            }
            requested = true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOGGER.warn("Vulkan's compressed formats cannot be asked for; textures stay as they are", e);
            return new HashSet<>(featureSets);
        }
        return all;
    }

    /^* 26.2: adds to the features it is about to make the device with, all of which the device has to have. ^/
    public static void askForCompression(Set<Object> features, Object physicalDevice) {
        try {
            Class<?> feature = features.iterator().next().getClass();
            Class<?> backend = Class.forName("com.mojang.blaze3d.vulkan.VulkanBackend", false, feature.getClassLoader());
            Object struct = backend.getField("VK10_FEATURES_STRUCT").get(null);
            Object device = physicalDevice.getClass().getMethod("vkPhysicalDevice").invoke(physicalDevice);
            Class<?> names = Class.forName("org.lwjgl.vulkan.VkPhysicalDeviceFeatures");
            for (String name : new String[]{BC, ASTC}) {
                if (has(device, name)) {
                    long offset = names.getField(name.toUpperCase(Locale.ROOT)).getInt(null);
                    Constructor<?> constructor = feature.getConstructor(struct.getClass(), String.class, long.class);
                    features.add(constructor.newInstance(struct, name, offset));
                }
            }
            requested = true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOGGER.warn("Vulkan's compressed formats cannot be asked for; textures stay as they are", e);
        }
    }

    /^* Whether a device (LWJGL's object) has a feature of the first version of Vulkan. ^/
    private static boolean has(Object physicalDevice, String feature) throws ReflectiveOperationException {
        Class<?> features = Class.forName("org.lwjgl.vulkan.VkPhysicalDeviceFeatures");
        Object found = features.getMethod("create").invoke(null);
        Class.forName("org.lwjgl.vulkan.VK10").getMethod("vkGetPhysicalDeviceFeatures",
                Class.forName("org.lwjgl.vulkan.VkPhysicalDevice"), features).invoke(null, physicalDevice, found);
        return (boolean) features.getMethod(feature).invoke(found);
    }

    // ---- formats ----

    static boolean supportsBc() {
        return supports(BC);
    }

    static boolean supportsAstc() {
        return supports(ASTC);
    }

    private static boolean supports(String feature) {
        try {
            Object device = method(Vulkan.backend(), "vkDevice", 0).invoke(Vulkan.backend());
            return requested && has(device.getClass().getMethod("getPhysicalDevice").invoke(device), feature);
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOGGER.warn("This version's Vulkan is not known; textures stay as they are", e);
            return false;
        }
    }

    /^* VkFormat; 0 for one that atlases have no use for. ^/
    private static int formatOf(Target target) {
        return switch (target) {
            case BC1 -> 131; // BC1_RGB_UNORM_BLOCK
            case BC1_ALPHA -> 133; // BC1_RGBA_UNORM_BLOCK
            case BC7 -> 145; // BC7_UNORM_BLOCK
            case ASTC_4X4 -> 157; // ASTC_4x4_UNORM_BLOCK
            default -> 0;
        };
    }

    // ---- atlases ----

    /^*
     * Makes the atlas's image a compressed one.
     *
     * @return what stands for it from now on (see {@link #write}), or 0 when it stays as it was
     ^/
    static int replace(TextureAtlas atlas, CompressedAtlas compressed) {
        int wanted = formatOf(compressed.target()), levels = compressed.levels().size();
        // The game's code sends rows as long as the image, which have to be whole blocks.
        if (wanted == 0 || levels != compressed.requestedMaxLevel() + 1 || compressed.levels().stream().anyMatch(level ->
                level.compressedBlocks() == null || !level.compressedBlocks().isDirect() || ((level.width() | level.height()) & 3) != 0)) {
            TesseraLogs.detail(LOGGER, "Atlas {} stays as it is: its smallest levels are not made of whole blocks of {}.", atlas.location(), compressed.target());
            return 0;
        }
        Object texture = null, view = null;
        try {
            // Everything that may not be there in some version comes before the first change.
            Held held = Held.by(atlas);
            Field mipViews = field(TextureAtlas.class, "mipViews");
            Object device = Vulkan.backend();
            Method createTexture = createTexture(device), createView = method(device, "createTextureView", 3);
            Object rgba = rgba(createTexture);
            CompressedLevel first = compressed.levels().get(0);
            format = wanted;
            try {
                texture = createTexture.invoke(device, atlas.location() + " (" + compressed.target() + ")", USAGE, rgba, first.width(), first.height(), 1, levels);
                view = createView.invoke(device, texture, 0, levels);
            } finally {
                format = 0;
            }
            for (CompressedLevel level : compressed.levels()) {
                write(texture, 0, level.level(), 0, 0, level.width(), level.height(), level.compressedBlocks());
            }
            Object[] frameViews = (Object[]) mipViews.get(atlas);
            List<Object> before = new ArrayList<>(Arrays.asList(frameViews));
            before.add(held.view());
            before.add(held.texture()); // closed once the frames that use it are drawn
            // The game draws the frames of animations through these: never into a compressed atlas.
            mipViews.set(atlas, Array.newInstance(mipViews.getType().getComponentType(), 0));
            try {
                held.replace(texture, view);
            } catch (Exception e) {
                mipViews.set(atlas, frameViews); // all as it was, or the atlas is left with a view of what is closed below
                held.replace(held.texture(), held.view());
                throw e;
            }
            before.forEach(VulkanTextures::close);
            TEXTURES.values().removeIf(VulkanTextures::isClosed);
            TEXTURES.put(--lastHandle, texture);
            return lastHandle;
        } catch (Exception e) {
            LOGGER.warn("Atlas {} stays as it is: this version's Vulkan is not known", atlas.location(), e);
            close(view);
            close(texture);
            return 0;
        }
    }

    private static Object rgba(Method createTexture) {
        return called(createTexture, "RGBA8_UNORM");
    }

    private static Object called(Method createTexture, String name) {
        return Arrays.stream(createTexture.getParameterTypes()[2].getEnumConstants())
                .filter(constant -> ((Enum<?>) constant).name().equals(name)).findFirst().orElseThrow();
    }

    /^* An image of our own and the view of it, in one of the game's formats. ^/
    static Object[] create(String name, String form, int width, int height, int levels) {
        Object image = null;
        try {
            Object device = Vulkan.backend();
            Method createTexture = createTexture(device);
            image = createTexture.invoke(device, name, USAGE, called(createTexture, form), width, height, 1, levels);
            return new Object[]{image, method(device, "createTextureView", 3).invoke(device, image, 0, levels)};
        } catch (ReflectiveOperationException | RuntimeException e) {
            close(image);
            throw new IllegalStateException("Tessera: a Vulkan image could not be made", e);
        }
    }

    static Object viewOf(TextureAtlas atlas) {
        try {
            return Held.by(atlas).view();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    // ---- textures outside atlases ----

    private static Boolean readsBack;

    /^* Whether images can be read back: the game's code is as it is known, and both of the hooks it takes are there. ^/
    static boolean readsBack() {
        if (readsBack == null) {
            try {
                Object device = Vulkan.backend(), encoder = method(device, "createCommandEncoder", 0).invoke(device);
                String code = device.getClass().getPackageName();
                Class.forName(code + ".VulkanConst", false, device.getClass().getClassLoader()).getDeclaredField("tessera$READABLE");
                encoder.getClass().getDeclaredField("tessera$LAYERS");
                method(encoder, "createFence", 0);
                copyToBuffer(encoder);
                createBuffer(device);
                readsBack = true;
            } catch (ReflectiveOperationException | RuntimeException e) {
                LOGGER.info("Textures outside atlases stay as they are: this version's Vulkan code cannot read them back ({})", e.toString());
                readsBack = false;
            }
        }
        return readsBack;
    }

    /^* What stands for the image a texture has now, another one each time it is loaded; 0 while it has none. ^/
    static int numberOf(Object texture) {
        try {
            return numberOfImage(Held.by(texture).texture());
        } catch (ReflectiveOperationException | RuntimeException e) {
            return 0;
        }
    }

    static int numberOfImage(Object image) {
        return image == null || isClosed(image) ? 0 : NUMBERS.computeIfAbsent(image, key -> ++lastNumber);
    }

    static Object imageOf(Object texture) {
        try {
            return Held.by(texture).texture();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /^* Width, height, sides and mip levels of the image a texture has, or null when it is not a plain one of 8 bits a channel. ^/
    static int[] sizeOf(Object texture) {
        try {
            Object image = Held.by(texture).texture(), form = method(image, "getFormat", 0).invoke(image);
            if (!((Enum<?>) form).name().equals("RGBA8_UNORM") || !image.getClass().getSimpleName().equals("VulkanGpuTexture")) {
                return null;
            }
            return new int[]{(int) method(image, "getWidth", 1).invoke(image, 0), (int) method(image, "getHeight", 1).invoke(image, 0),
                    (int) method(image, "getDepthOrLayers", 0).invoke(image), (int) method(image, "getMipLevels", 0).invoke(image)};
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    /^* The format of the blocks {@link #replace} gave a texture, or null. ^/
    static Target blocksOf(Object texture) {
        try {
            return BLOCKS.get(Held.by(texture).texture());
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    /^* An image on its way to memory. ^/
    static final class Reading implements AutoCloseable {

        private final Object buffer, fence;
        private final int bytes;

        private Reading(Object image, int width, int height, int sides, int levels, IntUnaryOperator bytesOf) throws ReflectiveOperationException {
            this.bytes = IntStream.range(0, levels).map(bytesOf).sum() * sides;
            Object device = Vulkan.backend(), encoder = method(device, "createCommandEncoder", 0).invoke(device);
            buffer = createBuffer(device).invoke(device, (Supplier<String>) () -> "Tessera: a texture read back", READ_BUFFER, (long) this.bytes);
            Object made = null;
            try {
                Method copy = copyToBuffer(encoder);
                long at = 0;
                for (int side = 0; side < sides; side++) {
                    layer = side;
                    for (int level = 0; level < levels; level++) {
                        int w = LooseTexture.size(width, level), h = LooseTexture.size(height, level);
                        if (copy.getParameterCount() == 8) {
                            copy.invoke(encoder, image, buffer, at, level, 0, 0, w, h);
                        } else {
                            copy.invoke(encoder, image, buffer, at, (Runnable) () -> { }, level, 0, 0, w, h); // up to 26.3
                        }
                        at += bytesOf.applyAsInt(level);
                    }
                }
                made = method(encoder, "createFence", 0).invoke(encoder);
            } finally {
                layer = 0;
                if (made == null) {
                    VulkanTextures.close(buffer);
                }
            }
            fence = made;
        }

        /^* The pixels, or null while the GPU has not got there. ^/
        ByteBuffer pixels() throws ReflectiveOperationException {
            if (!(boolean) method(fence, "awaitCompletion", 1).invoke(fence, 0L)) {
                return null;
            }
            Object view = method(buffer, "map", 4).invoke(buffer, 0L, (long) bytes, true, false);
            try {
                ByteBuffer mapped = (ByteBuffer) method(view, "data", 0).invoke(view);
                return ByteBuffer.allocateDirect(bytes).order(ByteOrder.LITTLE_ENDIAN).put(mapped.duplicate()).flip();
            } finally {
                VulkanTextures.close(view);
            }
        }

        @Override
        public void close() {
            VulkanTextures.close(fence);
            VulkanTextures.close(buffer);
        }
    }

    /^* Asks for a texture's image, as it is stored: every level of each side, of {@code bytesOf} a level. ^/
    static Reading read(Object texture, int width, int height, int sides, int levels, IntUnaryOperator bytesOf) throws ReflectiveOperationException {
        return new Reading(Held.by(texture).texture(), width, height, sides, levels, bytesOf);
    }

    /^* Gives a texture an image of blocks in place of the one it has: every level of each side. ^/
    static void replace(Object texture, String name, Target target, int width, int height, int sides, int levels, List<ByteBuffer> blocks) throws ReflectiveOperationException {
        Held held = Held.by(texture);
        Object device = Vulkan.backend(), image = null, view = null;
        Method createTexture = createTexture(device), createView = method(device, "createTextureView", 3);
        try {
            format = formatOf(target);
            try {
                int usage = (int) method(held.texture(), "usage", 0).invoke(held.texture()); // a cube map says so there
                image = createTexture.invoke(device, name + " (" + target + ")", usage, rgba(createTexture), width, height, sides, levels);
                view = createView.invoke(device, image, 0, levels);
            } finally {
                format = 0;
            }
            for (int i = 0; i < sides * levels; i++) {
                write(image, i / levels, i % levels, 0, 0, LooseTexture.size(width, i % levels), LooseTexture.size(height, i % levels), blocks.get(i));
            }
            Object oldView = held.view(), old = held.texture();
            BLOCKS.put(image, target);
            held.replace(image, view);
            image = view = null;
            close(oldView);
            close(old);
        } finally {
            close(view);
            close(image);
        }
    }

    private static Method createBuffer(Object device) throws ReflectiveOperationException {
        return Arrays.stream(device.getClass().getMethods()).filter(method -> method.getName().equals("createBuffer") && method.getParameterCount() == 3
                && method.getParameterTypes()[1] == int.class && method.getParameterTypes()[2] == long.class && !method.isBridge()).findFirst()
                .orElseThrow(NoSuchMethodException::new);
    }

    /^* The one that takes a region, with something to run afterwards up to 26.3. ^/
    private static Method copyToBuffer(Object encoder) throws ReflectiveOperationException {
        Method found = Arrays.stream(encoder.getClass().getMethods()).filter(method -> method.getName().equals("copyTextureToBuffer")
                && (method.getParameterCount() == 8 || method.getParameterCount() == 9) && !method.isBridge()).findFirst().orElseThrow(NoSuchMethodException::new);
        found.setAccessible(true);
        return found;
    }

    /^* The image and the view of it that a texture has. ^/
    private interface Held {

        Object texture();

        Object view();

        void replace(Object texture, Object view) throws ReflectiveOperationException;

        static Held by(Object texture) throws ReflectiveOperationException {
            //? >=26.4 {
            /^if (texture instanceof TextureEntryAccessor entry) {
                return of(entry);
            }
            TextureAtlas atlas = (TextureAtlas) texture;
            Field field = field(TextureAtlas.class, "texture");
            TextureResources held = atlas.getTexture();
            return new Held() {
                @Override
                public Object texture() {
                    return held.texture();
                }

                @Override
                public Object view() {
                    return held.textureView();
                }

                @Override
                public void replace(Object texture, Object view) throws ReflectiveOperationException {
                    TextureResources resources = new TextureResources((GpuTexture) texture, (GpuTextureView) view, held.sampler(), held.dumpModifier());
                    field.set(atlas, resources);
                    // The atlas tells the game's list of textures what it has, too.
                    Minecraft.getInstance().getTextureManager().registerProvider(atlas.location(), new ExternalTextureProvider(resources));
                }
            };
            ^///?} else {
            Class<?> type = net.minecraft.client.renderer.texture.AbstractTexture.class;
            Field textureField = field(type, "texture"), viewField = field(type, "textureView");
            Object heldTexture = textureField.get(texture), heldView = viewField.get(texture);
            return new Held() {
                @Override
                public Object texture() {
                    return heldTexture;
                }

                @Override
                public Object view() {
                    return heldView;
                }

                @Override
                public void replace(Object image, Object view) throws ReflectiveOperationException {
                    viewField.set(texture, view);
                    textureField.set(texture, image);
                }
            };
            //?}
        }

        //? >=26.4 {
        /^private static Held of(TextureEntryAccessor entry) {
            TextureResources held = entry.tessera$current() instanceof TextureResources resources ? resources : null;
            return new Held() {
                @Override
                public Object texture() {
                    return held == null ? null : held.texture();
                }

                @Override
                public Object view() {
                    return held == null ? null : held.textureView();
                }

                @Override
                public void replace(Object texture, Object view) {
                    entry.tessera$setCurrent(new TextureResources((GpuTexture) texture, (GpuTextureView) view, held.sampler(), held.dumpModifier()));
                }
            };
        }
        ^///?}
    }

    /^* One of the game's images or views, or null. ^/
    static void close(Object resource) {
        try {
            if (resource != null) {
                ((AutoCloseable) resource).close();
            }
        } catch (Exception e) {
            LOGGER.warn("A Vulkan image could not be closed", e);
        }
    }

    private static Method createTexture(Object device) throws ReflectiveOperationException {
        return Arrays.stream(device.getClass().getMethods()).filter(method -> method.getName().equals("createTexture") && method.getParameterCount() == 7
                && method.getParameterTypes()[0] == String.class && !method.isBridge()).findFirst().orElseThrow(NoSuchMethodException::new);
    }

    private static boolean isClosed(Object texture) {
        try {
            return (boolean) method(texture, "isClosed", 0).invoke(texture);
        } catch (ReflectiveOperationException e) {
            return false;
        }
    }

    /^* Overwrites whole blocks of an atlas. ^/
    static void write(int handle, int level, int x, int y, int width, int height, ByteBuffer blocks) {
        Object texture = TEXTURES.get(handle);
        if (texture != null) {
            write(texture, 0, level, x, y, width, height, blocks);
        }
    }

    static void write(Object texture, int side, int level, int x, int y, int width, int height, ByteBuffer blocks) {
        try {
            if (newEncoder == null) {
                newEncoder = method(Vulkan.backend(), "createCommandEncoder", 0); // looked for once: frames of animations are written every tick
            }
            Object encoder = newEncoder.invoke(Vulkan.backend());
            if (write == null) {
                Method found = Arrays.stream(encoder.getClass().getMethods()).filter(method -> method.getName().equals("writeToTexture")
                        && method.getParameterCount() == 8 && method.getParameterTypes()[1] == ByteBuffer.class).findFirst().orElseThrow();
                found.setAccessible(true);
                write = MethodHandles.lookup().unreflect(found).asType(MethodType.methodType(void.class, Object.class, Object.class,
                        ByteBuffer.class, int.class, int.class, int.class, int.class, int.class, int.class));
            }
            write.invokeExact(encoder, texture, blocks.duplicate(), level, side, x, y, width, height);
        } catch (Throwable e) {
            throw new IllegalStateException("Tessera: writing to a Vulkan image failed", e);
        }
    }

    static Method method(Object of, String name, int parameters) throws ReflectiveOperationException {
        for (Method method : of.getClass().getMethods()) {
            if (method.getName().equals(name) && method.getParameterCount() == parameters && !method.isBridge()) {
                method.setAccessible(true);
                return method;
            }
        }
        throw new NoSuchMethodException(of.getClass().getName() + "." + name);
    }

    private static Field field(Class<?> type, String name) throws ReflectiveOperationException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
*///?} else {
import net.bichal.mods.tessera.atlas.CompressedAtlas;
import net.bichal.mods.tessera.compress.CompressionPipeline.Target;
import net.minecraft.client.renderer.texture.TextureAtlas;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.function.IntUnaryOperator;

/** Compressed atlases where the game draws with Vulkan: from 26.2 on. */
final class VulkanTextures {

    private VulkanTextures() {
    }

    static boolean supportsBc() {
        return false;
    }

    static boolean supportsAstc() {
        return false;
    }

    static int replace(TextureAtlas atlas, CompressedAtlas compressed) {
        return 0;
    }

    static void write(int handle, int level, int x, int y, int width, int height, ByteBuffer blocks) {
    }

    static boolean readsBack() {
        return false;
    }

    static int numberOf(Object texture) {
        return 0;
    }

    static int[] sizeOf(Object texture) {
        return null;
    }

    static int numberOfImage(Object image) {
        return 0;
    }

    static Object imageOf(Object texture) {
        return null;
    }

    static void write(Object texture, int side, int level, int x, int y, int width, int height, ByteBuffer blocks) {
    }

    static Target blocksOf(Object texture) {
        return null;
    }

    static Reading read(Object texture, int width, int height, int sides, int levels, IntUnaryOperator bytesOf) throws ReflectiveOperationException {
        throw new UnsupportedOperationException();
    }

    static void replace(Object texture, String name, Target target, int width, int height, int sides, int levels, List<ByteBuffer> blocks) throws ReflectiveOperationException {
        throw new UnsupportedOperationException();
    }

    interface Reading extends AutoCloseable {

        ByteBuffer pixels() throws ReflectiveOperationException;

        @Override
        void close();
    }
}
//?}
