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
        addConfigCategory("compression", "Compression", "Which textures are compressed, and how well.", "Compression Settings");
        addConfigCategory("memory", "Memory", "Memory the game holds without using it.", "Memory Settings");
        addConfigCategory("animations", "Animations", "How animated textures move once they are compressed, and the memory it takes.", "Animation Settings");
        addConfigCategory("vramBudget", "VRAM Budget", "How much VRAM Tessera may use for compressed atlases and the animation frame bank.", "VRAM Budget Settings");
        add("tessera.configuration.gpu", "GPU and VRAM");
        add("tessera.configuration.gpu.tooltip", "Encoding on the GPU, and how much of its memory Tessera may use.");
        addConfigCategory("cache", "Cache", "Configure disk cache location for compiled BC7 texture blocks.", "Cache Settings");
        addConfigCategory("debug", "Debug", "Configure debug overlay display and extended information on the F3 screen.", "Debug Settings");

        // Compression Options
        addConfigOption("compressionQuality", "Compression Quality Preset",
                "BC7 quality preset (0: Fastest to 8: Highest Fidelity). Higher presets only slow down the first launch: the result is kept in the disk cache. 8 takes several times as long as the default for a small gain.");
        addConfigOption("disableNativeCompression", "Disable Native Compression",
                "Forces vanilla RGBA atlas behavior even if BC7 native compression is supported.");

        addConfigOption("compressAnimatedAtlases", "Compress Animated Atlases",
                "Also compress atlases with animated textures, such as the block atlas: each frame is encoded once. Off keeps them RGBA8888. Ignored while Kerria is installed.");

        addConfigOption("everythingOnGpu", "Everything on the GPU (Very Experimental)",
                "VERY EXPERIMENTAL. The GPU does all of Tessera's work: it encodes every texture where the game has put it, checks the result, and encodes and blends the frames of animated ones. The CPU encodes nothing, and the disk cache is not used: textures are encoded again each time they load. It needs no compute shaders, so any GPU the game runs on should do. While textures load, a weak GPU may drop frames. If anything goes wrong, the CPU takes over until the game is restarted.");
        addConfigOption("gpuCompression", "GPU Compression (Experimental)",
                "EXPERIMENTAL: encodes BC7 on the GPU instead of the CPU. Needs OpenGL 4.3 (not available on macOS). It may look worse, stutter or crash on some drivers; Tessera checks it at startup and stays on the CPU if the check fails. It also keeps animation frames in VRAM (up to 64 MB per atlas, or twice the animation memory if that is more) and copies them on the GPU instead of uploading them every tick. F3 shows which one is in use.");

        addConfigOption("compressGuiAtlas", "Compress GUI Atlas (Experimental)",
                "EXPERIMENTAL: also compresses the GUI atlas (icons, hotbar, crosshair), about 1 MB in vanilla and much more with large resource packs. Transparent texels are written to decode as exactly zero so the crosshair stays clean; a few edges of icons may lose some colour detail. BC formats only.");

        addConfigOption("highQualityOpaqueAtlases", "High Quality Opaque Atlases",
                "Stores atlases without partial transparency (paintings, for example) in the larger format: closer colours for twice their video memory, still a quarter of vanilla's.");

        addConfigOption("compressLooseTextures", "Compress Entity Textures (Experimental)",
                "EXPERIMENTAL: also compresses the textures of entities and the title screen's panorama, from 128x128 up, a few seconds after they load. They take a quarter of their video memory: 18 MB less in vanilla, hundreds with a high-resolution pack. Textures a mod writes to are left alone, and so is any that would not look the same.");

        // Memory Options
        addConfigOption("releaseSpriteMipmaps", "Free Sprite Mipmaps",
                "Frees the mip levels the game keeps in RAM for every sprite after uploading its atlas: 2.5 MB in vanilla, 23 MB with a 128x pack of the blocks. Animated sprites keep theirs, unless the shaders play them.");
        addConfigOption("releaseSpriteImages", "Free Sprite Images",
                "Frees the sprites' full-size images too, but for those of items: 9 MB more in vanilla, 70 MB with a 128x pack. Some mods read them after loading, and crash or misbehave without them. Try it with yours.");
        addConfigOption("trimAtlases", "Trim Atlases (Experimental)",
                "EXPERIMENTAL: cuts the empty part off atlases. The game only doubles their size, so up to half of one can be empty: with a 128x pack this saves half of the block atlas's video memory. A mod or shader pack may not expect an atlas whose size is no power of two.");

        // Animation Options
        addConfigOption("animationsInShader", "Shader Animations (Very Experimental)",
                "VERY EXPERIMENTAL: the shaders that draw the blocks play their animations, as Godot, Unreal and Unity play flipbooks. Every frame waits in video memory, compressed, and each tick only says which one to show: nothing is uploaded or copied. Off while a shader pack is in use. A mod that draws blocks with shaders of its own shows them without movement. Restart the game after changing it.");
        addConfigOption("animationMemoryMb", "Animation Memory",
                "Memory the blended steps of an atlas's animated textures may take. Vanilla's textures keep every step at any value. High-resolution packs blend in fewer steps to stay within it: a 128x pack needs about 100 to keep them all. More takes that much more RAM and a longer first launch.");
        addConfigOption("animationFramesInVram", "Animation Frames in VRAM (Experimental)",
                "EXPERIMENTAL: keeps animation frames in video memory and copies them on the GPU instead of uploading them every tick. Needs OpenGL 4.3 (not available on macOS) and up to 64 MB of VRAM per atlas, or twice the animation memory if that is more. Whether it is faster depends on the driver.");

        // VRAM Budget Options
        addConfigOption("vramBudgetTargetMb", "VRAM Budget",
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

        // Settings screen: status, presets and why an option is locked
        add("tessera.configuration.saved", "Textures take %s MB instead of %s MB (%s%% less)");
        add("tessera.configuration.savedNothing", "No textures are compressed right now");
        add("tessera.configuration.reloads", "Textures reload when you press Done");
        add("tessera.configuration.needsRestart", "Restart the game to apply every change");
        add("tessera.configuration.preset", "Preset");
        add("tessera.configuration.preset.default", "Balanced");
        add("tessera.configuration.preset.default.tooltip", "The defaults: stable, with the best balance. Click for the next preset. Presets change nothing until you press Done.");
        add("tessera.configuration.preset.quality", "Best Looks");
        add("tessera.configuration.preset.quality.tooltip", "The slowest and best encoding, larger formats for paintings and the like, and smoother animations in high-resolution packs. The first start with a set of textures takes longer, and some atlases take twice their video memory.");
        add("tessera.configuration.preset.gpu", "All GPU (Very Experimental)");
        add("tessera.configuration.preset.gpu.tooltip", "The GPU encodes everything, entity textures too, and the shaders play the animations: the least work for the CPU there is. Needs a restart.");
        add("tessera.configuration.preset.memory", "Least Memory (Experimental)");
        add("tessera.configuration.preset.memory.tooltip", "Also compresses entity textures and the GUI, and trims atlases. Another mod may not expect it. It leaves out Free Sprite Images, which is more likely to upset one.");
        add("tessera.configuration.preset.custom", "Custom");
        add("tessera.configuration.preset.custom.tooltip", "Your own mix. Click to go to Balanced.");
        add("tessera.configuration.compression.on", "Compression");
        add("tessera.configuration.compression.on.tooltip", "Compresses textures so that they take a quarter of their video memory or less. Off leaves everything as the game has it.");
        add("tessera.configuration.openCache", "Open Folder");
        add("tessera.configuration.openCache.tooltip", "Shows the cache folder in your file manager.");
        add("tessera.configuration.clearCache", "Clear Cache (%s MB)");
        add("tessera.configuration.clearCache.tooltip", "Deletes the compressed textures kept on disk. They are made again the next time textures load, which then takes longer. Applies at once.");
        add("tessera.configuration.locked.otherMod", "%s already takes care of animated textures, so these options are off and locked.");
        add("tessera.configuration.note.needsCompression", "Needs Compression on.");
        add("tessera.configuration.note.notWithShader", "Not used while the shader plays the animations.");
        add("tessera.configuration.note.needsAnimated", "Needs animated atlases to be compressed.");
        add("tessera.configuration.note.notPossibleHere", "Not possible on this system or in this version of Minecraft.");
        add("tessera.configuration.note.includedInGpu", "Everything on the GPU does this already.");
        add("tessera.configuration.note.gpuFailed", "This GPU could not do it, and the CPU took over. Restart the game to try again; the log says what happened.");
        add("tessera.configuration.note.onWithGpu", "Always on while the GPU encodes.");
        add("tessera.configuration.note.includedInImages", "Included in Free Sprite Images.");
        add("tessera.configuration.note.quality.fastest", "(fastest)");
        add("tessera.configuration.note.quality.default", "(default)");
        add("tessera.configuration.note.quality.best", "(best)");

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
