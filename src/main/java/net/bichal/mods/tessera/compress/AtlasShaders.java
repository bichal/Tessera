package net.bichal.mods.tessera.compress;

import net.bichal.mods.celeris.platform.Mods;
import net.bichal.mods.tessera.compat.ShaderMods;
import net.bichal.mods.tessera.compat.Vulkan;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.config.TextureFilter;
import net.bichal.mods.tessera.config.TextureView;
import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * What {@code animationsInShader} and {@code splitAnimations} ({@link ShaderAnimations}) and {@code textureFiltering} ({@link TextureFiltering})
 * share: the shaders that draw the block atlas are rewritten as text when the game or Sodium compiles them
 * ({@link AnimationShaders}), and read what they need from texture units the game does not use ({@link ShaderUnits}).
 */
public final class AtlasShaders {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/AtlasShaders");

    private static volatile boolean rewritten, verticesRewritten;

    /** The atlas a thread is laying out, for {@link #stitchedAtlas}. */
    private static final ThreadLocal<String> STITCHING = new ThreadLocal<>();

    private AtlasShaders() {
    }

    // ---- the shaders ----

    /** A shader about to be compiled; returns the source to compile. Render thread. */
    public static String rewrite(String source) {
        //? if =1.21.1 {
        net.bichal.mods.tessera.atlas.PagedBlocks.probe();
        if (net.bichal.mods.tessera.atlas.PagedBlocks.enabled()) {
            String paged = Health.guard(Module.PAGES, () -> net.bichal.mods.tessera.atlas.PageShader.rewrite(source), source);
            if (!paged.equals(source)) {
                if (ShaderCheck.accepted(List.of(source), List.of(paged))) {
                    return paged;
                }
                net.bichal.mods.tessera.atlas.PagedBlocks.refuse();
            }
        }
        //?}
        String patched = Health.guard(Module.SHADERS, () -> rewriteForSettings(source), source);
        if (patched.equals(source) || !ShaderCheck.accepted(List.of(source), List.of(patched))) {
            return source;
        }
        inUse(source);
        return patched;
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
        if (patched == sources || !ShaderCheck.accepted(List.copyOf(sources.values()), List.copyOf(patched.values()))) {
            return sources;
        }
        sources.forEach((shader, source) -> {
            if (!patched.get(shader).equals(source)) {
                inUse(source);
            }
        });
        return patched;
    }

    /** With Vulkan: a fragment shader about to be compiled; returns the source to try instead, or null. Any thread. */
    static String rewriteForVulkan(String source) {
        if (!source.contains("sampler2D")) {
            return null;
        }
        String patched = Health.guard(Module.SHADERS, () -> {
            Config.inUse();
            return rewrite(source, TextureFiltering.mode());
        }, source);
        return patched.equals(source) ? null : patched;
    }

    /** One of those works. */
    static void accepted() {
        rewritten = true;
    }

    /** The game gets what Tessera made of this shader. */
    private static void inUse(String source) {
        if (source.contains("gl_Position")) {
            verticesRewritten = true;
        } else {
            rewritten = true;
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
        if (!ShaderUnits.supported() || !ShaderUnits.streaming()) {
            return source;
        }
        String patched = AnimationShaders.patchVertices(source, setup(false, null), ShaderUnits.IMAGE_UNIT, sampler);
        return patched == null ? source : patched;
    }

    /** Whether the shaders can draw an atlas that begins at a lower mip level, and say what is near. */
    static boolean streams() {
        return ShaderUnits.streaming() && rewritten && verticesRewritten;
    }

    private static AnimationShaders.Setup setup(boolean animations, FilterShaders.Mode filter) {
        return new AnimationShaders.Setup(animations ? ShaderUnits.mapUnit() : -1, ShaderUnits.framesUnit(), filter,
                ShaderUnits.spritesUnit(), ShaderUnits.atlasUnit(), ShaderUnits.detailUnit(), ShaderUnits.poolUnit(),
                ShaderUnits.viewUnit(), ShaderUnits.groundUnit(), animations && ShaderAnimations.split() ? ShaderUnits.movingUnit() : -1);
    }

    /** With this filter, whatever the settings say; null for none (self-test). */
    public static String rewrite(String source, TextureFilter filter, int anisotropy, float bias) {
        return rewrite(source, filter == null ? null : new FilterShaders.Mode(filter, anisotropy, bias, TextureView.OFF));
    }

    /** With this filter and view (self-test). */
    public static String rewrite(String source, TextureFilter filter, int anisotropy, float bias, TextureView view) {
        return rewrite(source, new FilterShaders.Mode(filter, anisotropy, bias, view));
    }

    /** For a streamed atlas (self-test). */
    public static String rewriteStreamed(String source, TextureFilter filter, int anisotropy, TextureView view) {
        return rewrite(source, new FilterShaders.Mode(filter, anisotropy, 0.0F, view, true, false, true));
    }

    /** For the textures of entities alone (self-test). */
    public static String rewriteForEntities(String source, TextureFilter filter, int anisotropy) {
        return rewrite(source, new FilterShaders.Mode(filter, anisotropy, 0.0F, TextureView.OFF, false, true, false));
    }

    private static String rewrite(String source, FilterShaders.Mode filter) {
        return rewrite(source, filter, null);
    }

    private static String rewrite(String source, FilterShaders.Mode filter, String sampler) {
        if (!ShaderAnimations.enabled() && filter == null || !ShaderUnits.supported()) {
            return source;
        }
        boolean animations = ShaderAnimations.enabled();
        if (filter != null) {
            filter = filter.where(ShaderUnits.streaming(), EntityMipmaps.supported(), ShaderUnits.places());
        }
        if (!animations && filter == null) {
            return source;
        }
        String patched = AnimationShaders.patch(source, setup(animations, filter), sampler);
        return patched == null ? source : patched;
    }

    /** Whether any shader has been rewritten since the game started. */
    static boolean rewritten() {
        return rewritten;
    }

    /**
     * Whether shaders can be rewritten at all: not on macOS, whose OpenGL is too old. The driver is asked later.
     */
    public static boolean possibleHere() {
        return Vulkan.active() ? VulkanShaders.hooked() : !Mods.isLoaded("vulkanmod") && !System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("mac")
                && (Mods.hasClass("com.mojang.blaze3d.opengl.GlStateManager")
                || Mods.hasClass("com.mojang.renderpearl.backend.opengl.GlStateManager")
                || Mods.hasClass("com.mojang.blaze3d.platform.GlStateManager"));
    }

    // What the driver has said it cannot, once it was asked. Any thread.

    /** The shaders stay as they are. */
    public static boolean refused() {
        return ShaderUnits.unsupported();
    }

    /** {@code mipStreaming}. */
    public static boolean cannotStream() {
        return ShaderUnits.cannotStream();
    }

    /** What needs to know where in the world a pixel is: {@code surfaceRelief} and the like. */
    public static boolean cannotPlace() {
        return ShaderUnits.cannotPlace();
    }

    /** An atlas was created: asks the driver now, before any is laid out on other threads. Render thread. */
    public static void prepare() {
        //? if =1.21.1
        net.bichal.mods.tessera.atlas.PagedBlocks.probe();
        if (ShaderAnimations.enabled() || TextureFiltering.mode() != null) {
            ShaderUnits.supported();
            VulkanShaders.prepare();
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
        boolean inUse = ShaderMods.packInUse();
        if (inUse != packWasInUse) {
            packWasInUse = inUse;
            if (inUse == (ShaderAnimations.playingLayout() != null || TextureFiltering.active())) {
                LOGGER.info("A shader pack was turned {}; reloading resources so that {} the block atlas.",
                        inUse ? "on" : "off", inUse ? "the pack reads" : "Tessera's shaders read");
                net.minecraft.client.Minecraft.getInstance().reloadResourcePacks();
            }
        }
    }

    static int gcd(int a, int b) {
        return b == 0 ? a : gcd(b, a % b);
    }
}
