//? if neoforge {
package net.bichal.mods.tessera.datagen.lang;

import net.minecraft.data.PackOutput;

public class EnUsLanguageProvider extends LanguageProvider {

    public EnUsLanguageProvider(PackOutput output) {
        super(output, "en_us");
    }

    @Override
    protected void addTranslations() {
        // Mod & Config Title
        add("modmenu.name.tessera", "Tessera");
        add("modmenu.description.tessera", "Native BC7 GPU texture compression and VRAM optimization engine.");

        // Config screen titles required by NeoForge
        add("tessera.configuration.title", "Tessera Settings");
        add("tessera.configuration.section.tessera.client.toml", "Tessera Client Config");
        add("tessera.configuration.section.tessera.client.toml.title", "Tessera Client Configuration");

        // Categories (Title, Tooltip and Submenu buttons)
        addConfigCategory("compression", "Compression", "Configure BC7 native compression behavior and animation freezing.", "Compression Settings");
        addConfigCategory("animations", "Animations", "How much memory animated textures may use, and where their frames are kept.", "Animation Settings");
        addConfigCategory("deduplication", "Deduplication", "Configure perceptual hashing and near-duplicate sprite merging.", "Deduplication Settings");
        addConfigCategory("vramBudget", "VRAM Budget", "How much VRAM Tessera may use for compressed atlases and the animation frame bank.", "VRAM Budget Settings");
        addConfigCategory("cache", "Cache", "Configure disk cache location for compiled BC7 texture blocks.", "Cache Settings");
        addConfigCategory("debug", "Debug", "Configure debug overlay display and extended information on the F3 screen.", "Debug Settings");

        // Compression Options
        addConfigOption("compressionQuality", "Compression Quality Preset",
                "BC7 quality preset (0: Fastest to 8: Highest Fidelity). Higher presets only slow down the first launch: the result is kept in the disk cache. 8 takes several times as long as the default for a small gain.");
        addConfigOption("disableNativeCompression", "Disable Native Compression",
                "Forces vanilla RGBA atlas behavior even if BC7 native compression is supported.");

        addConfigOption("compressAnimatedAtlases", "Compress Animated Atlases",
                "Also compress atlases with animated textures, such as the block atlas: each frame is encoded once. Off keeps them RGBA8888. Ignored while Kerria is installed.");

        addConfigOption("gpuCompression", "GPU Compression (Experimental)",
                "EXPERIMENTAL: encodes BC7 on the GPU instead of the CPU. Needs OpenGL 4.3 (not available on macOS). It may look worse, stutter or crash on some drivers; Tessera checks it at startup and stays on the CPU if the check fails. It also keeps animation frames in VRAM (up to 64 MB per atlas) and copies them on the GPU instead of uploading them every tick. F3 shows which one is in use.");

        addConfigOption("compressGuiAtlas", "Compress GUI Atlas (Experimental)",
                "EXPERIMENTAL: also compresses the GUI atlas (icons, hotbar, crosshair), about 1 MB in vanilla and much more with large resource packs. Transparent texels are written to decode as exactly zero so the crosshair stays clean; a few edges of icons may lose some colour detail. BC formats only.");

        addConfigOption("highQualityOpaqueAtlases", "High Quality Opaque Atlases",
                "Stores atlases without partial transparency (paintings, for example) in the larger format: closer colours for twice their video memory, still a quarter of vanilla's.");

        // Animation Options
        addConfigOption("animationMemoryMb", "Animation Memory (MB)",
                "Memory the blended steps of an atlas's animated textures may take. Vanilla's textures keep every step at any value. High-resolution packs blend in fewer steps to stay within it: a 128x pack needs about 100 to keep them all. More takes that much more RAM and a longer first launch.");
        addConfigOption("animationFramesInVram", "Animation Frames in VRAM (Experimental)",
                "EXPERIMENTAL: keeps animation frames in video memory and copies them on the GPU instead of uploading them every tick. Needs OpenGL 4.3 (not available on macOS) and up to 64 MB of VRAM per atlas, or twice the animation memory if that is more. Whether it is faster depends on the driver.");

        // Deduplication Options
        addConfigOption("dedupSimilarityThreshold", "Deduplication Similarity Threshold",
                "Hamming distance (0-64) for 64-bit pHash fingerprints. Lower values are stricter when merging duplicate sprites.");

        // VRAM Budget Options
        addConfigOption("vramBudgetTargetMb", "VRAM Budget (MB)",
                "VRAM Tessera may use for compressed atlases and the animation frame bank. The frame bank only grows within it; an atlas over it is still compressed (vanilla would take more), with a warning in the log. Ignored while Automatic Budget is on and the GPU reports its VRAM.");
        addConfigOption("vramBudgetAuto", "Automatic Budget",
                "Sets the budget from the GPU: three quarters of its dedicated VRAM (NVIDIA) or of the free VRAM at startup (AMD). Where the driver does not say, the VRAM Budget value is used.");

        // Cache Options
        addConfigOption("cacheDirectory", "Cache Directory",
                "Folder name where compiled BC7 texture blocks are stored on disk.");

        // Debug Options
        addConfigOption("showExtendedDebugBreakdown", "Show Extended Atlas Breakdown",
                "Displays the expanded breakdown by atlas and by bucket on the F3 Debug Screen.");

        // Settings screen buttons (Fabric)
        add("tessera.configuration.undo", "Undo changes");
        add("tessera.configuration.reset", "Reset to default");
        add("tessera.configuration.undoAll", "Undo changes");
        add("tessera.configuration.resetAll", "Reset to defaults");

        // Keybinds & Debug Messages
        add("key.categories.tessera", "Tessera");
        add("key.tessera.toggle_extended_debug", "Toggle Advanced Atlas Info");
        add("tessera.debug.advanced_atlas_info", "Advanced atlas info: %s");

        // Debug Overlay
        add("tessera.overlay.vram_saved", "VRAM Saved: %s MB (BC7 Active)");
        // LowerCases for match vanilla
        add("debug.state.hidden", "hidden");
        add("debug.state.shown", "shown");
    }
}
//?}
