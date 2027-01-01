package net.bichal.mods.tessera.selftest;

import net.bichal.mods.celeris.client.ClientGame;
import net.bichal.mods.celeris.health.Failsafe;
import net.bichal.mods.tessera.atlas.AtlasFormats;
import net.bichal.mods.tessera.atlas.SpriteMips;
import net.bichal.mods.tessera.compat.GameVersions;
import net.bichal.mods.tessera.compat.GlTextures;
import net.bichal.mods.tessera.compat.ModCompat;
import net.bichal.mods.tessera.compress.AnimationStats;
import net.bichal.mods.tessera.compress.AtlasShaders;
import net.bichal.mods.tessera.compress.AtlasStreaming;
import net.bichal.mods.tessera.compress.CompressedAnimationUploader;
import net.bichal.mods.tessera.compress.CompressedAtlases;
import net.bichal.mods.tessera.compress.CompressionPipeline;
import net.bichal.mods.tessera.compress.EntityMipmaps;
import net.bichal.mods.tessera.compress.GpuTextureSupport;
import net.bichal.mods.tessera.compress.LooseTextures;
import net.bichal.mods.tessera.compress.SpriteImages;
import net.bichal.mods.tessera.compress.backend.AtlasKernel;
import net.bichal.mods.tessera.compress.gpu.GpuCompression;
import net.bichal.mods.tessera.compress.gpu.GpuDispatch;
import net.bichal.mods.tessera.compress.gpu.GpuPipeline;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.GL11;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Waits until every texture is as it will stay, reads them all back through OpenGL ({@link AtlasCheck},
 * {@link LooseTexturesCheck}, {@link EntityCheck}), and does so again after each of a few reloads.
 */
final class OpenGlRun implements TesseraSelfTest.Run {

    private static final int SETTLE_TICKS = 200, GIVE_UP_TICKS = 6000;
    /** {@code -Dtessera.selftest.streaming=true}: the resource pack is large enough for the block atlas to be streamed. */
    private static final boolean EXPECT_STREAMING = Boolean.getBoolean("tessera.selftest.streaming");
    /**
     * More rounds after the first: the mipmap setting changes and every atlas reloads, as when a
     * player changes a graphics setting in game (the textures of the round before are compressed by then).
     * Without mipmaps, sprites are packed tighter from 1.21.11 on. The last one is as the first: from the disk cache.
     * In all of them entities have mip levels, as no run with the default settings would look at those ({@link EntityCheck}).
     * {@code -Dtessera.selftest.reload=false} skips them.
     */
    private static final int[] RELOAD_MIPMAPS =
            "false".equals(System.getProperty("tessera.selftest.reload")) ? new int[0] : new int[]{2, 0, 4};

    private final List<String> report = new ArrayList<>();
    private boolean passed = true;
    private int round;
    private LooseTexturesCheck looseTextures;
    private int seenRegistrations = -1, lastCompressed;
    /** When the last reload began; what the GPU had encoded by then, as the last round has the first one's textures again. */
    private int registrationsAtReload = -1, encodedAtReload;

    @Override
    public void tick(Minecraft mc, int tick) {
        if (tick == 1) {
            GlErrors.install();
        }
        // Measure the steady state: after the last atlas, the precode of animation frames (background) is still running.
        if (CompressedAtlases.registrations() != seenRegistrations || CompressedAnimationUploader.pendingUpgrades() > 0 || !GpuPipeline.idle()) {
            seenRegistrations = CompressedAtlases.registrations();
            lastCompressed = tick;
            AnimationStats.reset();
        }
        if (looseTextures == null && !ClientGame.isLoading() && (Config.get(Config.COMPRESS_LOOSE_TEXTURES) || Config.get(Config.ENTITY_MIPMAPS))) {
            looseTextures = new LooseTexturesCheck();
            looseTextures.load(mc);
        }
        List<String> pending = pending(tick);
        // A GPU in software, as where this runs unattended, needs minutes for a high-resolution pack.
        int giveUp = Config.get(Config.EVERYTHING_ON_GPU) ? GIVE_UP_TICKS * 4 : GIVE_UP_TICKS;
        if (!pending.isEmpty() && tick < giveUp * (round + 1)) {
            return;
        }

        List<String> lines = new ArrayList<>();
        boolean pass = pending.isEmpty();
        if (!pass) {
            lines.add("NOT done after " + tick + " ticks: " + String.join(", ", pending));
        }
        addAnimationCost(Math.max(1, tick - lastCompressed), lines);
        try {
            pass &= check(lines);
        } catch (RuntimeException | LinkageError e) {
            TesseraSelfTest.LOGGER.error("Tessera self-test crashed", e);
            lines.add("crashed: " + e);
            pass = false;
        }
        pass &= GlErrors.report(lines);
        report.add("round " + (round + 1) + ", " + mc.options.mipmapLevels().get() + " mipmap levels: " + (pass ? "PASS" : "FAIL"));
        lines.forEach(line -> report.add("  " + line));
        passed &= pass;
        if (round == RELOAD_MIPMAPS.length) {
            TesseraSelfTest.finish(mc, "", MixinCheck.run(report) && passed, report);
        } else {
            reload(mc, tick, RELOAD_MIPMAPS[round++]);
        }
    }

    /** What is not as it will stay yet; empty when all of it is. */
    private List<String> pending(int tick) {
        // The block atlas is the largest and usually the last one done: compressed, or kept as RGBA8
        // when its animations are left to vanilla (or Kerria). Then wait for the frame precode.
        boolean blocksDone = Stream.concat(CompressedAtlases.all().keySet().stream(), CompressedAtlases.keptForAnimations().stream())
                .anyMatch(AtlasCheck::isBlocks);
        //? if =1.21.1
        blocksDone |= net.bichal.mods.tessera.atlas.PagedBlocks.uploaded() != null;
        Map<String, Boolean> waits = new LinkedHashMap<>();
        waits.put("the game is loading", ClientGame.isLoading());
        waits.put("no block atlas", !blocksDone);
        waits.put("no atlas since the reload", CompressedAtlases.registrations() <= registrationsAtReload);
        waits.put("atlases or animation frames being compressed", tick - lastCompressed < SETTLE_TICKS);
        waits.put("sprite images to free", SpriteImages.pending());
        waits.put("textures outside atlases to compress", Config.get(Config.COMPRESS_LOOSE_TEXTURES) && !LooseTextures.idle());
        return waits.entrySet().stream().filter(Map.Entry::getValue).map(Map.Entry::getKey).toList();
    }

    /** The same checks again after the reload that a change of a graphics setting triggers. */
    private void reload(Minecraft mc, int tick, int mipmaps) {
        registrationsAtReload = CompressedAtlases.registrations();
        encodedAtReload = GpuPipeline.encoded();
        looseTextures = null; // the reload opens the packs again
        lastCompressed = tick;
        TesseraSelfTest.LOGGER.info("Tessera self-test: mipmap levels {} -> {}, reloading", mc.options.mipmapLevels().get(), mipmaps);
        mc.options.mipmapLevels().set(mipmaps);
        mc.updateMaxMipLevel(mipmaps);
        boolean paged = false;
        //? if =1.21.1
        paged = net.bichal.mods.tessera.atlas.PagedBlocks.enabled();
        // Entity mipmaps do not go with a paged atlas.
        if (!paged) {
            Config.ENTITY_MIPMAPS.set(true);
        }
        mc.reloadResourcePacks();
    }

    /** Steady state since the last atlas was compressed and its frames precoded: what animations cost per client tick. */
    private static void addAnimationCost(int ticks, List<String> out) {
        out.add(String.format("animation encoding on the render thread over %d ticks: %d encodes (%d more found"
                        + " by content), %.3f ms per tick (largest %.3f ms); native encodes in the background: %d, %.1f ms",
                ticks, AnimationStats.calls, AnimationStats.found, AnimationStats.nanos / 1e6 / ticks,
                AnimationStats.maxNanos / 1e6, AnimationStats.bestCalls(), AnimationStats.bestNanos() / 1e6));
        out.add(String.format("  all animation work on the render thread: %.3f ms per tick (largest call %.3f ms)",
                AnimationStats.drawNanos / 1e6 / ticks, AnimationStats.maxDrawNanos / 1e6));
        out.add(String.format("  keyframes not precoded yet: %d; blended frames: %d looked up (%d by frame and"
                        + " progress), %d encoded",
                AnimationStats.keyframeMisses, AnimationStats.blendLookups, AnimationStats.foundByFrame, AnimationStats.blendMisses));
        out.add(String.format("  smallest-level patches on the worker thread: %d, %d encoded, %.3f ms per tick",
                AnimationStats.deepPatches(), AnimationStats.deepMisses(), AnimationStats.deepNanos() / 1e6 / ticks));
        out.add(String.format("  compressed uploads: %.1f per tick (%.1f more skipped, already in place), %.1f of"
                        + " them copied from the GPU frame bank (%d frames put in it)", (double) AnimationStats.uploads / ticks,
                (double) AnimationStats.unchanged / ticks, (double) AnimationStats.bankCopies / ticks, AnimationStats.bankFills));
    }

    private boolean check(List<String> out) {
        out.add("renderer " + GL11.glGetString(GL11.GL_RENDERER) + ", " + GL11.glGetString(GL11.GL_VERSION));
        out.add("GPU formats: BC1 " + GpuTextureSupport.BC1.isSupported() + ", BC7 " + GpuTextureSupport.BC7.isSupported()
                + ", ASTC " + GpuTextureSupport.ASTC.isSupported());
        out.add("GPU compression: " + GpuCompression.status().state() + " " + GpuCompression.status().detail()
                + "; images encoded on the GPU: " + GpuDispatch.encoded()
                + ", sent back to the CPU by the spot check: " + GpuDispatch.rejected());
        out.add("Kerria installed: " + ModCompat.isKerriaLoaded());
        if (AtlasFormats.choose(false) == null && AtlasFormats.choose(true) == null) {
            out.add("the GL driver takes none of BC1, BC7 and ASTC");
            return false;
        }
        boolean ok = new AtlasCheck(out).run();
        if (Config.get(Config.EVERYTHING_ON_GPU)) {
            ok &= checkEverythingOnGpu(out);
        }
        if (SpriteMips.enabled()) {
            out.add(String.format("sprites whose mip levels Tessera made: %d, in %.1f ms of all threads together", SpriteMips.made(),
                    SpriteMips.millis()));
            ok &= SpriteMips.made() > 0;
        }
        if (Config.get(Config.COMPRESS_LOOSE_TEXTURES)) {
            ok &= looseTextures != null && looseTextures.run(out);
        }
        if (EntityMipmaps.wanted()) {
            ok &= EntityCheck.run(out);
        }
        if (Config.get(Config.MIP_STREAMING) && EXPECT_STREAMING && Minecraft.getInstance().options.mipmapLevels().get() > 0
                && !AtlasStreaming.active()) {
            out.add("the block atlas should be streamed, and is NOT");
            ok = false;
        }
        return ok & F3Check.run(out) & checkHealth(out);
    }

    private boolean checkEverythingOnGpu(List<String> out) {
        long onCpu = CompressionPipeline.encodes() + AnimationStats.bestCalls() + AnimationStats.calls;
        // An atlas that is streamed is the CPU's, and these are counted since the start.
        boolean ok = GpuPipeline.failure() == null && GpuPipeline.encoded() > 0 && (onCpu == 0 || Config.get(Config.MIP_STREAMING));
        out.add("everything on the GPU: " + (ok ? "yes" : "NO") + "; " + GpuPipeline.encoded() + " textures encoded there so far, "
                + GpuPipeline.refused() + " refused, " + onCpu + " images encoded by the CPU"
                + (GpuPipeline.failure() != null ? "; turned off: " + GpuPipeline.failure() : ""));
        if (round > 0 && round == RELOAD_MIPMAPS.length && !Config.get(Config.COMPRESS_LOOSE_TEXTURES)
                // With frames below its sprites the block atlas does not shrink back to what it was, up to 1.21.10.
                && !Config.get(Config.ANIMATIONS_IN_SHADER) && AtlasKernel.available()) {
            int again = GpuPipeline.encoded() - encodedAtReload;
            out.add("textures as in the first round: " + (again == 0 ? "all from the disk cache"
                    : again + " encoded again (NOT from the disk cache)"));
            ok &= again == 0;
        }
        return ok;
    }

    /** Only what {@code tessera.health.break} or {@code fail} breaks is turned off, and the settings screen is right about the version. */
    private static boolean checkHealth(List<String> out) {
        boolean ok = true, broken = System.getProperty("tessera.health.break") != null || System.getProperty("tessera.health.fail") != null;
        List<Failsafe.Failure<Module>> failures = Health.failures();
        failures.forEach(failure -> out.add("turned off: " + failure.part() + ", " + failure.why()));
        if (failures.isEmpty() == broken) {
            out.add("NOT what was expected to be turned off");
            ok = false;
        }
        boolean hooked = AtlasShaders.possibleHere();
        if (GameVersions.OPENGL.worksHere() != hooked || hooked && !GlTextures.canHideLevels()) {
            out.add("the settings screen is NOT right about Minecraft " + GameVersions.current() + ": the shaders can" + (hooked ? "" : "not") + " be changed");
            ok = false;
        }
        return ok;
    }
}
