package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.health.Module;
import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.compat.ModCompat;
import net.bichal.mods.tessera.compat.TesseraCompat;
import net.bichal.mods.tessera.compat.Vulkan;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.config.TextureView;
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

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * What {@code animationsInShader} ({@link ShaderAnimations}) and {@code textureFiltering} ({@link TextureFiltering})
 * share: the shaders that draw the block atlas are rewritten as text when the game or Sodium compiles them
 * ({@link AnimationShaders}), and read what they need from texture units the game does not use.
 */
public final class AtlasShaders {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/AtlasShaders");

    /** Units of ours, the last ones there are: the game uses the first twelve at most. */
    private static final int UNITS = 4;
    /** With those of {@link AtlasStreaming}. */
    private static final int STREAMING_UNITS = 2;
    /** With those of {@link SceneView} and {@link GroundMap}. */
    private static final int PLACE_UNITS = 2;
    /** For the buffer its vertex shaders write to: OpenGL has eight at least, and the game uses none. */
    static final int IMAGE_UNIT = 7;

    private static volatile int firstUnit;
    private static volatile boolean unitsKnown;
    private static boolean directAccess;
    private static boolean rewritten;
    private static volatile boolean streaming;
    /** Whether there are units for where in the world a pixel is. */
    private static volatile boolean places;
    private static int ourUnits;
    private static boolean verticesRewritten;

    /** The atlas a thread is laying out, for {@link #stitchedAtlas}. */
    private static final ThreadLocal<String> STITCHING = new ThreadLocal<>();

    private AtlasShaders() {
    }

    // ---- the shaders ----

    /** A shader about to be compiled; returns the source to compile. Render thread. */
    public static String rewrite(String source) {
        String patched = Health.guard(Module.SHADERS, () -> rewriteForSettings(source), source);
        return patched.equals(source) || accepted(List.of(source), List.of(patched)) ? patched : source;
    }

    private static String rewriteForSettings(String source) {
        if (source.contains("gl_Position")) {
            Config.inUse();
            FilterShaders.Mode mode = TextureFiltering.mode();
            return mode == null || !mode.streamed() ? source : rewriteVertices(source);
        }
        if (!source.contains("sampler2D")) {
            return source;
        }
        Config.inUse();
        return rewrite(source, TextureFiltering.mode());
    }

    /**
     * The shaders of a program, about to be compiled, where the game has given everything in them other names (from 26.3 on);
     * returns the sources to compile. Render thread.
     *
     * @param sources by what the game knows each of them by, which says its name
     */
    public static Map<Object, String> rewriteProgram(Map<Object, String> sources) {
        Map<Object, String> patched = Health.guard(Module.SHADERS, () -> rewriteProgramForSettings(sources), sources);
        return patched == sources || accepted(List.copyOf(sources.values()), List.copyOf(patched.values())) ? patched : sources;
    }

    // ---- whether the driver takes them ----

    /** The shaders of ours the driver has taken: each reload compiles them again. */
    private static final Set<List<Integer>> ACCEPTED = new HashSet<>();

    /**
     * Whether the driver compiles what Tessera made of some shaders, which together are a program if there are several. The game
     * stops with a crash when it does not compile one, so it is tried before the game does; what it was before is used then, and the
     * module is turned off. Render thread.
     */
    private static boolean accepted(List<String> sources, List<String> patched) {
        List<Integer> key = patched.stream().map(String::hashCode).toList();
        if (ACCEPTED.contains(key)) {
            return true;
        }
        String wrong = complaint(Health.breaks("GLSL") ? patched.stream().map(source -> source + "\nbroken").toList() : patched);
        if (wrong == null) {
            ACCEPTED.add(key);
            return true;
        }
        if (complaint(sources) == null) { // else it was wrong before
            LOGGER.error("The driver does not take a shader of Tessera's: {}", wrong);
            Health.fail(Module.SHADERS, "the graphics driver does not take one of its shaders", null);
        }
        return false;
    }

    /** What the driver has against some shaders, or null. */
    private static String complaint(List<String> sources) {
        int program = GL20.glCreateProgram();
        int[] shaders = new int[sources.size()];
        try {
            for (int i = 0; i < shaders.length; i++) {
                shaders[i] = GL20.glCreateShader(sources.get(i).contains("gl_Position") ? GL20.GL_VERTEX_SHADER : GL20.GL_FRAGMENT_SHADER);
                GL20.glShaderSource(shaders[i], sources.get(i));
                GL20.glCompileShader(shaders[i]);
                if (GL20.glGetShaderi(shaders[i], GL20.GL_COMPILE_STATUS) != GL11.GL_TRUE) {
                    return "it does not compile: " + GL20.glGetShaderInfoLog(shaders[i], 2000);
                }
                GL20.glAttachShader(program, shaders[i]);
            }
            if (shaders.length > 1) {
                GL20.glLinkProgram(program);
                if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) != GL11.GL_TRUE) {
                    return "they do not link: " + GL20.glGetProgramInfoLog(program, 2000);
                }
            }
            return null;
        } finally {
            GL20.glDeleteProgram(program);
            for (int shader : shaders) {
                GL20.glDeleteShader(shader); // 0 is ignored
            }
        }
    }

    private static Map<Object, String> rewriteProgramForSettings(Map<Object, String> sources) {
        Object vertex = null, fragment = null;
        for (Map.Entry<Object, String> shader : sources.entrySet()) {
            if (String.valueOf(shader.getKey()).contains("post/")) {
                return sources; // reads what has been drawn, not textures
            }
            if (shader.getValue().contains("gl_Position")) {
                vertex = shader.getKey();
            } else {
                fragment = shader.getKey();
            }
        }
        String sampler = fragment == null ? null : AnimationShaders.sampled(sources.get(fragment));
        if (sampler == null) {
            return sources;
        }
        Config.inUse();
        FilterShaders.Mode mode = TextureFiltering.mode();
        String patched = rewrite(sources.get(fragment), mode, sampler);
        if (patched.equals(sources.get(fragment))) {
            return sources;
        }
        Map<Object, String> rewrittenSources = new IdentityHashMap<>(sources);
        rewrittenSources.put(fragment, patched);
        if (vertex != null && mode != null && mode.streamed()) {
            rewrittenSources.put(vertex, rewriteVertices(sources.get(vertex), sampler));
        }
        return rewrittenSources;
    }

    /** A vertex shader, for a streamed atlas. */
    public static String rewriteVertices(String source) {
        return rewriteVertices(source, null);
    }

    private static String rewriteVertices(String source, String sampler) {
        if (!supported() || !streaming) {
            return source;
        }
        String patched = AnimationShaders.patchVertices(source, setup(false, null), IMAGE_UNIT, sampler);
        verticesRewritten |= patched != null;
        return patched == null ? source : patched;
    }

    /** Whether the shaders can draw an atlas that begins at a lower mip level, and say what is near. */
    static boolean streams() {
        return streaming && rewritten && verticesRewritten;
    }

    /** What the driver has said it cannot, once it was asked. Any thread. */
    static boolean cannotStream() {
        return unitsKnown && !streaming;
    }

    private static AnimationShaders.Setup setup(boolean animations, FilterShaders.Mode filter) {
        return new AnimationShaders.Setup(animations ? mapUnit() : -1, framesUnit(), filter, spritesUnit(), atlasUnit(), detailUnit(), poolUnit(),
                viewUnit(), groundUnit());
    }

    /** With this filter, whatever the settings say; null for none (self-test). */
    public static String rewrite(String source, net.bichal.mods.tessera.config.TextureFilter filter, int anisotropy, float bias) {
        return rewrite(source, filter == null ? null : new FilterShaders.Mode(filter, anisotropy, bias, TextureView.OFF));
    }

    /** With this filter and view (self-test). */
    public static String rewrite(String source, net.bichal.mods.tessera.config.TextureFilter filter, int anisotropy, float bias, TextureView view) {
        return rewrite(source, new FilterShaders.Mode(filter, anisotropy, bias, view));
    }

    /** For a streamed atlas (self-test). */
    public static String rewriteStreamed(String source, net.bichal.mods.tessera.config.TextureFilter filter, int anisotropy, TextureView view) {
        return rewrite(source, new FilterShaders.Mode(filter, anisotropy, 0.0F, view, true, false, true));
    }

    /** For the textures of entities alone (self-test). */
    public static String rewriteForEntities(String source, net.bichal.mods.tessera.config.TextureFilter filter, int anisotropy) {
        return rewrite(source, new FilterShaders.Mode(filter, anisotropy, 0.0F, TextureView.OFF, false, true, false));
    }

    private static String rewrite(String source, FilterShaders.Mode filter) {
        return rewrite(source, filter, null);
    }

    private static String rewrite(String source, FilterShaders.Mode filter, String sampler) {
        boolean animations = ShaderAnimations.enabled();
        if (!animations && filter == null || !supported()) {
            return source;
        }
        if (filter != null) {
            filter = filter.where(streaming, EntityMipmaps.supported(), places);
        }
        if (!animations && filter == null) {
            return source;
        }
        String patched = AnimationShaders.patch(source, setup(animations, filter), sampler);
        if (patched == null) {
            return source;
        }
        rewritten = true;
        return patched;
    }

    /** Whether any shader has been rewritten since the game started. */
    static boolean rewritten() {
        return rewritten;
    }

    /**
     * Whether shaders can be rewritten at all: not on macOS, whose OpenGL is too old. The driver is asked later.
     */
    public static boolean possibleHere() {
        return !Vulkan.active() && !System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("mac")
                && (TesseraCompat.hasClass("com.mojang.blaze3d.opengl.GlStateManager")
                || TesseraCompat.hasClass("com.mojang.renderpearl.backend.opengl.GlStateManager")
                || TesseraCompat.hasClass("com.mojang.blaze3d.platform.GlStateManager"));
    }

    /** An atlas was created: asks the driver now, before any is laid out on other threads. Render thread. */
    public static void prepare() {
        if (ShaderAnimations.enabled() || TextureFiltering.mode() != null) {
            supported();
        }
    }

    /** Whether the driver has what the rewritten shaders need. The first time, gives every unit of ours something to read. */
    static boolean supported() {
        if (!unitsKnown) {
            unitsKnown = true;
            GLCapabilities caps;
            try {
                caps = GL.getCapabilities();
            } catch (IllegalStateException e) {
                LOGGER.info("The shaders stay as they are: the game does not draw with OpenGL.");
                return false;
            }
            int units = GL11.glGetInteger(GL20.GL_MAX_TEXTURE_IMAGE_UNITS);
            // By what the driver has, not by the version alone: the game asks for OpenGL 3.2, and on Windows that is what it gets.
            if ((caps.OpenGL42 || caps.GL_ARB_shading_language_420pack) && (caps.OpenGL33 || caps.GL_ARB_sampler_objects) && units >= 12 + UNITS) {
                directAccess = caps.OpenGL45 || caps.GL_ARB_direct_state_access;
                streaming = (caps.OpenGL42 || caps.GL_ARB_shader_image_load_store) && units >= 12 + UNITS + STREAMING_UNITS
                        && GL11.glGetInteger(GL42.GL_MAX_VERTEX_IMAGE_UNIFORMS) > 0 && TesseraCompat.canHideLevels();
                places = units >= 12 + UNITS + STREAMING_UNITS + PLACE_UNITS;
                ourUnits = UNITS + (streaming ? STREAMING_UNITS : 0) + (places ? PLACE_UNITS : 0);
                firstUnit = Math.min(units, 32) - ourUnits;
                ShaderAnimations.bindEmpty();
                TextureFiltering.bindEmpty();
                if (places) {
                    SceneView.bindEmpty();
                    GroundMap.bindEmpty();
                }
            } else {
                LOGGER.info("The shaders stay as they are: this driver cannot (GL_ARB_shading_language_420pack {}, GL_ARB_sampler_objects {}, {} texture units).",
                        caps.GL_ARB_shading_language_420pack, caps.GL_ARB_sampler_objects, units);
            }
        }
        return firstUnit != 0;
    }

    /** Whether the driver was asked and cannot. Any thread. */
    static boolean unsupported() {
        return unitsKnown && firstUnit == 0;
    }

    private static volatile Boolean drawTheBlocks;

    /**
     * Whether the shaders that draw the blocks pass through {@link #rewrite}: the game's do, and Sodium's, which
     * compiled them itself until Minecraft 26.2, where it leaves that to the game. Any thread.
     */
    static boolean drawTheBlocks() {
        Boolean known = drawTheBlocks;
        if (known == null) {
            String other = ModCompat.isLoaded("nvidium") ? "nvidium" : ModCompat.isLoaded("embeddium") ? "embeddium"
                    : ModCompat.isLoaded("sodium") && !sodiumIsHooked() ? "this version of Sodium" : null;
            if (other != null) {
                LOGGER.info("Shader animations and texture filtering stay off: {} draws the blocks with shaders Tessera does not reach.", other);
            }
            drawTheBlocks = known = other == null;
        }
        return known;
    }

    private static boolean sodiumIsHooked() {
        String shaders = "net.caffeinemc.mods.sodium.client.gl.shader.";
        try {
            Class.forName(shaders + "ShaderWorkarounds", false, AtlasShaders.class.getClassLoader()).getDeclaredField("tessera$REWRITES");
            return true;
        } catch (ReflectiveOperationException | LinkageError e) {
            return !TesseraCompat.hasClass(shaders + "GlShader")
                    && TesseraCompat.hasClass("net.caffeinemc.mods.sodium.client.render.chunk.ShaderChunkRenderer");
        }
    }

    // ---- the atlas ----

    public static boolean isBlocks(String atlas) {
        return atlas.endsWith("textures/atlas/blocks.png");
    }

    /**
     * The shaders tell the atlas by its size and proportions. It gets a size textures do not come in: those of
     * entities or the GUI are square, or a power of two high.
     */
    static boolean tellsApart(int width, int height) {
        return Integer.bitCount(height) != 1 && height != width;
    }

    /** The game starts laying out {@code atlas} on this thread; null when it is done. */
    public static void stitching(String atlas) {
        if (atlas == null) {
            STITCHING.remove();
        } else {
            STITCHING.set(atlas);
        }
    }

    /** The atlas being laid out on this thread, or null. */
    static String stitchedAtlas() {
        return STITCHING.get();
    }

    // ---- a shader pack turned on or off ----

    private static boolean packWasInUse;
    private static int ticks;

    /** Once per client tick: with a shader pack turned on or off, the atlas has to be laid out again. */
    public static void tick() {
        TextureFiltering.tick();
        if (++ticks % 20 != 0 || !ShaderAnimations.enabled() && TextureFiltering.mode() == null) {
            return;
        }
        boolean inUse = shaderPackInUse();
        if (inUse != packWasInUse) {
            packWasInUse = inUse;
            if (inUse == (ShaderAnimations.playingLayout() != null || TextureFiltering.active())) {
                LOGGER.info("A shader pack was turned {}; reloading resources so that {} the block atlas.",
                        inUse ? "on" : "off", inUse ? "the pack reads" : "Tessera's shaders read");
                net.minecraft.client.Minecraft.getInstance().reloadResourcePacks();
            }
        }
    }

    private static java.lang.reflect.Method loadedPack, packQuery;
    private static Object packApi;
    private static boolean packApiKnown;

    /**
     * Iris (Oculus has the same classes). Its API only answers in a world, so the pack it has loaded, which it does
     * before the first atlas is laid out, comes first: else the game would load its resources twice. Any thread.
     */
    public static synchronized boolean shaderPackInUse() {
        if (!packApiKnown) {
            packApiKnown = true;
            try {
                loadedPack = Class.forName("net.irisshaders.iris.Iris").getMethod("getCurrentPack");
            } catch (ReflectiveOperationException | LinkageError e) {
                try {
                    Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
                    packApi = api.getMethod("getInstance").invoke(null);
                    packQuery = api.getMethod("isShaderPackInUse");
                } catch (ReflectiveOperationException | LinkageError none) {
                    return false; // not installed
                }
            }
        }
        try {
            return loadedPack != null ? ((java.util.Optional<?>) loadedPack.invoke(null)).isPresent()
                    : packQuery != null && (boolean) packQuery.invoke(packApi);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }

    // ---- texture units ----

    static int mapUnit() {
        return framesUnit() - 1;
    }

    static int framesUnit() {
        return firstUnit + ourUnits - 1;
    }

    /** These two only when it {@link #streams}. */
    static int detailUnit() {
        return firstUnit + 2;
    }

    static int poolUnit() {
        return firstUnit + 3;
    }

    /** These two only where there are {@link #places}. */
    static int viewUnit() {
        return firstUnit + 2 + (streaming ? STREAMING_UNITS : 0);
    }

    static int groundUnit() {
        return viewUnit() + 1;
    }

    /** What the driver has said it cannot, once it was asked. Any thread. */
    static boolean cannotPlace() {
        return unitsKnown && !places;
    }

    static int spritesUnit() {
        return firstUnit;
    }

    static int atlasUnit() {
        return firstUnit + 1;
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
            TesseraCompat.resetUnpackState();
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, 0);
            upload.run();
        });
        GL33.glBindSampler(unit, 0);
    }

    /** Does something with a texture of ours in its unit, with the game's unpack state out of the way. */
    static void write(int texture, int unit, Runnable upload) {
        TesseraCompat.resetUnpackState();
        in(unit, texture, upload);
    }

    /** Overwrites a whole table of floats, four to a texel, and leaves it in the unit it is for. */
    static void update(int texture, int unit, int width, int height, java.nio.FloatBuffer data) {
        TesseraCompat.resetUnpackState();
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
        TesseraCompat.resetUnpackState();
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
        if (then != null) {
            then.run();
        }
        GL13.glActiveTexture(active);
    }

    static int gcd(int a, int b) {
        return b == 0 ? a : gcd(b, a % b);
    }
}
