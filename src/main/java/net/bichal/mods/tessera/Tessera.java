package net.bichal.mods.tessera;

import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import net.bichal.mods.tessera.compress.AtlasStreaming;
import net.bichal.mods.tessera.atlas.AtlasCompressionDriver;
import net.bichal.mods.tessera.cache.AtlasCache;
import net.bichal.mods.tessera.compat.ModCompat;
import net.bichal.mods.tessera.compress.GpuTextureSupport;
import net.bichal.mods.tessera.compress.LooseTextures;
import net.bichal.mods.tessera.compress.AtlasShaders;
import net.bichal.mods.tessera.compress.SpriteImages;
import net.bichal.mods.tessera.compress.backend.TesseraRuntime;
import net.bichal.mods.tessera.compress.gpu.GpuCompression;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.gui.KnownEngineBugLogFilter;
import net.bichal.mods.tessera.selftest.TesseraSelfTest;
import net.bichal.mods.tessera.vram.VramBudgetEngine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import net.minecraft.client.Minecraft;
//? if neoforge {
import net.bichal.mods.tessera.datagen.DataGenerators;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
//? >=1.21.10 {
/*import net.bichal.mods.tessera.gui.DebugOverlay;
*///?}
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
//?}

//? if neoforge
@Mod(value = Tessera.MOD_ID, dist = Dist.CLIENT)
public final class Tessera {

    public static final String MOD_ID = "tessera";
    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera");

    /**
     * Startup shared by both loaders: log filter, background warm-up and the self-test hook.
     */
    public static void init() {
        // Installed at mod construction rather than later: it only configures Log4j2 and
        // touches no GL state, and should run before the very first resource reload (and so
        // the first atlas stitch), which is when MC-293754's log spam starts. See
        // KnownEngineBugLogFilter's own class doc for what this suppresses.
        KnownEngineBugLogFilter.install();
        Health.start();

        Thread warmUp = new Thread(Tessera::warmUpCpu, "Tessera warm-up");
        warmUp.setDaemon(true);
        warmUp.start();

        ModCompat.isKerriaLoaded();

        //? if fabric {
        /*net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(client -> onClientTick());
        *///?} else {
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(
                net.neoforged.neoforge.client.event.ClientTickEvent.Post.class, event -> onClientTick());
        //?}

        if (TesseraSelfTest.ENABLED) {
            TesseraSelfTest.register();
        }
    }

    /**
     * Loads, while the game starts, what the first atlas would otherwise wait for on the render thread:
     * the native bridge (unpacked from the jar) with its encoders' tables, and the codec of the disk cache,
     * whose native library alone takes about 0.1 s. An atlas that comes earlier waits for it as before.
     */
    private static void warmUpCpu() {
        try {
            TesseraRuntime.warmUp();
            AtlasCache.warmUp();
            Health.tryAll();
        } catch (Throwable t) {
            LOGGER.debug("Tessera warm-up failed; what it loads is loaded when first used", t);
        }
    }

    /** Once per client tick, on the render thread. */
    private static void onClientTick() {
        Health.tick();
        // Whatever has been turned off finishes what it had begun.
        Health.always(Module.MEMORY, SpriteImages::tick);
        Health.always(Module.LOOSE_TEXTURES, LooseTextures::tick);
        Health.guard(Module.SHADERS, AtlasShaders::tick);
        Health.guard(Module.STREAMING, AtlasStreaming::tick);
    }

    /**
     * Fills the GL capability caches. Runs on the render thread: GL.getCapabilities() only
     * works on a thread with a current context, and these checks are later read from
     * background compression threads that have none.
     */
    public static void warmUpGl() {
        boolean bc7Supported = GpuTextureSupport.BC7.isSupported();
        GpuTextureSupport.BC1.warmUp();
        GpuTextureSupport.ASTC.warmUp();
        VramBudgetEngine.warmUp();

        if (GpuTextureSupport.BC7.isKnown() && !bc7Supported) {
            LOGGER.info("This GPU/driver does not expose GL_COMPRESSED_RGBA_BPTC_UNORM (BC7); "
                    + "Tessera uses ASTC for atlases with transparency where the driver has it.");
        }
        if (GpuTextureSupport.BC1.isKnown() && !GpuTextureSupport.BC1.isSupported()) {
            LOGGER.info("This GPU/driver does not expose GL_EXT_texture_compression_s3tc (BC1).");
        }
        LOGGER.info("GPU texture compression: BC1 {}, BC7 {}, ASTC {}",
                GpuTextureSupport.BC1.isSupported(), bc7Supported, GpuTextureSupport.ASTC.isSupported());
        GpuCompression.refresh();
    }

    /**
     * Applies a change of the reload-sensitive settings: rebuilds the cache against a new
     * directory and reloads resources so every atlas is compressed again. Both loaders call it
     * (NeoForge from its config reload event, Fabric from the settings screen).
     */
    public static void applySettingsChange(Config.ReloadSensitiveSnapshot previous, Config.ReloadSensitiveSnapshot current) {
        if (current.equals(previous)) {
            return;
        }

        if (!current.cacheDirectory().equals(previous.cacheDirectory())) {
            AtlasCompressionDriver.invalidateCache();
            Health.retry(Module.CACHE);
        }

        LOGGER.info("Tessera settings changed in a way that affects atlas compression ({} -> {}); "
                + "reloading resources to apply.", previous, current);

        // The change may come from a thread other than the render thread (NeoForge's config file
        // watcher), and Minecraft's resource-reload entry point asserts render-thread ownership,
        // so it always hops through Minecraft#execute. The GPU state needs the context too, and is
        // settled before the reload compresses anything.
        Minecraft.getInstance().execute(() -> {
            GpuCompression.refresh();
            Minecraft.getInstance().reloadResourcePacks();
        });
    }

    //? if neoforge {
    /**
     * Snapshot of the reload-sensitive settings as of the last time they
     * were known-applied (mod construction, or the last
     * {@link #onConfigReloading} that acted on a change). Compared against
     * the just-reloaded values in {@link #onConfigReloading} to decide
     * whether a resource reload is actually warranted -- see
     * {@link Config.ReloadSensitiveSnapshot} for which settings this covers.
     */
    private Config.ReloadSensitiveSnapshot lastAppliedSettings;

    public Tessera(IEventBus modEventBus, ModContainer modContainer) {
        modContainer.registerConfig(ModConfig.Type.CLIENT, Config.SPEC);

        modContainer.registerExtensionPoint(
                IConfigScreenFactory.class,
                (container, parent) -> new net.bichal.mods.tessera.client.TesseraConfigScreen(parent)
        );

        init();

        modEventBus.addListener(this::onConfigLoading);

        modEventBus.addListener(this::onClientSetup);
        modEventBus.addListener(this::onConfigReloading);
        //? >=1.21.10 {
        /*// NeoForge's debug-entry event arrived in 21.10; the 1.21.10 build also runs on 1.21.7 - 1.21.9.
        if (net.bichal.mods.tessera.compat.TesseraCompat.hasClass(
                "net.neoforged.neoforge.client.event.RegisterDebugEntriesEvent")) {
            modEventBus.addListener(DebugOverlay::registerDebugEntries);
        }
        *///?}

        DataGenerators.register(modEventBus);

    }

    private void onClientSetup(FMLClientSetupEvent event) {
        event.enqueueWork(Tessera::warmUpGl);
    }

    private void onConfigLoading(ModConfigEvent.Loading event) {
        if (event.getConfig().getSpec() == Config.SPEC) {
            this.lastAppliedSettings = Config.ReloadSensitiveSnapshot.capture();
            if (Config.usedEarly() != null) {
                applySettingsChange(Config.usedEarly(), this.lastAppliedSettings);
            }
        }
    }

    /**
     * Fires whenever {@link Config#SPEC}'s backing file changes on disk, including the
     * settings screen's. Reloads resources only when one of
     * {@link Config.ReloadSensitiveSnapshot}'s settings changed value (see
     * {@link #applySettingsChange}); the debug overlay setting is read every frame and needs none.
     */
    private void onConfigReloading(ModConfigEvent.Reloading event) {
        if (event.getConfig().getSpec() != Config.SPEC) {
            return;
        }

        Config.ReloadSensitiveSnapshot current = Config.ReloadSensitiveSnapshot.capture();
        Config.ReloadSensitiveSnapshot previous = this.lastAppliedSettings;
        this.lastAppliedSettings = current;

        applySettingsChange(previous, current);
    }
    //?}
}
