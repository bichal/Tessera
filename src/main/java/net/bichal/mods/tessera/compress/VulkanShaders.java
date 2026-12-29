package net.bichal.mods.tessera.compress;

//? >=26.1 {
/*import com.mojang.blaze3d.systems.RenderSystem;
import net.bichal.mods.tessera.compat.Vulkan;
import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.resources.Identifier;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToLongFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/^*
 * What the rewritten shaders ({@link AtlasShaders}) need where the game draws with Vulkan. It has no texture units there: a pipeline has a list of what
 * its shaders read, each by its name, and a render pass has to be given all of it. So the text of a shader is rewritten as the game compiles it, the
 * textures of {@link ShaderUnits} are added to the list, and to every render pass.
 *
 * <p>From 26.3 on; the classes this takes are not in the version it is compiled with.
 ^/
public final class VulkanShaders {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/VulkanShaders");
    private static final int FRAGMENT = 1;
    private static final Pattern VERSION = Pattern.compile("#version[^\\n]*\\n");
    private static final Pattern SAMPLING = Pattern.compile("(?m)^[ \\t]*#include[ \\t]*<minecraft:(texture_sampling\\.glsl)>[^\\n]*\\n");
    private static final Pattern DECLARED = Pattern.compile("(?m)^\\s*uniform\\s+sampler2D\\s+Sampler0\\s*;[^\\n]*\\n");

    private static Boolean hooked;
    /^* By the name a shader has for it: the view and the sampler. Render thread. ^/
    private static final Map<String, Object> BOUND = new HashMap<>();
    private static boolean prepared;
    private static Constructor<?> pair;
    private static Field uniforms;

    private VulkanShaders() {
    }

    /^* Whether the game's code is as it is known, and all of this reaches it. Any thread. ^/
    static synchronized boolean hooked() {
        if (hooked == null) {
            try {
                has("tessera$REWRITES", "com.mojang.blaze3d.pipeline.GlslCompiler", "com.mojang.renderpearl.frontend.shaders.GlslCompiler");
                has("tessera$LISTS", "com.mojang.blaze3d.pipeline.PipelineBuilder", "com.mojang.renderpearl.frontend.shaders.PipelineBuilder");
                has("tessera$PREPARES", "com.mojang.renderpearl.frontend.FrontendCommandEncoder");
                has("tessera$GIVES", "com.mojang.renderpearl.frontend.FrontendRenderPass");
                uniforms = find("com.mojang.renderpearl.frontend.FrontendRenderPass").getDeclaredField("uniforms");
                uniforms.setAccessible(true);
                pair = find("com.mojang.renderpearl.util.TextureViewAndSampler").getDeclaredConstructors()[0];
                pair.setAccessible(true);
                Shaderc.STATUS.getName(); // that it is there
                hooked = true;
            } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
                LOGGER.info("The shaders stay as they are: this version's Vulkan code is not known ({})", e.toString());
                hooked = false;
            }
        }
        return hooked;
    }

    private static Class<?> find(String name) throws ClassNotFoundException {
        return Class.forName(name, false, VulkanShaders.class.getClassLoader());
    }

    private static void has(String field, String... classes) throws ReflectiveOperationException {
        for (int i = 0; ; i++) {
            try {
                find(classes[i]).getDeclaredField(field);
                return;
            } catch (ClassNotFoundException e) {
                if (i + 1 == classes.length) {
                    throw e;
                }
            }
        }
    }

    // ---- the text of the shaders ----

    /^* The library the game compiles its shaders with. ^/
    private static final class Shaderc {

        static final Method STATUS, MESSAGE, RELEASE;

        static {
            try {
                Class<?> library = find("org.lwjgl.util.shaderc.Shaderc");
                STATUS = library.getMethod("shaderc_result_get_compilation_status", long.class);
                MESSAGE = library.getMethod("shaderc_result_get_error_message", long.class);
                RELEASE = library.getMethod("shaderc_result_release", long.class);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /^*
     * The game compiles a shader. Any thread.
     *
     * @param compile does it, with the text it is given, and returns what came out
     ^/
    public static long compile(ByteBuffer source, int kind, ToLongFunction<ByteBuffer> compile) {
        if (kind != FRAGMENT || !Vulkan.active() || !hooked()) {
            return compile.applyAsLong(source);
        }
        String text = Health.guard(Module.SHADERS, () -> withSampling(MemoryUtil.memUTF8(source)), null);
        String patched = text == null ? null : AtlasShaders.rewriteForVulkan(text);
        if (patched == null) {
            return compile.applyAsLong(source);
        }
        ByteBuffer ours = MemoryUtil.memUTF8(latest(patched), false);
        try {
            long result = compile.applyAsLong(ours);
            if ((int) Shaderc.STATUS.invoke(null, result) == 0) {
                AtlasShaders.accepted();
                return result;
            }
            Health.fail(Module.SHADERS, "the game's compiler does not take a rewritten shader", new IllegalStateException((String) Shaderc.MESSAGE.invoke(null, result)));
            Shaderc.RELEASE.invoke(null, result);
        } catch (ReflectiveOperationException e) {
            Health.fail(Module.SHADERS, "a rewritten shader could not be compiled", e);
        } finally {
            MemoryUtil.memFree(ours);
        }
        return compile.applyAsLong(source);
    }

    /^* The compiler has as parts of the language what OpenGL has as extensions, of which it does not know all. ^/
    static String latest(String source) {
        return VERSION.matcher(source).replaceFirst("#version 450\n").replaceAll("#extension GL_ARB_(shading_language_420pack|texture_query_levels|texture_query_lod) : enable\n", "")
                .replaceAll("#ifdef GL_ARB_texture_query_(lod|levels)", "#if 1").replace("textureQueryLOD(", "textureQueryLod(");
    }

    /^* With the game's functions for the terrain in the text itself, as one of them is replaced. The compiler would only put them there later. ^/
    private static String withSampling(String source) {
        Matcher include = SAMPLING.matcher(source);
        if (!include.find()) {
            return source;
        }
        String rest = source.substring(0, include.start()) + source.substring(include.end());
        Matcher declared = DECLARED.matcher(rest);
        var file = Minecraft.getInstance().getResourceManager().getResource(Identifier.withDefaultNamespace("shaders/include/" + include.group(1)));
        if (file.isEmpty() || !declared.find()) {
            return source;
        }
        try (InputStream in = file.get().open()) {
            return rest.substring(0, declared.end()) + new String(in.readAllBytes(), StandardCharsets.UTF_8) + "\n" + rest.substring(declared.end());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ---- what they read ----

    /^* What a pipeline's shaders may read, with ours. Those that they do not are left out of it by the game. ^/
    public static List<Object> withOurs(List<Object> described, Class<?> kinds, Class<?> description) {
        if (!Vulkan.active() || !hooked()) {
            return described;
        }
        List<Object> all = new ArrayList<>(described);
        try {
            Object sampled = Arrays.stream(kinds.getEnumConstants()).filter(kind -> ((Enum<?>) kind).name().equals("COMBINED_IMAGE_SAMPLER")).findFirst().orElseThrow();
            Constructor<?> make = description.getConstructor(String.class, kinds);
            for (String name : ShaderUnits.NAMES) {
                all.add(make.newInstance(name, sampled));
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        return all;
    }

    /^* {@link #withOurs} with the classes of this version. ^/
    public static List<Object> withOurs(List<Object> described) {
        try {
            return withOurs(described, find("com.mojang.renderpearl.api.pipeline.UniformType"),
                    find("com.mojang.renderpearl.api.pipeline.BindGroupLayout$UniformDescription"));
        } catch (ClassNotFoundException e) {
            return described; // hooked() is false then
        }
    }

    /^* Before anything is drawn: there is something to read for every shader that asks. ^/
    public static void prepare() {
        if (!prepared && Vulkan.active() && ShaderUnits.supported()) {
            prepared = true;
            ShaderUnits.bindEmpty();
        }
    }

    /^* A render pass begins. ^/
    public static void give(Object pass) {
        if (!BOUND.isEmpty()) {
            try {
                @SuppressWarnings("unchecked")
                Map<String, Object> given = (Map<String, Object>) uniforms.get(pass);
                given.putAll(BOUND);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    private static Object sampler(boolean linear) throws ReflectiveOperationException {
        Object cache = RenderSystem.getSamplerCache();
        Method get = VulkanTextures.method(cache, "getClampToEdge", 2);
        Object filter = Arrays.stream(get.getParameterTypes()[0].getEnumConstants()).filter(one -> ((Enum<?>) one).name().equals(linear ? "LINEAR" : "NEAREST"))
                .findFirst().orElseThrow();
        return get.invoke(cache, filter, true);
    }

    private static void bind(int unit, Object view, boolean linear) {
        try {
            BOUND.put(ShaderUnits.nameOf(unit), pair.newInstance(view, sampler(linear)));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /^* The image an atlas has now, with its texels blended. ^/
    static void bind(int unit, TextureAtlas atlas) {
        bind(unit, VulkanTextures.viewOf(atlas), true);
    }

    static final class Image extends ShaderTexture {

        private final int unit;
        private final Kind kind;
        private final boolean linear;
        private Object texture, view;

        Image(int unit, Kind kind, int width, int height, int last, boolean linear) {
            this.unit = unit;
            this.kind = kind;
            this.linear = linear;
            Object[] made = VulkanTextures.create("Tessera: " + ShaderUnits.nameOf(unit), kind.vulkan, width, height, last + 1);
            texture = made[0];
            view = made[1];
        }

        @Override
        void write(int level, int x, int y, int width, int height, long address, int stride) {
            if (stride == width) {
                VulkanTextures.write(texture, 0, level, x, y, width, height, MemoryUtil.memByteBuffer(address, width * height * kind.bytes));
                return;
            }
            long row = (long) width * kind.bytes;
            ByteBuffer rows = MemoryUtil.memAlloc(Math.toIntExact(row * height));
            try {
                for (int i = 0; i < height; i++) {
                    MemoryUtil.memCopy(address + (long) i * stride * kind.bytes, MemoryUtil.memAddress0(rows) + i * row, row);
                }
                VulkanTextures.write(texture, 0, level, x, y, width, height, rows);
            } finally {
                MemoryUtil.memFree(rows);
            }
        }

        @Override
        void bind() {
            VulkanShaders.bind(unit, view, linear);
        }

        @Override
        void close() {
            VulkanTextures.close(view);
            VulkanTextures.close(texture);
            view = texture = null;
        }
    }
}
*///?} else {
import net.minecraft.client.renderer.texture.TextureAtlas;

/** Vulkan is a choice from 26.2 on. */
public final class VulkanShaders {

    private VulkanShaders() {
    }

    static boolean hooked() {
        return false;
    }

    public static void prepare() {
    }

    static void bind(int unit, TextureAtlas atlas) {
    }

    static final class Image extends ShaderTexture {

        Image(int unit, Kind kind, int width, int height, int last, boolean linear) {
            throw new UnsupportedOperationException();
        }

        @Override
        void write(int level, int x, int y, int width, int height, long address, int stride) {
        }

        @Override
        void bind() {
        }

        @Override
        void close() {
        }
    }
}
//?}
