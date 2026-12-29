package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.atlas.Encoding;
import net.bichal.mods.tessera.compat.GlTextures;
import net.bichal.mods.tessera.compat.Vulkan;
import net.bichal.mods.tessera.compress.CompressionPipeline.Target;
import net.bichal.mods.tessera.compress.backend.TesseraRuntime;
import net.bichal.mods.tessera.compress.gpu.GpuPipeline;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.gui.DebugOverlay;
import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import net.bichal.mods.tessera.vram.VramBudgetEngine;
import net.minecraft.client.Minecraft;
//? <26.4 {
import net.minecraft.client.renderer.texture.SimpleTexture;
//?} else
/*import net.bichal.mods.tessera.mixin.TextureEntryAccessor;*/
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * {@code compressLooseTextures}: compresses the textures that are not in any atlas, such as those of entities
 * and the title screen's panorama, some seconds after the game loads them.
 *
 * <p>Only textures nothing writes to are taken: the game's own classes for an image read from a resource pack
 * ({@link #isStatic}), never one a mod or the game draws into (skins, maps, fonts, dynamic textures), and not
 * those whose exact values matter ({@link #isWanted}). Their pixels are read back from the GPU, not from the
 * pack, so what a mod changed while loading is kept. The read back goes through a pixel buffer and a fence:
 * the render thread never waits for it. Encoding runs in the background, or comes from the disk cache.
 *
 * <p>These textures are drawn in every way there is, some adding their colour whatever the alpha. So every
 * channel of every texel counts here: nothing is bled, texels that are exactly 0 stay exactly 0, and a texture
 * that would come out worse than {@link LooseEncoder#MIN_PSNR} stays as it is. Those with mip levels ({@link EntityMipmaps}) keep them.
 *
 * <p>Render thread only, but for the encodes.
 */
public final class LooseTextures {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/LooseTextures");
    /** What the F3 overlay and the VRAM budget file these under. */
    private static final String STATS_KEY = "textures outside atlases";

    /** Textures smaller than this are not worth it: 64 KB, that would take 16. */
    private static final int MIN_TEXELS = 128 * 128;
    /** Ticks a texture has to have been around, untouched by a reload, before it is taken. */
    private static final int SETTLE_TICKS = 100;
    private static final int SWEEP_TICKS = 20;
    /** Longest wait for the atlas upload that ends a reload: a mod may lay out an atlas and never upload it. */
    private static final int RELOAD_TICKS = 1200;
    /** Textures being read back or encoded at once. */
    private static final int MAX_JOBS = 2;
    /** A texture {@link #sweep} found: its GL name (see {@link #glIdOf}), since when it has that one, and what became of it. */
    static final class Seen {
        final boolean wanted;
        int glId, since, lastSweep;
        boolean handled, unread;
        long savedBytes, residentBytes;

        Seen(boolean wanted) {
            this.wanted = wanted;
        }

        void loadedAs(int newGlId) {
            glId = newGlId;
            since = tick;
            handled = unread = false;
            savedBytes = residentBytes = 0;
        }
    }

    private static final Map<Object, Seen> SEEN = new IdentityHashMap<>();
    private static final ArrayDeque<Candidate> QUEUE = new ArrayDeque<>();
    private static final List<LooseJob> JOBS = new ArrayList<>();
    /** Textures the GPU has been given (everythingOnGpu). */
    private static int onGpu;
    private static int tick;
    private static int generation;
    private static int refused;
    /** Set while the game prepares new atlases, that is, since a reload began (any thread). */
    private static volatile boolean reloading;
    /** The tick that was noticed, or -1. */
    private static int reloadingSince = -1;

    private LooseTextures() {
    }

    /** @param key what the game knows the texture by */
    record Candidate(Object key, Object texture, Seen seen) {

        /** Its GL name, or 0 once the game has released it or loaded another in its place. */
        int glId() {
            boolean loaded = GlTextures.loadedTextures(Minecraft.getInstance().getTextureManager()).get(key) == texture;
            return loaded ? glIdOf(texture) : 0; // asking a released one for its name would create a new one
        }
    }

    /**
     * An atlas is being laid out, on some background thread: a reload has begun. The game loads its other
     * textures again before it uploads that atlas, some into the same GL texture, so what was read back until
     * now must not be uploaded any more.
     */
    public static void reloadStarted() {
        reloading = true;
    }

    /** An atlas is about to be uploaded: every other texture has been loaded again. */
    public static void invalidate() {
        reloading = false;
        reloadingSince = -1;
        generation++;
        SEEN.clear();
        QUEUE.clear();
        refused = 0;
        updateStats();
    }

    private static void updateStats() {
        long saved = 0, resident = 0;
        for (Seen seen : SEEN.values()) {
            saved += seen.savedBytes;
            resident += seen.residentBytes;
        }
        if (resident == 0) {
            DebugOverlay.resetAtlas(STATS_KEY);
            VramBudgetEngine.recordResident(STATS_KEY, -1);
        } else {
            DebugOverlay.recordCompression(STATS_KEY, saved, resident);
            VramBudgetEngine.recordResident(STATS_KEY, resident);
        }
    }

    /** Once per client tick. */
    public static void tick() {
        tick++;
        if (JOBS.isEmpty() && !Config.get(Config.COMPRESS_LOOSE_TEXTURES) || Vulkan.active() && !VulkanTextures.readsBack()) {
            return;
        }
        if (reloading) {
            if (reloadingSince < 0) {
                reloadingSince = tick;
                generation++;
            } else if (tick - reloadingSince > RELOAD_TICKS) {
                reloading = false;
                reloadingSince = -1;
            }
        }
        for (Iterator<LooseJob> jobs = JOBS.iterator(); jobs.hasNext(); ) {
            LooseJob job = jobs.next();
            boolean done;
            try {
                done = job.advance();
            } catch (RuntimeException e) {
                Health.fail(Module.LOOSE_TEXTURES, "a texture could not be compressed", e);
                done = true;
            }
            if (done) {
                job.release();
                jobs.remove();
            }
        }
        if (reloading || !Config.get(Config.COMPRESS_LOOSE_TEXTURES)
                || !TesseraRuntime.isNativeActive() && !GpuPipeline.enabled()) {
            return;
        }
        if (tick % SWEEP_TICKS == 0) {
            sweep();
        }
        if (JOBS.size() < MAX_JOBS && onGpu < MAX_JOBS && !QUEUE.isEmpty()) {
            start(QUEUE.poll());
        }
    }

    /** Whether every texture known so far has been dealt with (self-test). */
    public static boolean idle() {
        return JOBS.isEmpty() && onGpu == 0 && QUEUE.isEmpty() && !SEEN.isEmpty()
                && SEEN.values().stream().allMatch(seen -> seen.handled || !seen.wanted);
    }

    /** Textures compressed now (self-test). */
    public static int compressed() {
        return (int) SEEN.values().stream().filter(seen -> seen.residentBytes > 0).count();
    }

    /** Whether the game's code allows it here: what it draws with is known. Any thread. */
    public static boolean possibleHere() {
        return !Vulkan.active() || VulkanTextures.readsBack();
    }

    /** Textures left as they were because they would not have looked the same (self-test). */
    public static int refused() {
        return refused;
    }

    /** Looks for textures loaded since the last time, and queues those that have been around long enough. */
    private static void sweep() {
        for (Map.Entry<?, ?> entry
                : GlTextures.loadedTextures(Minecraft.getInstance().getTextureManager()).entrySet()) {
            Object texture = entry.getValue();
            if (texture == null || !isStatic(texture)) {
                continue;
            }
            String name = String.valueOf(entry.getKey());
            Seen seen = SEEN.computeIfAbsent(texture, key -> new Seen(isWanted(name)));
            seen.lastSweep = tick;
            if (!seen.wanted) {
                continue;
            }
            int glId = glIdOf(texture);
            if (glId == 0 || glId != seen.glId) {
                seen.loadedAs(glId);
            } else if (!seen.handled && tick - seen.since >= SETTLE_TICKS) {
                seen.handled = true;
                QUEUE.add(new Candidate(entry.getKey(), texture, seen));
            }
        }
        // The game releases textures it no longer needs.
        if (SEEN.values().removeIf(seen -> seen.lastSweep != tick)) {
            updateStats();
        }
    }

    /** 0 while the game has not loaded it. With Vulkan, a number of ours for its image. */
    static int glIdOf(Object texture) {
        if (Vulkan.active()) {
            return VulkanTextures.numberOf(texture);
        }
        try {
            return Math.max(0, GlTextures.glId(texture));
        } catch (RuntimeException e) {
            return 0;
        }
    }

    // ---- which textures ----

    /** The game's classes for one image of a resource pack, uploaded once. Not their subclasses: mods' own. From 26.4 on, those that load it. */
    private static final List<Class<?>> STATIC_CLASSES = Stream.<Supplier<Class<?>>>of(
            //? >=26.4 {
            /*() -> net.minecraft.client.renderer.texture.TextureProvider2d.class,
            () -> net.minecraft.client.renderer.texture.CubemapTextureProvider.class
            *///?} else {
            () -> SimpleTexture.class,
            //? <1.21.10 {
            () -> net.minecraft.client.renderer.texture.PreloadedTexture.class // up to 1.21.3
            //?} else
            /*() -> net.minecraft.client.renderer.texture.CubeMapTexture.class // from 1.21.6*/
            //?}
    ).<Class<?>>mapMulti((type, out) -> {
        try {
            out.accept(type.get());
        } catch (LinkageError absent) {
            // not in the version running: each build serves several
        }
    }).toList();

    /** @param texture one of {@link GlTextures#loadedTextures} */
    public static boolean isStatic(Object texture) {
        return STATIC_CLASSES.contains(kind(texture));
    }

    private static Class<?> kind(Object texture) {
        //? >=26.4 {
        /*return ((TextureEntryAccessor) texture).tessera$provider().getClass();
        *///?} else
        return texture.getClass();
    }

    /** The panorama from 1.21.6 on: its six sides in one texture. */
    private static boolean isCubeMap(Object texture) {
        //? >=1.21.10 {
        /*return kind(texture) != STATIC_CLASSES.get(0); // the other static class
        *///?} else
        return false;
    }

    /**
     * Whether a texture's use can take the small differences of a compressed one. Not the GUI (flat colours and
     * one-texel lines), the sky and overlays (drawn by adding or multiplying, where a near-black shows), nor
     * the normal and specular maps shader packs read values from. The panorama is a picture.
     */
    static boolean isWanted(String location) {
        String path = location.substring(location.indexOf(':') + 1);
        if (path.startsWith("textures/gui/title/background/panorama")) {
            return !path.contains("overlay");
        }
        if (!path.startsWith("textures/entity/") && !path.startsWith("textures/models/")) {
            return false;
        }
        String file = path.endsWith(".png") ? path.substring(0, path.length() - 4) : path;
        return !file.endsWith("_n") && !file.endsWith("_s") && !file.endsWith("_e");
    }

    /** The format for these textures here: with alpha, 4x4 blocks and 8 bits per texel. */
    private static Target target() {
        return Target.BC7.gpuSupported() ? Target.BC7 : Target.ASTC_4X4.gpuSupported() ? Target.ASTC_4X4 : null;
    }

    // ---- one texture ----

    private static void start(Candidate candidate) {
        Target target = target();
        int glId = candidate.glId();
        if (target == null || glId == 0 || glId != candidate.seen().glId) {
            return;
        }
        boolean cube = isCubeMap(candidate.texture());
        if (Vulkan.active()) {
            LooseJob job = VulkanLooseJob.of(candidate, cube, target, MIN_TEXELS);
            if (job != null) {
                JOBS.add(job);
            }
            return;
        }
        BoundTexture binding = new BoundTexture(glId, cube);
        try {
            int width = binding.level(0, GL11.GL_TEXTURE_WIDTH), height = binding.level(0, GL11.GL_TEXTURE_HEIGHT);
            if (width <= 0 || height <= 0 || (long) width * height < MIN_TEXELS) {
                return;
            }
            int levels = binding.levels();
            if (levels > 1 && !EntityMipmaps.has(candidate.texture(), glId)) {
                return; // of another mod, which may use them in any way
            }
            LooseTexture texture = new LooseTexture(candidate, glId, cube, width, height, levels, target, generation);
            if (binding.level(0, GL11.GL_TEXTURE_INTERNAL_FORMAT) == target.glFormat()) {
                compressed(texture); // before an atlas changed alone
            } else if (binding.isPlainRgba() && GpuPipeline.enabled()) {
                onGpu++;
                GpuPipeline.submit(new LooseGpuTask(texture, () -> onGpu--));
            } else if (binding.isPlainRgba()) {
                JOBS.add(new LooseReadback(texture));
            }
        } finally {
            binding.restore();
        }
    }

    /** It has blocks now. */
    static void compressed(LooseTexture texture) {
        Seen seen = texture.candidate().seen();
        seen.residentBytes = texture.compressedBytes();
        seen.savedBytes = texture.plainBytes() - seen.residentBytes;
        updateStats();
    }

    /** The GPU did not give its pixels: it is asked once more, and then the texture stays as it is. */
    static void unread(LooseTexture texture) {
        Seen seen = texture.candidate().seen();
        seen.handled = seen.unread;
        seen.unread = true;
        LOGGER.debug("{} could not be read back{}", texture.name(), seen.handled ? " again; it stays as it is" : "");
    }

    /** One that would not have looked the same. */
    static void countRefused() {
        refused++;
    }

    /** Which of the game's loads of its textures this is: what was read of an earlier one must not be uploaded any more. */
    static int generation() {
        return generation;
    }
}
