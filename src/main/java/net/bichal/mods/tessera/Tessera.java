package net.bichal.mods.tessera;

import net.bichal.mods.tessera.atlas.AtlasChains;
import net.bichal.mods.tessera.cache.AtlasCache;
import net.bichal.mods.tessera.client.TesseraConfigScreen;
import net.bichal.mods.tessera.compat.ModCompat;
import net.bichal.mods.tessera.compat.Platform;
import net.bichal.mods.tessera.compress.AtlasShaders;
import net.bichal.mods.tessera.compress.AtlasStreaming;
import net.bichal.mods.tessera.compress.CompressedAnimationUploader;
import net.bichal.mods.tessera.compress.GpuTextureSupport;
import net.bichal.mods.tessera.compress.LooseTextures;
import net.bichal.mods.tessera.compress.SpriteImages;
import net.bichal.mods.tessera.compress.backend.TesseraRuntime;
import net.bichal.mods.tessera.compress.gpu.GpuCompression;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.entity.EntityDrawing;
import net.bichal.mods.tessera.gui.KnownEngineBugLogFilter;
import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import net.bichal.mods.tessera.mesh.MeshBuilding;
import net.bichal.mods.tessera.requiredmods.RequiredMods;
import net.bichal.mods.tessera.selftest.TesseraSelfTest;
import net.bichal.mods.tessera.vram.VramBudgetEngine;
import net.bichal.mods.tessera.world.ClientTicks;
import net.bichal.mods.tessera.world.WorldDrawing;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
//? if neoforge {
import net.bichal.mods.tessera.datagen.DataGenerators;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
//?}
//? if neoforge && >=1.20.5 {
import net.neoforged.fml.ModContainer;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
//?} else if neoforge {
/*import net.neoforged.fml.ModLoadingContext;
import net.neoforged.neoforge.client.ConfigScreenHandler.ConfigScreenFactory;
*///?}

/** Before 1.21, NeoForge starts it through {@code TesseraEntry}. */
//? if neoforge && >=1.21
@net.neoforged.fml.common.Mod(value = Tessera.MOD_ID, dist = net.neoforged.api.distmarker.Dist.CLIENT)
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

        //? if neoforge && <1.21.10
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(net.bichal.mods.tessera.keybinds.TesseraKeyBinds::onKeyInput);
        //? if neoforge && =1.21.1 {
        if (net.bichal.mods.tessera.compat.TesseraCompat.hasClass("org.embeddedt.embeddium.api.OptionGUIConstructionEvent")) {
            net.bichal.mods.tessera.client.EmbeddiumPages.register();
        }
        //?}

        Platform.eachTick(game -> onClientTick());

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
        ClientTicks.next();
        Health.tick();
        EntityDrawing.refresh();
        WorldDrawing.refresh();
        MeshBuilding.refresh();
        // Whatever has been turned off finishes what it had begun.
        Health.always(Module.ANIMATIONS, CompressedAnimationUploader::tick);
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
     * Applies a change of the settings the textures were loaded with: rebuilds the cache against a new
     * directory and reloads resources so every atlas is compressed again. Both loaders call it
     * (NeoForge from its config reload event, Fabric from the settings screen).
     */
    public static void applySettingsChange(Config.Loaded previous, Config.Loaded current) {
        if (current.equals(previous)) {
            return;
        }

        if (current.changed(previous, Config.CACHE_DIRECTORY)) {
            AtlasChains.invalidateCache();
            Health.retry(Module.CACHE);
        }

        LOGGER.info("Tessera settings changed in a way that affects the textures ({}); reloading resources to apply.",
                current.changes(previous));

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
    /** The settings the textures were last loaded with, to tell whether a change of the file needs a reload. Any thread. */
    private volatile Config.Loaded lastAppliedSettings;

    //? if >=1.20.5 {
    public Tessera(IEventBus modEventBus, ModContainer modContainer) {
    //?} else
    /*Tessera(IEventBus modEventBus) {*/
        if (RequiredMods.offerMissing()) {
            return;
        }

        //? if >=1.20.5 {
        modContainer.registerConfig(ModConfig.Type.CLIENT, Config.SPEC);
        modContainer.registerExtensionPoint(IConfigScreenFactory.class, (container, parent) -> new TesseraConfigScreen(parent));
        //?} else {
        /*ModLoadingContext.get().registerConfig(ModConfig.Type.CLIENT, Config.SPEC);
        ModLoadingContext.get().registerExtensionPoint(ConfigScreenFactory.class,
                () -> new ConfigScreenFactory((game, parent) -> new TesseraConfigScreen(parent)));
        *///?}

        init();

        modEventBus.addListener(this::onConfigLoading);

        modEventBus.addListener(this::onClientSetup);
        modEventBus.addListener(this::onConfigReloading);

        DataGenerators.register(modEventBus);

    }

    private void onClientSetup(FMLClientSetupEvent event) {
        event.enqueueWork(Tessera::warmUpGl);
    }

    private void onConfigLoading(ModConfigEvent.Loading event) {
        if (event.getConfig().getSpec() == Config.SPEC) {
            this.lastAppliedSettings = Config.Loaded.capture();
            if (Config.usedEarly() != null) {
                applySettingsChange(Config.usedEarly(), this.lastAppliedSettings);
            }
        }
    }

    /** Whenever {@link Config#SPEC}'s file changes on disk, also because of the settings screen. */
    private void onConfigReloading(ModConfigEvent.Reloading event) {
        if (event.getConfig().getSpec() != Config.SPEC) {
            return;
        }

        Config.Loaded previous = this.lastAppliedSettings;
        if (previous == null) {
            return; // the loader has just written the file, and tells of it before of having loaded it
        }
        Config.Loaded current = Config.Loaded.capture();
        this.lastAppliedSettings = current;

        applySettingsChange(previous, current);
    }
    //?}
}
