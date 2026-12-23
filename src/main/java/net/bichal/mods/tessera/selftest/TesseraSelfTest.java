package net.bichal.mods.tessera.selftest;

import net.bichal.mods.tessera.compat.ModCompat;
import net.bichal.mods.tessera.compat.GameVersions;
import net.bichal.mods.tessera.compat.TesseraCompat;
import net.bichal.mods.tessera.compat.Vulkan;
import net.bichal.mods.tessera.atlas.AtlasPolicy;
import net.bichal.mods.tessera.atlas.SpriteMips;
import net.bichal.mods.tessera.compress.CompressedAnimationUploader;
import net.bichal.mods.tessera.compress.CompressedAnimationUploader.EncodeStats;
import net.bichal.mods.tessera.compress.CompressedAtlases;
import net.bichal.mods.tessera.compress.AtlasShaders;
import net.bichal.mods.tessera.compress.AtlasStreaming;
import net.bichal.mods.tessera.compress.ShaderAnimations;
import net.bichal.mods.tessera.compress.TextureFiltering;
import net.bichal.mods.tessera.compress.SpriteImages;
import net.bichal.mods.tessera.compress.EntityMipmaps;
import net.bichal.mods.tessera.compress.LooseTextures;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.atlas.AtlasFormats;
import net.bichal.mods.tessera.compress.GpuTextureSupport;
import net.bichal.mods.tessera.compress.CompressionPipeline;
import net.bichal.mods.tessera.compress.gpu.GpuCompression;
import net.bichal.mods.tessera.compress.backend.AtlasKernel;
import net.bichal.mods.tessera.compress.gpu.GpuPipeline;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
//? if neoforge {
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;
//?}
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Client self-test ({@code -Dtessera.selftest=true}, Gradle task {@code selftest}):
 * once the first resource reload has been compressed, reads every compressed
 * atlas back through OpenGL and checks it against the sprites it was built from,
 * then quits. Runs headless in CI (Xvfb + Mesa).
 *
 * <ul>
 *   <li>every mip level of the texture holds the compressed format (a level left
 *       uncompressed makes the texture incomplete: black in game);</li>
 *   <li>level 0, decoded by the driver, matches the static sprites (PSNR; small
 *       icon atlases such as mob_effects land near 29-31 dB at the default quality,
 *       a broken or misplaced upload well under 20);</li>
 *   <li>animations keep running on compressed atlases: after ticking the atlas, animated
 *       sprites show one of their frames, and some changed;</li>
 *   <li>an atlas with animated sprites that Tessera leaves alone (Kerria installed, setting
 *       off) is still plain RGBA8;</li>
 *   <li>the images of static sprites are in memory or freed as the settings say, and with
 *       {@code trimAtlases} no atlas is larger than its sprites need;</li>
 *   <li>with {@code compressLooseTextures}, every texture of the title screen and of entities (all
 *       are loaded for this) still matches its file, and the large ones are compressed.</li>
 * </ul>
 * Writes {@code tessera-selftest.txt} in the game directory; its first line ends
 * with PASS or FAIL.
 */
public final class TesseraSelfTest {

    public static final boolean ENABLED = Boolean.getBoolean("tessera.selftest");

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/SelfTest");
    private static final int SETTLE_TICKS = 200, GIVE_UP_TICKS = 6000, ANIMATION_TICKS = 60;
    private static final double MIN_STATIC_PSNR = 28.0, MIN_FRAME_PSNR = 20.0, MIN_DEEP_PSNR = 20.0;
    // BC1 stores 4 bits per texel (BC7: 8): detailed opaque atlases such as paintings land near 25 dB.
    private static final double MIN_STATIC_PSNR_BC1 = 24.0;
    private static final int GL_COMPRESSED_RGB_S3TC_DXT1 = 0x83F0, GL_COMPRESSED_RGBA_S3TC_DXT1 = 0x83F1;

    // Compressed atlases come from CompressedAtlases, not AtlasCompressEvent.Post:
    // on 1.21 - 1.21.1 the first reload runs during mod loading, when NeoForge's bus
    // still drops events, so the early atlases' events never arrive.
    private static int seenRegistrations = -1;
    private static int ticks, lastCompressedTick = -1, animatedChanged;
    private static boolean done;

    private TesseraSelfTest() {
    }

    public static void register() {
        //? if fabric {
        /*net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(
                client -> { if (WORLD_SHOT) worldShotTick(); else if (SCREEN_PREVIEW) screenPreviewTick(); else tick(); });
        *///?} else
        NeoForge.EVENT_BUS.addListener(ClientTickEvent.Post.class, e -> { if (WORLD_SHOT) worldShotTick(); else if (SCREEN_PREVIEW) screenPreviewTick(); else tick(); });
    }

    /**
     * -Dtessera.selftest.world=<commands file>: opens (creating it on the first run) a creative superflat
     * world, builds a showcase of textures with the commands of that file, stands the player in front of
     * it and leaves {@code tessera-world-ready} in the game directory for a screenshot. 1.21.1 and 26.1 on.
     */
    private static final String WORLD_SHOT_COMMANDS = System.getProperty("tessera.selftest.world");
    private static final boolean WORLD_SHOT = WORLD_SHOT_COMMANDS != null;
    private static final String WORLD_NAME = "tessera-shot";
    /** -Dtessera.selftest.dump=<dir>: writes each compressed atlas as raw RGBA, original and decoded, for comparisons. */
    private static final String DUMP_DIR = System.getProperty("tessera.selftest.dump");
    private static int worldJoinedTick = -1;
    private static List<String> worldCommands;

    private static void worldShotTick() {
        //? if <1.21.10 || >=26.1 {
        ticks++;
        Minecraft mc = Minecraft.getInstance();
        try {
            if (mc.level == null || mc.player == null) {
                if (ticks == 150) {
                    var flows = mc.createWorldOpenFlows();
                    if (mc.getLevelSource().levelExists(WORLD_NAME)) {
                        flows.openWorld(WORLD_NAME, () -> LOGGER.error("Tessera world shot: the world did not open"));
                    } else {
                        //? >=26.1 {
                        /*var settings = new net.minecraft.world.level.LevelSettings(WORLD_NAME, net.minecraft.world.level.GameType.CREATIVE,
                                new net.minecraft.world.level.LevelSettings.DifficultySettings(net.minecraft.world.Difficulty.PEACEFUL, false, false),
                                true, net.minecraft.world.level.WorldDataConfiguration.DEFAULT);
                        *///?} else {
                        var settings = new net.minecraft.world.level.LevelSettings(WORLD_NAME,
                                net.minecraft.world.level.GameType.CREATIVE, false, net.minecraft.world.Difficulty.PEACEFUL,
                                true, new net.minecraft.world.level.GameRules(),
                                net.minecraft.world.level.WorldDataConfiguration.DEFAULT);
                        //?}
                        flows.createFreshLevel(WORLD_NAME, settings, net.minecraft.world.level.levelgen.WorldOptions.defaultWithRandomSeed(),
                                access -> access.lookupOrThrow(net.minecraft.core.registries.Registries.WORLD_PRESET)
                                        .getOrThrow(net.minecraft.world.level.levelgen.presets.WorldPresets.FLAT).value()
                                        .createWorldDimensions(),
                                null);
                    }
                }
                return;
            }
            if (worldJoinedTick < 0) {
                worldJoinedTick = ticks;
                //? <1.21.10
                mc.options.hideGui = true;
                worldCommands = Files.readAllLines(java.nio.file.Path.of(WORLD_SHOT_COMMANDS));
                LOGGER.info("Tessera world shot: in the world, running {} commands", worldCommands.size());
            }
            int since = ticks - worldJoinedTick;
            // One command every third tick (the server drops commands sent faster), after the world has settled.
            int steps = worldCommands.size() * 3;
            if (since >= 100 && since < 100 + steps) {
                if ((since - 100) % 3 == 0) {
                    String command = worldCommands.get((since - 100) / 3).strip();
                    if (!command.isEmpty()) {
                        mc.player.connection.sendCommand(command);
                    }
                }
            } else if (since == 100 + steps + 500) {
                Files.writeString(mc.gameDirectory.toPath().resolve("tessera-world-ready"), "ready");
            } else if (since == 100 + steps + 620) {
                mc.stop();
            }
        } catch (IOException | RuntimeException e) {
            LOGGER.error("Tessera world shot failed", e);
            mc.stop();
        }
        //?} else
        if (ticks++ == 0) LOGGER.warn("Tessera world shot: not built for this version");
    }

    /**
     * -Dtessera.selftest.screen=true opens the settings screen and each of its sections, leaving a file in the game
     * directory when each one can be photographed, then picks a preset, closes it and checks that it was saved.
     */
    private static final boolean SCREEN_PREVIEW = Boolean.getBoolean("tessera.selftest.screen");
    /** -Dtessera.selftest.streaming=true: the resource pack is large enough for the block atlas to be streamed. */
    private static final boolean EXPECT_STREAMING = Boolean.getBoolean("tessera.selftest.streaming");
    /** With the problems, the credits and a notice. */
    private static final int SECTIONS = 10;
    private static net.bichal.mods.tessera.client.TesseraConfigScreen settingsScreen;

    private static void screenPreviewTick() {
        ticks++;
        Minecraft mc = Minecraft.getInstance();
        int shown = (ticks - 400) / 120, since = (ticks - 400) % 120;
        if (ticks < 400) {
            return;
        }
        try {
            var game = mc.gameDirectory.toPath();
            if (shown == 0 && since == 0) {
                settingsScreen = new net.bichal.mods.tessera.client.TesseraConfigScreen(null);
                TesseraCompat.setScreen(settingsScreen);
            } else if (shown > SECTIONS) {
                if (since == 0) {
                    net.bichal.mods.tessera.atlas.AtlasCompressionDriver.cache().openFolder();
                    settingsScreen.usePreset("quality");
                    settingsScreen.onClose(); // writes the settings
                } else if (since == 60) {
                    boolean saved = Config.get(Config.COMPRESSION_QUALITY) == 8 && Config.get(Config.HIGH_QUALITY_OPAQUE);
                    Files.writeString(game.resolve("tessera-selftest.txt"), "tessera settings screen "
                            + System.getProperty("tessera.selftest.version", "?") + ": " + (saved ? "PASS" : "FAIL") + "\n");
                    LOGGER.info("Tessera settings screen: a preset was {}saved", saved ? "" : "NOT ");
                    mc.stop();
                }
            } else if (since == 0) {
                TesseraCompat.setScreen(settingsScreen.sectionScreen(shown - 1));
            } else if (since == 60) {
                Files.writeString(game.resolve("tessera-screen-" + shown), "open");
            }
        } catch (IOException | RuntimeException e) {
            LOGGER.error("Tessera settings screen preview failed", e);
            mc.stop();
        }
    }

    /**
     * More rounds after the first: the mipmap setting changes and every atlas reloads, as when a
     * player changes a graphics setting in game (the textures of the round before are compressed by then).
     * Without mipmaps, sprites are packed tighter from 1.21.11 on. The last one is as the first: from the disk cache. {@code -Dtessera.selftest.reload=false}
     * skips them.
     */
    private static final int[] RELOAD_MIPMAPS =
            "false".equals(System.getProperty("tessera.selftest.reload")) ? new int[0] : new int[]{2, 0, 4};
    /** Atlases the GPU had encoded when the last reload began: the last round has the first one's textures again. */
    private static int encodedAtReload;
    private static int round, registrationsAtReload = -1;
    private static boolean earlierRoundsPassed = true;
    private static final List<String> EARLIER_ROUNDS = new ArrayList<>();

    /** Without OpenGL nothing can be read back here: every atlas that can be compressed has to be, before and after a reload. */
    private static void vulkanTick(Minecraft mc) {
        if (CompressedAtlases.registrations() != seenRegistrations || CompressedAnimationUploader.pendingUpgrades() > 0) {
            seenRegistrations = CompressedAtlases.registrations();
            lastCompressedTick = ticks;
        }
        if (overlayShown(mc) || ticks - lastCompressedTick < 2 * SETTLE_TICKS && ticks < GIVE_UP_TICKS) {
            return;
        }
        if (round++ == 0) {
            LOGGER.info("Tessera self-test: {} atlases compressed for Vulkan, reloading", CompressedAtlases.all().size());
            lastCompressedTick = ticks;
            mc.reloadResourcePacks();
            return;
        }
        done = true;
        List<String> out = new ArrayList<>();
        CompressedAtlases.all().forEach((atlas, target) -> out.add("  " + atlas.location() + " " + target));
        boolean ok = CompressedAtlases.all().keySet().stream().anyMatch(atlas -> isBlocks(atlas.location().toString()));
        out.add(0, "tessera selftest " + System.getProperty("tessera.selftest.version", "?") + " (Vulkan): " + (ok ? "PASS" : "FAIL"));
        out.forEach(LOGGER::info);
        try {
            Files.write(mc.gameDirectory.toPath().resolve("tessera-selftest.txt"), out);
        } catch (IOException e) {
            LOGGER.error("Tessera self-test: no report", e);
        }
        mc.stop();
    }

    private static void tick() {
        if (done) {
            return;
        }
        ticks++;
        Minecraft mc = Minecraft.getInstance();
        if (Vulkan.active()) {
            vulkanTick(mc);
            return;
        }
        if (ticks == 1) {
            GlErrors.install();
        }
        if (CompressedAtlases.registrations() != seenRegistrations) {
            seenRegistrations = CompressedAtlases.registrations();
            lastCompressedTick = ticks;
            EncodeStats.reset();
        }
        // Measure the steady state: the precode of animation frames (background) is still running.
        if (CompressedAnimationUploader.pendingUpgrades() > 0 || !GpuPipeline.idle()) {
            lastCompressedTick = ticks;
            EncodeStats.reset();
        }
        if (!overlayShown(mc) && (Config.get(Config.COMPRESS_LOOSE_TEXTURES) || Config.get(Config.ENTITY_MIPMAPS)) && looseSources.isEmpty()) {
            loadLooseTextures(mc);
        }
        boolean looseDone = !Config.get(Config.COMPRESS_LOOSE_TEXTURES) || LooseTextures.idle();
        // The block atlas is the largest and usually the last one done: compressed, or kept as RGBA8
        // when its animations are left to vanilla (or Kerria). Then wait for the frame precode.
        boolean blocksDone = CompressedAtlases.all().keySet().stream().anyMatch(atlas -> isBlocks(atlas.location().toString()))
                || CompressedAtlases.keptForAnimations().stream().anyMatch(atlas -> isBlocks(atlas.location().toString()));
        boolean settled = !overlayShown(mc) && blocksDone && ticks - lastCompressedTick >= SETTLE_TICKS
                && CompressedAnimationUploader.pendingUpgrades() == 0 && GpuPipeline.idle() && !SpriteImages.pending() && looseDone
                && CompressedAtlases.registrations() > registrationsAtReload;
        // A GPU in software, as where this runs unattended, needs minutes for a high-resolution pack.
        int giveUp = Config.get(Config.EVERYTHING_ON_GPU) ? GIVE_UP_TICKS * 4 : GIVE_UP_TICKS;
        if (!settled && ticks < giveUp * (round + 1)) {
            return;
        }
        List<String> lines = new ArrayList<>();
        // Steady state since the last atlas was compressed and its frames precoded: what animations cost per client tick.
        int window = Math.max(1, ticks - lastCompressedTick);
        lines.add(String.format("animation encoding on the render thread over %d ticks: %d encodes (%d more found"
                        + " by content), %.3f ms per tick (largest %.3f ms); native encodes in the background: %d, %.1f ms",
                window, EncodeStats.calls, EncodeStats.found, EncodeStats.nanos / 1e6 / window,
                EncodeStats.maxNanos / 1e6, EncodeStats.bestCalls(), EncodeStats.bestNanos() / 1e6));
        lines.add(String.format("  all animation work on the render thread: %.3f ms per tick (largest call %.3f ms)",
                EncodeStats.drawNanos / 1e6 / window, EncodeStats.maxDrawNanos / 1e6));
        lines.add(String.format("  keyframes not precoded yet: %d; blended frames: %d looked up (%d by frame and"
                        + " progress), %d encoded",
                EncodeStats.keyframeMisses, EncodeStats.blendLookups, EncodeStats.foundByFrame, EncodeStats.blendMisses));
        lines.add(String.format("  smallest-level patches on the worker thread: %d, %d encoded, %.3f ms per tick",
                EncodeStats.deepPatches(), EncodeStats.deepMisses(), EncodeStats.deepNanos() / 1e6 / window));
        lines.add(String.format("  compressed uploads: %.1f per tick (%.1f more skipped, already in place), %.1f of"
                        + " them copied from the GPU frame bank (%d frames put in it)", (double) EncodeStats.uploads / window,
                (double) EncodeStats.unchanged / window, (double) EncodeStats.bankCopies / window, EncodeStats.bankFills));
        boolean pass;
        try {
            pass = check(lines);
        } catch (Throwable t) {
            LOGGER.error("Tessera self-test crashed", t);
            lines.add("crashed: " + t);
            pass = false;
        }
        pass &= GlErrors.report(lines);
        String mipmapsNow = "round " + (round + 1) + ", " + mc.options.mipmapLevels().get() + " mipmap levels: "
                + (pass ? "PASS" : "FAIL");
        EARLIER_ROUNDS.add(mipmapsNow);
        lines.forEach(line -> EARLIER_ROUNDS.add("  " + line));
        earlierRoundsPassed &= pass;
        if (round < RELOAD_MIPMAPS.length) {
            // Same checks again after the reload a graphics setting change triggers.
            int changed = RELOAD_MIPMAPS[round++];
            registrationsAtReload = CompressedAtlases.registrations();
            animatedChanged = 0;
            encodedAtReload = GpuPipeline.encoded();
            looseSources.clear(); // the reload opens the packs again
            lastCompressedTick = ticks;
            LOGGER.info("Tessera self-test: mipmap levels {} -> {}, reloading", mc.options.mipmapLevels().get(), changed);
            mc.options.mipmapLevels().set(changed);
            mc.updateMaxMipLevel(changed);
            mc.reloadResourcePacks();
            return;
        }
        done = true;
        pass = earlierRoundsPassed;
        lines = new ArrayList<>(EARLIER_ROUNDS);
        lines.add(0, "tessera selftest " + System.getProperty("tessera.selftest.version", "?") + ": " + (pass ? "PASS" : "FAIL"));
        lines.forEach(LOGGER::info);
        try {
            Files.write(mc.gameDirectory.toPath().resolve("tessera-selftest.txt"), lines);
        } catch (IOException e) {
            LOGGER.error("Tessera self-test: cannot write the report", e);
        }
        mc.stop();
    }

    private static boolean check(List<String> out) {
        out.add("renderer " + GL11.glGetString(GL11.GL_RENDERER) + ", " + GL11.glGetString(GL11.GL_VERSION));
        out.add("GPU formats: BC1 " + GpuTextureSupport.BC1.isSupported() + ", BC7 " + GpuTextureSupport.BC7.isSupported()
                + ", ASTC " + GpuTextureSupport.ASTC.isSupported());
        out.add("GPU compression: " + GpuCompression.status().state() + " " + GpuCompression.status().detail()
                + "; images encoded on the GPU: " + net.bichal.mods.tessera.compress.gpu.GpuDispatch.encoded()
                + ", sent back to the CPU by the spot check: " + net.bichal.mods.tessera.compress.gpu.GpuDispatch.rejected());
        boolean gpuDidIt = true;
        if (Config.get(Config.EVERYTHING_ON_GPU)) {
            long onCpu = CompressionPipeline.encodes() + EncodeStats.bestCalls() + EncodeStats.calls;
            gpuDidIt = GpuPipeline.failure() == null && GpuPipeline.encoded() > 0 && onCpu == 0;
            out.add("everything on the GPU: " + (gpuDidIt ? "yes" : "NO") + "; " + GpuPipeline.encoded() + " textures encoded there so far, "
                    + GpuPipeline.refused() + " refused, " + onCpu + " images encoded by the CPU"
                    + (GpuPipeline.failure() != null ? "; turned off: " + GpuPipeline.failure() : ""));
            if (RELOAD_MIPMAPS.length > 0 && round == RELOAD_MIPMAPS.length && !Config.get(Config.COMPRESS_LOOSE_TEXTURES)
                    // With frames below its sprites the block atlas does not shrink back to what it was, up to 1.21.10.
                    && !Config.get(Config.ANIMATIONS_IN_SHADER) && AtlasKernel.available()) {
                boolean cached = GpuPipeline.encoded() == encodedAtReload;
                out.add("textures as in the first round: " + (cached ? "all from the disk cache"
                        : (GpuPipeline.encoded() - encodedAtReload) + " encoded again (NOT from the disk cache)"));
                gpuDidIt &= cached;
            }
        }
        if (AtlasFormats.choose(false) == null && AtlasFormats.choose(true) == null) {
            out.add("the GL driver takes none of BC1, BC7 and ASTC");
            return false;
        }
        Map<TextureAtlas, CompressionPipeline.Target> compressed = CompressedAtlases.all();
        if (compressed.isEmpty()) {
            out.add("no atlas was compressed within " + GIVE_UP_TICKS + " ticks");
            return false;
        }
        boolean ok = gpuDidIt;
        shaderAnimationsChecked = false;
        // The block atlas is compressed whenever its animations may be (no Kerria, setting on, BC formats,
        // animated sprites made of whole blocks).
        CompressionPipeline.Target blocksFormat = AtlasFormats.choose(false);
        boolean wholeBlocks = CompressedAtlases.keptForAnimations().stream()
                .filter(atlas -> isBlocks(atlas.location().toString()))
                .allMatch(atlas -> CompressedAnimationUploader.alignedMipLevels(0,
                        CompressedAnimationUploader.animatedRects(TesseraCompat.textures(atlas))) == 0);
        if (blocksFormat != null && AtlasPolicy.mayCompressAnimated(blocksFormat) && wholeBlocks
                && compressed.keySet().stream().noneMatch(atlas -> isBlocks(atlas.location().toString()))) {
            out.add("the block atlas was not compressed");
            ok = false;
        }
        // The atlases left alone for their animations are still plain RGBA8.
        for (TextureAtlas atlas : CompressedAtlases.keptForAnimations()) {
            TesseraCompat.bindTexture(TesseraCompat.glId(atlas));
            int format = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT);
            boolean rgba = format == GL11.GL_RGBA8 || format == GL11.GL_RGBA; // vanilla uploads with the unsized GL_RGBA
            out.add(String.format("%s has animations: internal format 0x%X (%s)", atlas.location(), format,
                    rgba ? "RGBA8888, as expected" : "NOT RGBA8888"));
            ok &= rgba;
        }
        if (SpriteMips.enabled()) {
            out.add(String.format("sprites whose mip levels Tessera made: %d, in %.1f ms of all threads together", SpriteMips.made(),
                    SpriteMips.millis()));
            ok &= SpriteMips.made() > 0;
        }
        out.add("Kerria installed: " + ModCompat.isKerriaLoaded());
        boolean anyAnimated = false;
        for (var entry : compressed.entrySet()) {
            ok &= checkAtlas(entry.getKey().location().toString(), entry.getKey(), entry.getValue(), out);
            anyAnimated |= TesseraCompat.textures(entry.getKey()).stream()
                    .anyMatch(sprite -> TesseraCompat.isAnimated(sprite.contents()));
        }
        ok &= checkSpriteImages(compressed.keySet(), out);
        if (Config.get(Config.TRIM_ATLASES)) {
            ok &= checkTrimmed(compressed.keySet(), out);
        }
        if (Config.get(Config.COMPRESS_LOOSE_TEXTURES)) {
            ok &= checkLooseTextures(out);
        }
        boolean broken = System.getProperty("tessera.health.break") != null || System.getProperty("tessera.health.fail") != null;
        var failures = net.bichal.mods.tessera.health.Health.failures();
        failures.forEach(failure -> out.add("turned off: " + failure.module() + ", " + failure.why()));
        if (failures.isEmpty() == broken) {
            out.add("NOT what was expected to be turned off");
            ok = false;
        }
        boolean hooked = AtlasShaders.possibleHere();
        if (GameVersions.OPENGL.worksHere() != hooked || hooked && !TesseraCompat.canHideLevels()) {
            out.add("the settings screen is NOT right about Minecraft " + GameVersions.current() + ": the shaders can" + (hooked ? "" : "not") + " be changed");
            ok = false;
        }
        if (EntityMipmaps.wanted()) {
            ok &= EntityCheck.run(out);
        }
        if (Config.get(Config.MIP_STREAMING) && EXPECT_STREAMING && Minecraft.getInstance().options.mipmapLevels().get() > 0
                && !AtlasStreaming.active()) {
            out.add("the block atlas should be streamed, and is NOT");
            ok = false;
        }
        if (Config.get(Config.ANIMATIONS_IN_SHADER) && AtlasShaders.possibleHere() && !ModCompat.isKerriaLoaded()
                && !AtlasShaders.shaderPackInUse() && !shaderAnimationsChecked) {
            out.add("animationsInShader is on, but the shaders do not play the block atlas");
            ok = false;
        }
        // Some animations are slow (a GUI icon may hold a frame for seconds), but
        // across every compressed atlas some must have moved on.
        if (anyAnimated && animatedChanged == 0 && !shaderAnimationsChecked) {
            out.add("no animated sprite changed in any compressed atlas");
            ok = false;
        }
        return ok;
    }

    /** Static sprites hold the images the settings leave them, animated ones all of theirs. */
    private static boolean checkSpriteImages(Iterable<TextureAtlas> atlases, List<String> out) {
        boolean baseFreed = Config.get(Config.RELEASE_SPRITE_IMAGES);
        boolean mipmapsFreed = baseFreed || Config.get(Config.RELEASE_SPRITE_MIPMAPS);
        int sprites = 0, wrong = 0;
        long kept = 0;
        for (TextureAtlas atlas : atlases) {
            for (TextureAtlasSprite sprite : TesseraCompat.textures(atlas)) {
                var images = sprite.contents().byMipLevel;
                boolean isStatic = !TesseraCompat.isAnimated(sprite.contents()) || SpriteImages.onGpu(sprite.contents());
                boolean right = !(isStatic && mipmapsFreed && images.length > 1);
                for (int level = 0; level < images.length; level++) {
                    boolean open = TesseraCompat.isOpen(images[level]);
                    right &= open != (isStatic && baseFreed && level == 0 && !SpriteImages.keepsBase(sprite.contents()));
                    kept += open ? 4L * images[level].getWidth() * images[level].getHeight() : 0;
                }
                sprites++;
                wrong += right ? 0 : 1;
            }
        }
        out.add(String.format("images of %d sprites in memory: %d KB; %d sprites not as the settings say", sprites,
                kept / 1024, wrong));
        return wrong == 0;
    }

    private static boolean checkTrimmed(Iterable<TextureAtlas> atlases, List<String> out) {
        boolean ok = true;
        for (TextureAtlas atlas : atlases) {
            TesseraCompat.bindTexture(TesseraCompat.glId(atlas));
            int width = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH);
            int height = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT);
            int right = 0, bottom = 0;
            for (TextureAtlasSprite sprite : TesseraCompat.textures(atlas)) {
                int padding = TesseraCompat.padding(sprite);
                right = Math.max(right, sprite.getX() + sprite.contents().width() + 2 * padding);
                bottom = Math.max(bottom, sprite.getY() + sprite.contents().height() + 2 * padding);
            }
            boolean trimmed = right <= width && bottom <= height && width - right < 64
                    && (height - bottom < 64 || ShaderAnimations.plays(atlas)); // the frames are below
            out.add(String.format("%s: %dx%d for sprites that end at %dx%d%s", atlas.location(), width, height, right,
                    bottom, trimmed ? "" : " (NOT trimmed)"));
            ok &= trimmed;
        }
        return ok;
    }

    /** The files of the textures {@link #loadLooseTextures} loaded, by location. */
    private static final Map<String, net.minecraft.server.packs.resources.Resource> looseSources = new java.util.TreeMap<>();
    private static final double MIN_LOOSE_PSNR = 37.9; // LooseTextures' own floor is 38

    /** The files of the resource packs in a directory whose names end so. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    //? >=1.21.11 {
    /*static Map<net.minecraft.resources.Identifier, net.minecraft.server.packs.resources.Resource> resources(String directory, String end) {
    *///?} else
    static Map<net.minecraft.resources.ResourceLocation, net.minecraft.server.packs.resources.Resource> resources(String directory, String end) {
        var manager = Minecraft.getInstance().getResourceManager();
        try {
            return manager.listResources(directory, id -> id.getPath().endsWith(end));
        } catch (NoSuchMethodError moved) { // from 26.3 on it takes a type of its own
            try {
                Class<?> selector = Class.forName("net.minecraft.server.packs.resources.ResourceManager$Selector");
                Object ending = java.lang.reflect.Proxy.newProxyInstance(selector.getClassLoader(), new Class<?>[]{selector},
                        (proxy, method, arguments) -> arguments[0].toString().endsWith(end));
                return (Map) net.minecraft.server.packs.resources.ResourceManager.class.getMethod("listResources", String.class, selector)
                        .invoke(manager, directory, ending);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /** Loads every entity texture, as if a player had met them all, and notes the panorama's files. */
    private static void loadLooseTextures(Minecraft mc) {
        resources("textures/entity", ".png")
                .forEach((id, resource) -> {
                    looseSources.put(id.toString(), resource);
                    mc.getTextureManager().getTexture(id);
                });
        resources("textures/gui/title/background", ".png")
                .forEach((id, resource) -> looseSources.put(id.toString(), resource));
    }

    private static boolean checkLooseTextures(List<String> out) {
        var loaded = TesseraCompat.loadedTextures(Minecraft.getInstance().getTextureManager());
        int compressed = 0, plain = 0, wrong = 0;
        long before = 0, after = 0;
        double worst = Double.POSITIVE_INFINITY;
        String worstName = "none";
        for (var entry : loaded.entrySet()) {
            String name = entry.getKey().toString();
            boolean cube = name.endsWith("/panorama"); // from 1.21.6 on
            if (!cube && !looseSources.containsKey(name)) {
                continue;
            }
            int glId = TesseraCompat.glId(entry.getValue());
            int target = cube ? GL13.GL_TEXTURE_CUBE_MAP : GL11.GL_TEXTURE_2D;
            if (cube) {
                GL11.glBindTexture(target, glId);
            } else {
                TesseraCompat.bindTexture(glId);
            }
            for (int face = 0; face < (cube ? 6 : 1); face++) {
                int image = cube ? GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X + face : target;
                int width = GL11.glGetTexLevelParameteri(image, 0, GL11.GL_TEXTURE_WIDTH);
                int height = GL11.glGetTexLevelParameteri(image, 0, GL11.GL_TEXTURE_HEIGHT);
                boolean isCompressed = GL11.glGetTexLevelParameteri(image, 0, GL13.GL_TEXTURE_COMPRESSED) != 0;
                before += 4L * width * height;
                after += isCompressed ? GL11.glGetTexLevelParameteri(image, 0, GL13.GL_TEXTURE_COMPRESSED_IMAGE_SIZE)
                        : 4L * width * height;
                compressed += isCompressed ? 1 : 0;
                plain += isCompressed ? 0 : 1;
                String file = cube ? name + CUBE_FACES[face] : name;
                double psnr = loosePsnr(image, width, height, looseSources.get(file), cube);
                if (psnr < worst) {
                    worst = psnr;
                    worstName = file;
                }
                if (psnr < (isCompressed ? MIN_LOOSE_PSNR : 90)) {
                    out.add(String.format("  %s (%dx%d%s): PSNR %.1f dB against its file", file, width, height,
                            isCompressed ? ", compressed" : "", psnr));
                    wrong++;
                }
            }
            if (cube) {
                GL11.glBindTexture(target, 0);
            }
        }
        out.add(String.format("textures outside atlases: %d compressed, %d as loaded, %d refused; %d KB of %d; worst %.1f dB (%s);"
                + " %d wrong", compressed, plain, LooseTextures.refused(), after / 1024, before / 1024, worst, worstName, wrong));
        return wrong == 0 && compressed > 0 && LooseTextures.compressed() > 0;
    }

    /** In the order of OpenGL's faces; the game turns each upside down (CubeMapTexture). */
    private static final String[] CUBE_FACES = {"_1.png", "_3.png", "_5.png", "_4.png", "_0.png", "_2.png"};

    /** The bound texture against its file, over every channel of every texel; 0 if an empty one is not. */
    private static double loosePsnr(int image, int width, int height, net.minecraft.server.packs.resources.Resource file,
                                    boolean upsideDown) {
        try (var in = file.open(); var source = com.mojang.blaze3d.platform.NativeImage.read(in)) {
            if (source.getWidth() != width || source.getHeight() != height) {
                return 0;
            }
            ByteBuffer expected = MemoryUtil.memAlloc(width * height * 4).order(ByteOrder.LITTLE_ENDIAN);
            ByteBuffer actual = readLevel(image, 0, width, height);
            try {
                TesseraCompat.copyImage(source, expected, 0);
                Error error = new Error();
                for (int i = 0; i < width * height; i++) {
                    int row = i / width;
                    int a = expected.getInt(((upsideDown ? height - 1 - row : row) * width + i % width) * 4);
                    int b = actual.getInt(i * 4);
                    if (a == 0) {
                        if (b != 0) {
                            return 0;
                        }
                        continue;
                    }
                    for (int shift = 0; shift < 32; shift += 8) {
                        int d = (a >>> shift & 0xFF) - (b >>> shift & 0xFF);
                        error.sum += (long) d * d;
                    }
                    error.count++;
                }
                return error.psnr();
            } finally {
                MemoryUtil.memFree(expected);
                MemoryUtil.memFree(actual);
            }
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static boolean shaderAnimationsChecked;

    private static boolean isBlocks(String atlasName) {
        return atlasName.endsWith("textures/atlas/blocks.png");
    }

    private static boolean checkAtlas(String name, TextureAtlas atlas, CompressionPipeline.Target expectedFormat,
                                      List<String> out) {
        int glId = TesseraCompat.glId(atlas);
        if (isBlocks(name) && AtlasStreaming.active()) {
            // Not all of it is in its texture: what the other checks read.
            animatedChanged++;
            shaderAnimationsChecked = ShaderAnimations.plays(atlas);
            int[] size = TesseraCompat.size(atlas);
            return StreamingCheck.run(name, atlas, glId, size[0], size[1], out);
        }
        TesseraCompat.bindTexture(glId);
        int width = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH);
        int height = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT);
        int maxLevel = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL);
        boolean ok = true;

        // Every level the sampler may reach must exist, compressed, at the right size.
        int levels = 0;
        for (int level = 0; level <= Math.min(maxLevel, 16); level++) {
            int w = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, level, GL11.GL_TEXTURE_WIDTH);
            int h = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, level, GL11.GL_TEXTURE_HEIGHT);
            if (w == 0 && h == 0 && level > 0 && (width >> level) == 0 && (height >> level) == 0) {
                break;
            }
            int format = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, level, GL11.GL_TEXTURE_INTERNAL_FORMAT);
            boolean expected = expectedFormat == CompressionPipeline.Target.BC1
                    ? format == GL_COMPRESSED_RGB_S3TC_DXT1 || format == GL_COMPRESSED_RGBA_S3TC_DXT1
                    : format == expectedFormat.glFormat();
            if (!expected || w != Math.max(1, width >> level) || h != Math.max(1, height >> level)) {
                out.add(String.format("  %s level %d: %dx%d format 0x%X (expected %s %dx%d)", name, level, w, h, format,
                        expectedFormat, Math.max(1, width >> level), Math.max(1, height >> level)));
                ok = false;
            }
            levels++;
        }

        ByteBuffer pixels = readLevel0(width, height);
        try {
            // Static sprites: the decoded atlas against the sprites' own pixels.
            List<TextureAtlasSprite> animated = new ArrayList<>();
            Error staticError = new Error();
            for (TextureAtlasSprite sprite : TesseraCompat.textures(atlas)) {
                if (TesseraCompat.isAnimated(sprite.contents())) {
                    animated.add(sprite);
                } else if (TesseraCompat.isOpen(sprite.contents().byMipLevel[0])) { // else nothing to compare with
                    compare(pixels, width, sprite, 0, staticError);
                }
            }
            double staticPsnr = staticError.psnr();
            // BC1 (with or without alpha) and ASTC 6x6 store 4 bits per texel or less, BC7 and ASTC 4x4 eight.
            boolean smallFormat = expectedFormat == CompressionPipeline.Target.BC1
                    || expectedFormat == CompressionPipeline.Target.BC1_ALPHA
                    || expectedFormat == CompressionPipeline.Target.ASTC_6X6;
            double minStatic = smallFormat ? MIN_STATIC_PSNR_BC1 : MIN_STATIC_PSNR;
            boolean staticOk = staticPsnr >= minStatic;
            out.add(String.format("%s %s %dx%d, %d levels (max %d): sprites PSNR %.1f dB over %d texels%s",
                    name, expectedFormat, width, height, levels, maxLevel, staticPsnr, staticError.count,
                    staticOk ? "" : " (below " + minStatic + ")"));
            ok &= staticOk;
            if (AtlasPolicy.isGuiAtlas(name)) {
                ok &= checkHiddenTexels(name, atlas, pixels, width, out);
            }
            ok &= checkMipLevels(name, atlas, out);
            if (isBlocks(name) && TextureFiltering.blends(name) && !TextureFiltering.tooFine()) {
                boolean active = TextureFiltering.active();
                if (!active) {
                    out.add("  the block atlas should be filtered, but the shaders have no map of it");
                }
                ok &= active && FilterCheck.run(name, atlas, glId, width, height, out);
            }
            if (DUMP_DIR != null) {
                dump(name, expectedFormat, atlas, pixels, width, height);
            }
            if (ShaderAnimations.plays(atlas)) {
                ok &= ShaderAnimationCheck.run(name, atlas, glId, width, height, pixels, animated, out);
                shaderAnimationsChecked = true;
            } else if (!animated.isEmpty()) {
                if (animated.stream().allMatch(sprite -> TesseraCompat.isOpen(sprite.contents().byMipLevel[0]))) {
                    ok &= checkAnimations(name, atlas, glId, width, height, pixels, animated, out);
                } else {
                    // The GPU has every frame, and with releaseSpriteImages on nobody else does.
                    out.add("  " + name + ": " + animated.size() + " animated sprites, whose images were freed: not compared");
                    animatedChanged++;
                }
                ok &= checkDeepLevels(name, atlas, out);
            }
        } finally {
            MemoryUtil.memFree(pixels);
        }
        return ok;
    }

    /** Every mip level against those the game made for each sprite, where they are still in memory (releaseSpriteMipmaps off). */
    private static boolean checkMipLevels(String name, TextureAtlas atlas, List<String> out) {
        boolean ok = true;
        for (int level = 1; ; level++) {
            int width = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, level, GL11.GL_TEXTURE_WIDTH);
            int height = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, level, GL11.GL_TEXTURE_HEIGHT);
            List<TextureAtlasSprite> sprites = new ArrayList<>();
            for (TextureAtlasSprite sprite : TesseraCompat.textures(atlas)) {
                var images = sprite.contents().byMipLevel;
                if (images.length > level && TesseraCompat.isOpen(images[level]) && !TesseraCompat.isAnimated(sprite.contents())) {
                    sprites.add(sprite);
                }
            }
            if (width <= 0 || sprites.size() < 2) {
                return ok;
            }
            ByteBuffer pixels = MemoryUtil.memAlloc(width * height * 4).order(ByteOrder.LITTLE_ENDIAN);
            try {
                TesseraCompat.resetUnpackState();
                GL11.glPixelStorei(GL11.GL_PACK_ROW_LENGTH, 0);
                GL11.glPixelStorei(GL11.GL_PACK_SKIP_ROWS, 0);
                GL11.glPixelStorei(GL11.GL_PACK_SKIP_PIXELS, 0);
                GL11.glGetTexImage(GL11.GL_TEXTURE_2D, level, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
                double squared = 0;
                long seen = 0, crossed = 0;
                for (TextureAtlasSprite sprite : sprites) {
                    int padding = TesseraCompat.padding(sprite) >> level;
                    int left = (sprite.getX() >> level) + padding, top = (sprite.getY() >> level) + padding;
                    for (int y = 0; y < sprite.contents().height() >> level; y++) {
                        for (int x = 0; x < sprite.contents().width() >> level; x++) {
                            int a = TesseraCompat.abgr(sprite.contents().byMipLevel[level], x, y);
                            int b = pixels.getInt(((top + y) * width + left + x) * 4);
                            crossed += (a >>> 24 >= 26) != (b >>> 24 >= 26) ? 1 : 0;
                            if (a >>> 24 != 0) {
                                for (int shift = 0; shift < 24; shift += 8) {
                                    int d = (a >>> shift & 255) - (b >>> shift & 255);
                                    squared += d * d;
                                }
                                seen++;
                            }
                        }
                    }
                }
                double psnr = seen == 0 ? 99 : 10 * Math.log10(65025.0 * 3 * seen / Math.max(squared, 1e-9));
                // From level 3 on a 4x4 block has the texels of several sprites, and no format takes many unrelated colours.
                boolean grouped = isBlocks(name) && Config.get(Config.ARRANGE_ATLASES);
                boolean right = psnr >= (level < 3 ? 24 : grouped ? 27 : 20) && crossed <= seen / 200;
                ok &= right;
                out.add(String.format("  %s level %d against the game's own: PSNR %.1f dB, %d of %d texels across the cutout threshold%s",
                        name, level, psnr, crossed, seen, right ? "" : " (NOT its mip levels)"));
            } finally {
                MemoryUtil.memFree(pixels);
            }
        }
    }

    /** The sprites' own pixels and what the driver decodes, side by side as raw RGBA files (see DUMP_DIR). */
    private static void dump(String name, CompressionPipeline.Target format, TextureAtlas atlas, ByteBuffer decoded,
                             int width, int height) {
        ByteBuffer original = MemoryUtil.memCalloc(width * height * 4).order(ByteOrder.LITTLE_ENDIAN);
        try {
            for (TextureAtlasSprite sprite : TesseraCompat.textures(atlas)) {
                int padding = TesseraCompat.padding(sprite);
                for (int y = 0; y < sprite.contents().height(); y++) {
                    for (int x = 0; x < sprite.contents().width(); x++) {
                        original.putInt(((sprite.getY() + padding + y) * width + sprite.getX() + padding + x) * 4,
                                TesseraCompat.spriteAbgr(sprite, 0, x, y));
                    }
                }
            }
            String safe = name.replaceAll("[^A-Za-z0-9._-]", "_");
            Path dir = Path.of(DUMP_DIR);
            Files.createDirectories(dir);
            byte[] bytes = new byte[width * height * 4];
            original.get(0, bytes);
            Files.write(dir.resolve(safe + ".orig.rgba"), bytes);
            decoded.get(0, bytes);
            Files.write(dir.resolve(safe + ".dec.rgba"), bytes);
            Files.writeString(dir.resolve(safe + ".txt"), width + " " + height + " " + format + "\n");
        } catch (IOException e) {
            LOGGER.warn("Could not dump {}", name, e);
        } finally {
            MemoryUtil.memFree(original);
        }
    }

    /** Ticks the atlas (as the client does every tick) and checks the animated sprites. */
    private static boolean checkAnimations(String name, TextureAtlas atlas, int glId, int width, int height,
                                           ByteBuffer before, List<TextureAtlasSprite> animated, List<String> out) {
        for (int i = 0; i < ANIMATION_TICKS; i++) {
            atlas.tick();
        }
        TesseraCompat.bindTexture(glId);
        ByteBuffer after = readLevel0(width, height);
        try {
            int changed = 0, matching = 0;
            List<String> mismatched = new ArrayList<>();
            for (TextureAtlasSprite sprite : animated) {
                if (differs(before, after, width, sprite)) {
                    changed++;
                }
                double best = 0.0;
                for (int frame : TesseraCompat.uniqueFrames(sprite.contents())) {
                    Error e = new Error();
                    compare(after, width, sprite, frame, e);
                    best = Math.max(best, e.psnr());
                }
                if (best >= MIN_FRAME_PSNR) {
                    matching++;
                } else {
                    mismatched.add(String.format("%s %.1f dB (%dx%d at %d,%d, %d frames)", sprite.contents().name(), best,
                            sprite.contents().width(), sprite.contents().height(), sprite.getX(), sprite.getY(),
                            TesseraCompat.uniqueFrames(sprite.contents()).length));
                }
            }
            animatedChanged += changed;
            boolean ok = matching == animated.size();
            out.add(String.format("%s: %d animated sprites, %d changed after %d ticks, %d show one of their frames%s",
                    name, animated.size(), changed, ANIMATION_TICKS, matching, ok ? "" : " FAIL:"));
            mismatched.forEach(m -> out.add("    " + m));
            return ok;
        } finally {
            MemoryUtil.memFree(after);
        }
    }

    private static boolean differs(ByteBuffer a, ByteBuffer b, int atlasWidth, TextureAtlasSprite sprite) {
        int padding = TesseraCompat.padding(sprite);
        for (int y = 0; y < sprite.contents().height(); y++) {
            int row = ((sprite.getY() + padding + y) * atlasWidth + sprite.getX() + padding) * 4;
            for (int x = 0; x < sprite.contents().width(); x++) {
                if (a.getInt(row + x * 4) != b.getInt(row + x * 4)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Level 0 of the bound texture as RGBA8, decoded by the driver. */
    /**
     * The smallest levels (patched on the worker thread and uploaded in bands) against their RGBA copies:
     * a band written at the wrong place or with the wrong block layout would decode as garbage. The
     * copies run up to a few ticks ahead of the GPU, so animated texels may differ a little.
     */
    private static boolean checkDeepLevels(String name, TextureAtlas atlas, List<String> out) {
        boolean ok = true;
        TesseraCompat.bindTexture(TesseraCompat.glId(atlas));
        for (var entry : net.bichal.mods.tessera.compress.CompressedAnimationUploader.deepLevelCopies(atlas).entrySet()) {
            int level = entry.getKey();
            var copy = entry.getValue();
            ByteBuffer decoded = readLevel(level, copy.width(), copy.height());
            try {
                ByteBuffer expected = copy.rgba8();
                Error error = new Error();
                for (int i = 0; i < copy.width() * copy.height(); i++) {
                    if ((expected.get(i * 4 + 3) & 0xFF) == 0) {
                        continue; // transparent: its colour is free
                    }
                    for (int c = 0; c < 4; c++) {
                        int d = (decoded.get(i * 4 + c) & 0xFF) - (expected.get(i * 4 + c) & 0xFF);
                        error.sum += (long) d * d;
                    }
                    error.count++;
                }
                boolean levelOk = error.psnr() >= MIN_DEEP_PSNR;
                out.add(String.format("  %s level %d (patched on the worker thread): PSNR %.1f dB against its copy%s",
                        name, level, error.psnr(), levelOk ? "" : " (below " + MIN_DEEP_PSNR + ")"));
                ok &= levelOk;
            } finally {
                MemoryUtil.memFree(decoded);
            }
        }
        return ok;
    }

    private static ByteBuffer readLevel0(int width, int height) {
        return readLevel(0, width, height);
    }

    private static ByteBuffer readLevel(int level, int width, int height) {
        return readLevel(GL11.GL_TEXTURE_2D, level, width, height);
    }

    private static ByteBuffer readLevel(int image, int level, int width, int height) {
        ByteBuffer buffer = MemoryUtil.memAlloc(width * height * 4).order(ByteOrder.LITTLE_ENDIAN);
        int packBuffer = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
        GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 4);
        GL11.glPixelStorei(GL11.GL_PACK_ROW_LENGTH, 0);
        GL11.glPixelStorei(GL11.GL_PACK_SKIP_PIXELS, 0);
        GL11.glPixelStorei(GL11.GL_PACK_SKIP_ROWS, 0);
        GL11.glGetTexImage(image, level, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, buffer);
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, packBuffer);
        return buffer;
    }

    /** Squared error of a sprite's region (without padding) against one of its frames; transparent texels skipped. */
    /**
     * The GUI atlas (compressGuiAtlas): every fully transparent texel of its static sprites decodes as
     * exactly (0, 0, 0, 0), as the crosshair's inverted blending needs.
     */
    private static boolean checkHiddenTexels(String name, TextureAtlas atlas, ByteBuffer pixels, int atlasWidth,
                                             List<String> out) {
        int hidden = 0, wrong = 0, maxChannel = 0;
        for (TextureAtlasSprite sprite : TesseraCompat.textures(atlas)) {
            if (TesseraCompat.isAnimated(sprite.contents()) || !TesseraCompat.isOpen(sprite.contents().byMipLevel[0])) {
                continue;
            }
            int padding = TesseraCompat.padding(sprite);
            int x0 = sprite.getX() + padding, y0 = sprite.getY() + padding;
            for (int y = 0; y < sprite.contents().height(); y++) {
                for (int x = 0; x < sprite.contents().width(); x++) {
                    if ((TesseraCompat.spriteAbgr(sprite, 0, x, y) >>> 24) != 0) {
                        continue;
                    }
                    hidden++;
                    int actual = pixels.getInt(((y0 + y) * atlasWidth + x0 + x) * 4);
                    if (actual != 0) {
                        wrong++;
                        for (int shift = 0; shift < 32; shift += 8) {
                            maxChannel = Math.max(maxChannel, (actual >>> shift) & 0xFF);
                        }
                    }
                }
            }
        }
        out.add(String.format("  %s: %d transparent texels, %d not decoded as 0 (largest channel %d)",
                name, hidden, wrong, maxChannel));
        return wrong == 0;
    }

    private static void compare(ByteBuffer atlas, int atlasWidth, TextureAtlasSprite sprite, int frame, Error error) {
        int padding = TesseraCompat.padding(sprite);
        int x0 = sprite.getX() + padding, y0 = sprite.getY() + padding;
        for (int y = 0; y < sprite.contents().height(); y++) {
            for (int x = 0; x < sprite.contents().width(); x++) {
                int expected = TesseraCompat.spriteAbgr(sprite, frame, x, y);
                if ((expected >>> 24) == 0) {
                    continue;
                }
                int actual = atlas.getInt(((y0 + y) * atlasWidth + x0 + x) * 4);
                for (int shift = 0; shift < 32; shift += 8) {
                    int d = ((expected >>> shift) & 0xFF) - ((actual >>> shift) & 0xFF);
                    error.sum += (long) d * d;
                }
                error.count++;
            }
        }
    }

    /**
     * Whether an overlay (the resource-loading screen) is up: {@code Minecraft.getOverlay()}
     * up to 26.1 ({@code method_18506} in a Fabric production run), {@code Minecraft.gui.overlay()}
     * from 26.2. Looked up by name so one jar checks both.
     */
    private static boolean overlayShown(Minecraft mc) {
        for (String name : new String[]{"getOverlay", "method_18506"}) {
            try {
                return Minecraft.class.getMethod(name).invoke(mc) != null;
            } catch (NoSuchMethodException e) {
                // the next name, then 26.2's gui.overlay()
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Tessera self-test: no way to see the loading overlay", e);
            }
        }
        try {
            Object gui = Minecraft.class.getField("gui").get(mc);
            return gui.getClass().getMethod("overlay").invoke(gui) != null;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Tessera self-test: no way to see the loading overlay", e);
        }
    }

    private static final class Error {
        long sum;
        long count;

        double psnr() {
            if (count == 0) {
                return Double.POSITIVE_INFINITY;
            }
            double mse = (double) sum / (count * 4);
            return mse == 0 ? Double.POSITIVE_INFINITY : 10 * Math.log10(255.0 * 255.0 / mse);
        }
    }
}
