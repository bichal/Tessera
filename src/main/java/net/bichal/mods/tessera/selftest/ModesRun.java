package net.bichal.mods.tessera.selftest;

import net.bichal.mods.celeris.client.ClientGame;
import net.bichal.mods.celeris.platform.Mods;
import net.bichal.mods.celeris.settings.Setting;
import net.bichal.mods.tessera.compat.GlTextures;
import net.bichal.mods.tessera.compat.Platform;
import net.bichal.mods.tessera.compat.Vulkan;
import net.bichal.mods.tessera.compress.CompressedAnimationUploader;
import net.bichal.mods.tessera.compress.CompressedAtlases;
import net.bichal.mods.tessera.compress.LooseTextures;
import net.bichal.mods.tessera.compress.ShaderAnimations;
import net.bichal.mods.tessera.compress.gpu.GpuPipeline;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.health.Health;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlas;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * {@code -Dtessera.selftest.modes=true}: how long frames take on this computer with each way of handling the animated
 * textures of the blocks, one after the other in the same world and from the same place. It checks nothing: it is for
 * graphics cards that nobody has at hand, Intel's integrated ones above all, whose drivers may wait at each upload.
 * It takes some minutes, and leaves the settings file as it was.
 */
public final class ModesRun implements TesseraSelfTest.Run {

    private static final String MODES_PROP = System.getProperty("tessera.selftest.modes", "");
    static final boolean WANTED = !MODES_PROP.isEmpty() && !"false".equalsIgnoreCase(MODES_PROP);

    private record Mode(String name, List<Setting<Boolean>> on) {
    }

    private static final List<Mode> ALL_MODES = List.of(
            new Mode("no compression", List.of(Config.DISABLE_NATIVE_COMPRESSION)),
            new Mode("uncompressed + VRAM", List.of(Config.DISABLE_NATIVE_COMPRESSION, Config.ANIMATION_FRAMES_IN_VRAM)),
            new Mode("compressed (PBO)", List.of()),
            new Mode("default", List.of(Config.ANIMATION_FRAMES_IN_VRAM)),
            new Mode("animations in shaders", List.of(Config.ANIMATIONS_IN_SHADER)),
            new Mode("split animations", List.of(Config.SPLIT_ANIMATIONS)),
            new Mode("everything on GPU", List.of(Config.EVERYTHING_ON_GPU)),
            new Mode("preset All GPU", List.of(Config.EVERYTHING_ON_GPU, Config.ANIMATIONS_IN_SHADER, Config.COMPRESS_LOOSE_TEXTURES)),
            new Mode("no compression again", List.of(Config.DISABLE_NATIVE_COMPRESSION))); // is the computer as fast as it was?

    private static final List<Mode> MODES = selectModes();

    private static List<Mode> selectModes() {
        if (MODES_PROP.isEmpty() || "true".equalsIgnoreCase(MODES_PROP) || "false".equalsIgnoreCase(MODES_PROP)) {
            return ALL_MODES;
        }
        List<String> wanted = Arrays.stream(MODES_PROP.split(",")).map(String::trim).toList();
        List<Mode> picked = ALL_MODES.stream().filter(m -> wanted.contains(m.name())).toList();
        return picked.isEmpty() ? ALL_MODES : picked;
    }

    /** Water, lava, fire and other animated blocks before the player, and ordinary ones around them. */
    private static final List<String> SCENE = List.of("gamerule doDaylightCycle false", "gamerule advance_time false", "time set 6000",
            "fill -24 -61 -4 24 -61 44 grass_block", "fill -24 -61 4 -9 -61 40 water", "fill -8 -61 4 7 -61 40 magma_block",
            "fill 8 -61 4 23 -61 40 lava", "fill -24 -60 41 24 -52 41 prismarine", "fill -24 -60 42 24 -50 42 sea_lantern",
            "fill -7 -60 10 6 -60 10 netherrack", "fill -7 -59 10 6 -59 10 fire", "fill -7 -60 20 3 -57 20 oak_leaves",
            "fill -7 -60 30 6 -54 30 obsidian", "fill -6 -59 30 5 -55 30 nether_portal", "tp @s 0.5 -50 -8 0 25");

    /** Ticks: to the title screen, from the world to the scene, between commands, without a change before measuring, measured, and at most waiting. */
    private static final int OPEN_AFTER = 150, SETTLE = 60, APART = 4, QUIET = 160, MEASURED = 400, GIVE_UP = 6000;

    private final List<String> report = new ArrayList<>();
    private int now, joined, mode = -1, began, changed, measuringSince, registrations;
    private CompletableFuture<Void> loading;

    /** Frame times in nanoseconds while measuring, in turn those without and with a game tick before them. */
    private static final long[] TIMES = new long[1 << 17];
    private static final boolean[] TICKED = new boolean[1 << 17];
    private static int frames;
    private static long lastFrame;
    private static boolean measuring, ticked;
    private static long animCycleStart, animCycleNanos, animCycleMaxNanos;
    private static int animCycles;

    /** Called at HEAD of TextureAtlas.cycleAnimationFrames when measuring. */
    public static void beginAnimCycle() {
        if (measuring) {
            animCycleStart = System.nanoTime();
        }
    }

    /** Called at RETURN of TextureAtlas.cycleAnimationFrames when measuring. */
    public static void endAnimCycle() {
        if (measuring && animCycleStart != 0L) {
            long dt = System.nanoTime() - animCycleStart;
            animCycleNanos += dt;
            if (dt > animCycleMaxNanos) {
                animCycleMaxNanos = dt;
            }
            animCycles++;
            animCycleStart = 0L;
        }
    }

    /** The game has drawn the world. */
    public static void frame() {
        if (!measuring) {
            return;
        }
        long now = System.nanoTime();
        if (lastFrame != 0 && frames < TIMES.length) {
            TICKED[frames] = ticked;
            TIMES[frames++] = now - lastFrame;
        }
        lastFrame = now;
        ticked = false;
    }

    @Override
    public void tick(Minecraft mc, int tick) {
        ticked = true;
        now = tick;
        if (mc.level == null || mc.player == null) {
            if (tick == OPEN_AFTER) {
                TestWorld.open(mc);
            }
            return;
        }
        if (joined == 0) {
            joined = tick;
            prepare(mc);
        }
        int since = tick - joined - SETTLE;
        if (since < SCENE.size() * APART) {
            if (since >= 0 && since % APART == 0) {
                mc.player.connection.sendCommand(SCENE.get(since / APART));
            }
        } else if (mode < 0) {
            next(mc);
        } else if (measuring) {
            if (tick - measuringSince >= MEASURED) {
                measuring = false;
                report.add(result(MODES.get(mode), measuringSince - began));
                TesseraSelfTest.LOGGER.info(report.get(report.size() - 1));
                next(mc);
            }
        } else if (settled(tick) || tick - began > GIVE_UP) {
            measuring = true;
            measuringSince = tick;
            frames = 0;
            lastFrame = 0;
            animCycleStart = 0;
            animCycleNanos = 0;
            animCycleMaxNanos = 0;
            animCycles = 0;
        }
    }

    /** As many frames as the computer can draw, whether the player is there or not. */
    private void prepare(Minecraft mc) {
        mc.options.enableVsync().set(false);
        mc.options.framerateLimit().set(260);
        mc.options.pauseOnLostFocus = false;
        int rd = Integer.getInteger("tessera.selftest.rd", 8);
        if (rd > 0) {
            mc.options.renderDistance().set(rd);
        }
        //? >=1.21.4
        /*mc.options.inactivityFpsLimit().set(net.minecraft.client.InactivityFpsLimit.MINIMIZED);*/
        report.add("Minecraft " + version() + ", Tessera " + Platform.version() + ", " + Mods.loader() + ", Java " + System.getProperty("java.version")
                + ", " + System.getProperty("os.name") + " " + System.getProperty("os.arch"));
        report.add(Vulkan.active() ? "Vulkan" : GL11.glGetString(GL11.GL_VENDOR) + ", " + GL11.glGetString(GL11.GL_RENDERER) + ", "
                + GL11.glGetString(GL11.GL_VERSION));
        report.add("window " + mc.getWindow().getWidth() + "x" + mc.getWindow().getHeight() + ", render distance " + mc.options.renderDistance().get());
        report.add(String.format("%-22s %8s %9s %9s %9s %11s %11s %10s %9s %8s  %s", "mode", "frames/s", "median ms", "worst 1%", "worst .1%",
                "plain frame", "after tick", "anim us/t", "blocks MB", "ready s", "notes"));
    }

    private static String version() {
        //? if >=1.21.10 {
        /*return SharedConstants.getCurrentVersion().name();
        *///?} else
        return SharedConstants.getCurrentVersion().getName();
    }

    private void next(Minecraft mc) {
        if (++mode == MODES.size()) {
            TesseraSelfTest.finish(mc, " (modes)", true, report);
            return;
        }
        Mode wanted = MODES.get(mode);
        for (Mode one : ALL_MODES) {
            one.on().forEach(setting -> setting.set(wanted.on().contains(setting)));
        }
        ShaderAnimations.settingChanged();
        load(mc);
        if (wanted.on().contains(Config.ANIMATIONS_IN_SHADER) || wanted.on().contains(Config.SPLIT_ANIMATIONS)) {
            // The game uploads its textures before it compiles its shaders: only the second time are those ready for them.
            loading.thenRunAsync(() -> load(mc), mc);
        }
    }

    private void load(Minecraft mc) {
        began = changed = now;
        registrations = -1;
        loading = mc.reloadResourcePacks();
    }

    /** Whether nothing is being loaded or encoded, and has not been for a while. */
    private boolean settled(int tick) {
        int registered = CompressedAtlases.registrations();
        if (!loading.isDone() || ClientGame.isLoading() || registered != registrations || CompressedAnimationUploader.pendingUpgrades() > 0 || !GpuPipeline.idle()
                || Config.get(Config.COMPRESS_LOOSE_TEXTURES) && !LooseTextures.idle()) {
            registrations = registered;
            changed = tick;
        }
        return tick - changed >= QUIET;
    }

    private static String result(Mode mode, int ticks) {
        long[] sorted = Arrays.copyOf(TIMES, frames);
        Arrays.sort(sorted);
        if (frames < 20) {
            return mode.name() + ": only " + frames + " frames drawn";
        }
        double sum = 0;
        double[] by = new double[2];
        int[] count = new int[2];
        for (int i = 0; i < frames; i++) {
            sum += TIMES[i];
            by[TICKED[i] ? 1 : 0] += TIMES[i];
            count[TICKED[i] ? 1 : 0]++;
        }
        List<String> notes = new ArrayList<>();
        notes.add("blocks " + CompressedAtlases.all().entrySet().stream().filter(one -> AtlasCheck.isBlocks(one.getKey()))
                .map(one -> one.getValue().toString()).findFirst().orElse("RGBA8888"));
        CompressedAtlases.all().keySet().stream().filter(AtlasCheck::isBlocks).filter(ShaderAnimations::plays).findFirst()
                .ifPresent(atlas -> notes.add("played by shaders"));
        if (GpuPipeline.failure() != null) {
            notes.add("GPU: " + GpuPipeline.failure());
        }
        if (!Health.failures().isEmpty()) {
            notes.add("turned off: " + Health.off());
        }
        double animUs = animCycleNanos / 1e3 / Math.max(1, MEASURED);
        return String.format("%-22s %8.1f %9.2f %9.2f %9.2f %11.2f %11.2f %10.1f %9.1f %8.1f  %s", mode.name(), frames / (sum / 1e9), ms(sorted, 0.5),
                ms(sorted, 0.99), ms(sorted, 0.999), by[0] / Math.max(1, count[0]) / 1e6, by[1] / Math.max(1, count[1]) / 1e6,
                animUs, blockAtlasBytes() / 1048576.0, ticks / 20.0,
                String.join(", ", notes));
    }

    /** What the block atlas takes on the GPU, with its mip levels; 0 with Vulkan, which cannot be asked. */
    private static long blockAtlasBytes() {
        if (Vulkan.active()) {
            return 0;
        }
        Object atlas = GlTextures.loadedTextures(Minecraft.getInstance().getTextureManager()).get(TextureAtlas.LOCATION_BLOCKS);
        GlTextures.bindTexture(GlTextures.glId(atlas));
        long bytes = 0;
        for (int level = 0, levels = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL); level <= levels; level++) {
            bytes += Pixels.parameter(level, GL13.GL_TEXTURE_COMPRESSED) != 0 ? Pixels.parameter(level, GL13.GL_TEXTURE_COMPRESSED_IMAGE_SIZE)
                    : 4L * Pixels.parameter(level, GL11.GL_TEXTURE_WIDTH) * Pixels.parameter(level, GL11.GL_TEXTURE_HEIGHT);
        }
        return bytes;
    }

    private static double ms(long[] sorted, double part) {
        return sorted[(int) Math.min(sorted.length - 1L, (long) (sorted.length * part))] / 1e6;
    }
}
