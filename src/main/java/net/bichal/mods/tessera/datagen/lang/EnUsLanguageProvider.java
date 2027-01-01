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
        addCategory("compression", "Compression", "Which textures are compressed, and how well.", "Compression Settings");
        addCategory("memory", "Memory", "Memory the game holds without using it.", "Memory Settings");
        addCategory("animations", "Animations", "How animated textures move once they are compressed, and the memory it takes.", "Animation Settings");
        addCategory("mipmaps", "Mipmaps", "The smaller versions of textures that are drawn from afar.", "Mipmap Settings");
        addCategory("filtering", "Texture Filtering", "How the shaders read the textures of blocks, and of mobs with their mipmaps.", "Texture Filtering Settings");
        add("tessera.configuration.quality", "Mipmaps");
        add("tessera.configuration.quality.tooltip", "The smaller versions of textures that are drawn from afar.");
        add("tessera.configuration.cacheAndDebug", "Cache and F3");
        add("tessera.configuration.cacheAndDebug.tooltip", "Where compressed textures are kept on disk, and what the F3 screen shows.");
        addCategory("surfaces", "Block Surfaces", "Depth, variety and soft borders for the textures of blocks.", "Block Surface Settings");
        addCategory("world", "World Drawing", "How the sections of the world are drawn.", "World Drawing Settings");
        addCategory("vramBudget", "VRAM Budget", "How much VRAM Tessera may use for compressed atlases and the animation frame bank.", "VRAM Budget Settings");
        add("tessera.configuration.gpu", "Performance and VRAM");
        add("tessera.configuration.gpu.tooltip", "How the world is drawn, encoding on the GPU, and how much of its memory Tessera may use.");
        addCategory("cache", "Cache", "Configure disk cache location for compiled BC7 texture blocks.", "Cache Settings");
        addCategory("debug", "Debug", "Configure debug overlay display and extended information on the F3 screen.", "Debug Settings");

        // Groups of options in Sodium's video settings
        add("tessera.configuration.ownScreen", "Presets and More");
        add("tessera.configuration.ownScreen.tooltip", "Presets, cache folder, reported problems and credits.");
        add("tessera.configuration.section", "Section");
        add("tessera.configuration.open", "Open...");
        add("tessera.configuration.group.general", "General");
        add("tessera.configuration.group.atlases", "Atlases");
        add("tessera.configuration.group.otherTextures", "Entities and Other Textures");
        add("tessera.configuration.group.playback", "How They Are Played");
        add("tessera.configuration.group.frames", "Frames");
        add("tessera.configuration.group.mipmapFilter", "Making the Mipmaps");
        add("tessera.configuration.group.mipmappedTextures", "Textures That Have Them");
        add("tessera.configuration.group.sampling", "Sampling");
        add("tessera.configuration.group.inspection", "Inspection");
        add("tessera.configuration.group.relief", "Relief");
        add("tessera.configuration.group.ground", "Variety and Borders");
        add("tessera.configuration.group.videoMemory", "Video Memory");
        add("tessera.configuration.group.systemMemory", "System Memory");
        add("tessera.configuration.group.frameRate", "Frame Rate");
        add("tessera.configuration.group.gpuWork", "Work Done by the GPU");
        add("tessera.configuration.group.budget", "VRAM Budget");
        add("tessera.configuration.group.diskCache", "Disk Cache");
        add("tessera.configuration.group.debugScreen", "F3 Screen");

        // Compression Options
        addConfigOption("compressionQuality", "Compression Quality Preset",
                "BC7 quality preset (0: Fastest to 8: Highest Fidelity). Higher presets only slow down the first launch: the result is kept in the disk cache. 8 takes several times as long as the default for a small gain.");
        addConfigOption("disableNativeCompression", "Disable Native Compression",
                "Forces vanilla RGBA atlas behavior even if BC7 native compression is supported.");

        addConfigOption("compressAnimatedAtlases", "Compress Animated Atlases",
                "Also compress atlases with animated textures, such as the block atlas: each frame is encoded once. Off keeps them RGBA8888. Ignored while Kerria is installed.");

        addConfigOption("everythingOnGpu", "Everything on the GPU (Very Experimental)",
                "VERY EXPERIMENTAL. The GPU does all of Tessera's work: it encodes every texture where the game has put it, checks the result, and encodes and blends the frames of animated ones. The CPU encodes nothing. The disk cache keeps the atlases for the next start. It needs no compute shaders, so any GPU the game runs on should do. While textures load, a weak GPU may drop frames. If anything goes wrong, the CPU takes over until the game is restarted.");
        addConfigOption("gpuCompression", "GPU Compression (Experimental)",
                "EXPERIMENTAL: encodes BC7 on the GPU instead of the CPU. Needs OpenGL 4.3 (not available on macOS). It may look worse, stutter or crash on some drivers; Tessera checks it at startup and stays on the CPU if the check fails. It also keeps animation frames in VRAM (up to 64 MB per atlas, or twice the animation memory if that is more) and copies them on the GPU instead of uploading them every tick. F3 shows which one is in use.");

        addConfigOption("compressGuiAtlas", "Compress GUI Atlas (Experimental)",
                "EXPERIMENTAL: also compresses the GUI atlas (icons, hotbar, crosshair), about 1 MB in vanilla and much more with large resource packs. Transparent texels are written to decode as exactly zero so the crosshair stays clean; a few edges of icons may lose some colour detail. BC formats only.");

        addConfigOption("highQualityOpaqueAtlases", "High Quality Opaque Atlases",
                "Stores atlases without partial transparency (paintings, for example) in the larger format: closer colours for twice their video memory, still a quarter of vanilla's.");

        addConfigOption("arrangeAtlases", "Group Similar Textures",
                "Places textures of similar colours next to each other in their atlas. From afar up to sixteen of them share a compressed block, which cannot hold sixteen unrelated colours: bricks looked blue and planks green. It costs nothing.");

        addConfigOption("compressLooseTextures", "Compress Entity Textures (Experimental)",
                "EXPERIMENTAL: also compresses the textures of entities and the title screen's panorama, from 128x128 up, a few seconds after they load. They take a quarter of their video memory: 18 MB less in vanilla, hundreds with a high-resolution pack. Textures a mod writes to are left alone, and so is any that would not look the same.");

        // Memory Options
        addConfigOption("releaseSpriteMipmaps", "Free Sprite Mipmaps",
                "Frees the mip levels the game keeps in RAM for every sprite after uploading its atlas: 2.5 MB in vanilla, 23 MB with a 128x pack of the blocks. Animated sprites keep theirs, unless the shaders play them.");
        addConfigOption("releaseSpriteImages", "Free Sprite Images",
                "Frees the sprites' full-size images too, but for those of items: 9 MB more in vanilla, 70 MB with a 128x pack. Some mods read them after loading, and crash or misbehave without them. Try it with yours.");
        addConfigOption("deduplicateSprites", "Deduplicate Sprites",
                "Share atlas space for identical static sprites.");
        addConfigOption("pagedAtlas", "Paged Atlas (Experimental)",
                "VERY EXPERIMENTAL: for packs whose block textures do not fit in the largest texture the GPU takes. Keeps them at full size in the layers of a compressed array instead of shrinking them. Does not go with texture filtering, shader animations, mip streaming, entity mipmaps or surface effects. A mod that reads the block atlas itself will not find the textures.");
        addConfigOption("trimAtlases", "Trim Atlases (Experimental)",
                "EXPERIMENTAL: cuts the empty part off atlases. The game only doubles their size, so up to half of one can be empty: with a 128x pack this saves half of the block atlas's video memory. A mod or shader pack may not expect an atlas whose size is no power of two.");

        // Animation Options
        addConfigOption("splitAnimations", "Split Animations (Experimental)",
                "EXPERIMENTAL: splits the block atlas in two. What does not move is compressed on its own and never written to again. What moves is in a small texture beside it, uncompressed, with only the frame shown now. No frame is encoded or kept anywhere: the least video memory, the fastest first launch, and nothing for slow drivers, such as those of Intel's integrated graphics, to wait for. Off while a shader pack is in use. A mod that draws blocks with shaders of its own shows them without movement. Restart the game after changing it.");
        addConfigOption("animationsInShader", "Shader Animations (Very Experimental)",
                "VERY EXPERIMENTAL: the shaders that draw the blocks play their animations, as Godot, Unreal and Unity play flipbooks. Every frame waits in video memory, compressed, and each tick only says which one to show: nothing is uploaded or copied. Off while a shader pack is in use. A mod that draws blocks with shaders of its own shows them without movement. Restart the game after changing it.");
        addConfigOption("animationMemoryMb", "Animation Memory",
                "Memory the blended steps of an atlas's animated textures may take. Vanilla's textures keep every step at any value. High-resolution packs blend in fewer steps to stay within it: a 128x pack needs about 100 to keep them all. More takes that much more RAM and a longer first launch.");
        addConfigOption("animationFramesInVram", "Animation Frames in VRAM",
                "Keeps animation frames in video memory and copies them on the GPU instead of uploading them every tick. Without OpenGL 4.3, as on macOS, they are uploaded through a buffer instead. Takes up to 64 MB of VRAM per atlas, or twice the animation memory if that is more. Whether it is faster depends on the driver. On Intel's integrated graphics the blocks are compressed only with this, with Split Animations, or with the shaders playing the animations.");

        // Mipmap and Filtering Options
        addConfigOption("mipmapFilter", "Mipmap Filter",
                "How the smaller versions of a texture, drawn from afar, are made. It costs nothing while playing.");
        add("tessera.configuration.mipmapFilter.game", "Minecraft's");
        add("tessera.configuration.mipmapFilter.game.tooltip", "Minecraft's: as this version of the game does it.");
        add("tessera.configuration.mipmapFilter.box", "Box");
        add("tessera.configuration.mipmapFilter.box.tooltip", "Box: the mean of each 2x2 texels, but in linear light and without invisible texels, so colours keep their brightness.");
        add("tessera.configuration.mipmapFilter.mitchell", "Mitchell");
        add("tessera.configuration.mipmapFilter.mitchell.tooltip", "Mitchell: soft and calm, with next to no halos.");
        add("tessera.configuration.mipmapFilter.kaiser", "Kaiser");
        add("tessera.configuration.mipmapFilter.kaiser.tooltip", "Kaiser: keeps more detail. What game engines offer as their sharp one.");
        add("tessera.configuration.mipmapFilter.lanczos", "Lanczos");
        add("tessera.configuration.mipmapFilter.lanczos.tooltip", "Lanczos: the sharpest, with faint halos.");
        addConfigOption("mipmapSharpness", "Mipmap Sharpness",
                "Sharpens the smaller versions of textures. Too much makes them flicker from afar.");
        addConfigOption("preserveCutoutCoverage", "Keep Foliage Density",
                "Keeps as much of leaves, grass and other cutout textures drawn from afar as from close by, so that they neither thin out nor fill up.");
        addConfigOption("maxTextureResolution", "Maximum Texture Size",
                "Halves the textures of blocks and items larger than this as they load. A 512x pack at 128 takes a sixteenth of its memory, on the GPU and off it, and loads that much faster.");
        addConfigOption("textureFiltering", "Texture Filtering (Experimental)",
                "EXPERIMENTAL: how blocks read their textures. Nothing bleeds in from the texture next to it. Best with a mipmap filter other than Minecraft's. Off while a shader pack is in use.");
        add("tessera.configuration.textureFiltering.game", "Minecraft's");
        add("tessera.configuration.textureFiltering.game.tooltip", "Minecraft's: the nearest texel. From 1.21.11 on, the game has an option of its own.");
        add("tessera.configuration.textureFiltering.smooth", "Smooth Pixels");
        add("tessera.configuration.textureFiltering.smooth.tooltip", "Smooth Pixels: as sharp as Minecraft's, without the jagged and crawling edges between texels. It costs next to nothing.");
        add("tessera.configuration.textureFiltering.rgss", "RGSS");
        add("tessera.configuration.textureFiltering.rgss.tooltip", "RGSS: four samples per pixel, for the least shimmer.");
        add("tessera.configuration.textureFiltering.bilinear", "Bilinear");
        add("tessera.configuration.textureFiltering.bilinear.tooltip", "Bilinear: blurred texels, as most 3D games have them. For high-resolution packs.");
        add("tessera.configuration.textureFiltering.bicubic", "Bicubic");
        add("tessera.configuration.textureFiltering.bicubic.tooltip", "Bicubic: like bilinear, but rounder and sharper. The slowest up close.");
        addConfigOption("anisotropicFiltering", "Anisotropic Filtering (Experimental)",
                "EXPERIMENTAL: keeps floors and walls that lead away from you sharp. Only what is seen at a slant costs more, up to this many samples per pixel. Off while a shader pack is in use.");
        addConfigOption("mipmapBias", "Mipmap Bias (Experimental)",
                "EXPERIMENTAL: tenths of a mipmap level. Below 0, textures are sharper from afar and shimmer more; above, the opposite. Off while a shader pack is in use.");
        addConfigOption("smoothAnimations", "Smooth Animations (Experimental)",
                "EXPERIMENTAL: with Split Animations or Shader Animations, blends the frames of every animation into each other, not only of those that ask for it: water and lava flow instead of ticking. It costs one more sample per animated pixel, and no memory.");

        addConfigOption("evenTextureSizes", "Keep Mipmaps With Odd Textures",
                "The game gives an atlas no more mipmaps than its worst texture allows: a single one of 17x17, from any mod, leaves every block without any, and everything far away flickers. This enlarges such textures by a whole factor, which looks the same.");
        addConfigOption("fitToBudget", "Fit Textures to the Budget",
                "Makes the largest textures of blocks and items smaller until their atlas fits the VRAM budget, as game engines do. An atlas too large for the GPU, which would crash the game, is always made to fit.");
        addConfigOption("asyncUpload", "Upload in the Background",
                "Compressed atlases reach the GPU through a buffer that a background thread writes, instead of the game waiting while all of one is copied. Takes the size of the atlas in memory once more for some frames.");
        addConfigOption("surfaceRelief", "Texture Relief (Experimental)",
                "EXPERIMENTAL: Gives the textures of blocks depth: their dark texels lie lower than the light ones, by up to this many 32nds of a block, as the parallax occlusion mapping of game engines, but texel by texel, and up to the outline of the block. 0 leaves them flat. CAN BE VERY INACCURATE: the depth is guessed from how light each texel is, so a dark spot becomes a hole and a pale one a bump, whether they are or not. A resource pack may say how each texture is to be taken. Costs the graphics card some up close.");
        addConfigOption("reliefOutlines", "Relief Outlines (Experimental)",
                "EXPERIMENTAL: Texture Relief also shapes the outline of a block, where its edges and corners are seen against the sky or whatever is behind them. Without it they are straight and flat, and the graphics card has less to do.");
        addConfigOption("variedTextures", "Varied Textures (Experimental)",
                "EXPERIMENTAL: Makes gravel, cobblestone, stone, dirt, sand and others that repeat look a little different on every block, as game engines break up the pattern. Nothing is turned: patches of the texture show it shifted, cut out where the joint is seen the least, and those the game itself turns, with a cut at every edge, fit together too. IF A RESOURCE PACK SHOWS CUTS OR ODD JOINTS WITH IT, TURN IT OFF.");
        addConfigOption("groundTransitions", "Ground Transitions (Experimental)",
                "EXPERIMENTAL: Grass, dirt, sand, stone and other ground run into each other over the edge of the block, the higher texels first, as the layers of an engine's terrain, instead of stopping at a straight line. Within 54 blocks.");
        addConfigOption("fasterFrames", "Faster Frames",
                "Reduces the per-frame work of binding shader textures and drawing text and the debug screen. Everything looks the same.");
        addConfigOption("fasterWorld", "Faster World Drawing",
                "Draws the world with less work for the processor, which is what limits the frame rate wherever the graphics card is not: its sections share what the game sets up again for each one, and those with nothing in them are skipped. The world looks the same. A mod that draws the world itself, such as Sodium, leaves it nothing to do.");
        addConfigOption("fasterEntities", "Faster Entities",
                "Draws mobs, chests, signs, dropped items and particles with less work for the processor: with one draw call for all that have the same texture instead of several for each, and their vertices written in one step. They look the same.");
        addConfigOption("textureView", "Texture View (Experimental)",
                "EXPERIMENTAL: what the shaders do with the textures of blocks, as the view modes of game engines.");
        add("tessera.configuration.textureView.off", "Off");
        add("tessera.configuration.textureView.off.tooltip", "Off: blocks look as they should.");
        add("tessera.configuration.textureView.mipmaps", "Mipmaps");
        add("tessera.configuration.textureView.mipmaps.tooltip", "Mipmaps: colours each pixel by the mipmap level it is read from. As it is for the full texture, then green, yellow, orange and red.");
        add("tessera.configuration.textureView.samples", "Samples");
        add("tessera.configuration.textureView.samples.tooltip", "Samples: colours each pixel by how many samples anisotropic filtering takes for it, from blue for 2 to red for 16.");

        addConfigOption("entityMipmaps", "Mipmaps for Mobs (Experimental)",
                "EXPERIMENTAL: gives the textures of mobs, armor and other entities mipmaps, which the game does not, and filters them as Texture Filtering and Anisotropic Filtering say. They no longer flicker from afar. Off while a shader pack is in use.");
        addConfigOption("mipStreaming", "Mipmap Streaming (Experimental)",
                "EXPERIMENTAL: keeps the full detail of block textures in video memory only while they are near, as game engines do, and reads it from a file as you come closer. For packs of 256x and up; smaller ones are left alone. Animated textures keep less detail. Needs mipmaps. Off while a shader pack is in use.");
        addConfigOption("streamingPoolMb", "Streaming Pool",
                "Video memory for the detail of what is near. If the detail of everything around you does not fit, some of it stays blurred.");
        add("tessera.configuration.textureView.streaming", "Streaming");
        add("tessera.configuration.textureView.streaming.tooltip", "Streaming: where a pixel needs more detail than the atlas has, green when Mipmap Streaming has it, red until it arrives.");
        add("tessera.configuration.note.notOnGpu", "With Everything on the GPU it needs Tessera's native library, which is missing.");
        add("tessera.configuration.note.needsRelief", "Texture Relief is off.");
        add("tessera.configuration.note.needsStreaming", "Mipmap Streaming is off.");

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
                "Displays the expanded breakdown by atlas on the F3 Debug Screen.");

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
        add("tessera.configuration.preset.quality.tooltip", "The slowest and best encoding, larger formats for paintings and the like, smoother animations in high-resolution packs, sharper mipmaps and filtered textures. The first start with a set of textures takes longer, and some atlases take twice their video memory.");
        add("tessera.configuration.preset.gpu", "All GPU (Very Experimental)");
        add("tessera.configuration.preset.gpu.tooltip", "The GPU encodes everything, entity textures too, and the shaders play the animations: the least work for the CPU there is. Needs a restart.");
        add("tessera.configuration.preset.memory", "Least Memory (Experimental)");
        add("tessera.configuration.preset.memory.tooltip", "Also compresses entity textures and the GUI, trims atlases, and keeps the detail of high-resolution packs only for what is near. Another mod may not expect it. It leaves out Free Sprite Images, which is more likely to upset one.");
        add("tessera.configuration.preset.custom", "Custom");
        add("tessera.configuration.preset.custom.tooltip", "Your own mix. Click to go to Balanced.");
        add("tessera.configuration.compression.on", "Compression");
        add("tessera.configuration.compression.on.tooltip", "Compresses textures so that they take a quarter of their video memory or less. Off leaves everything as the game has it.");
        add("tessera.configuration.openCache", "Open Folder");
        add("tessera.configuration.openCache.tooltip", "Shows the cache folder in your file manager.");
        add("tessera.configuration.clearCache", "Clear Cache (%s MB)");
        add("tessera.configuration.clearCache.tooltip", "Deletes the compressed textures kept on disk. They are made again the next time textures load, which then takes longer. Applies at once.");
        add("tessera.configuration.locked.worldMod", "%s already draws the world its own way, faster still.");
        add("tessera.configuration.locked.shaderMod", "%s draws the blocks with shaders that Tessera cannot change.");
        add("tessera.configuration.note.needsNativeOrGpu", "Needs Tessera's native library, which is missing, or Everything on the GPU.");
        add("tessera.configuration.locked.otherMod", "%s already takes care of animated textures, so these options are off and locked.");
        add("tessera.configuration.version.incompatible", "Incompatible with Minecraft %s");
        add("tessera.configuration.version.compatible", "Compatible: %s");
        add("tessera.configuration.version.excluded", "Excluded: %s");
        add("tessera.configuration.about", "Links and Credits");
        add("tessera.configuration.about.tooltip", "Tessera's pages, and whose software is in it.");
        add("tessera.configuration.about.source", "Source Code");
        add("tessera.configuration.about.issues", "Report a Bug");
        add("tessera.configuration.about.wiki", "Wiki");
        add("tessera.configuration.about.changelog", "What's New");
        add("tessera.configuration.about.modrinth", "Modrinth");
        add("tessera.configuration.about.curseforge", "CurseForge");
        add("tessera.configuration.about.read", "Read %s here");
        add("tessera.configuration.about.website", "Website");
        add("tessera.configuration.about.author", "Author: %s");
        add("tessera.configuration.about.contributors", "Contributors: %s");
        add("tessera.configuration.about.credits", "Made with the work of:");
        add("tessera.configuration.about.license", "Tessera's License");
        add("tessera.configuration.about.license.tooltip", "What you may do with Tessera.");
        add("tessera.configuration.problems", "%s parts failed and are off: how to fix it");
        add("tessera.configuration.problems.tooltip", "What failed, and what you can do about it.");
        add("tessera.configuration.problems.title", "Parts that failed");
        add("tessera.configuration.problems.how", "Tessera turned these off so that the game goes on without them. There are two ways to fix it:\n1. Try Again turns one on. If it fails again, it goes off again.\n2. Report copies the details and opens the bug page: paste them there.");
        add("tessera.configuration.problems.none", "Everything works again.");
        add("tessera.configuration.problems.retry", "Try Again");
        add("tessera.configuration.problems.retry.tooltip", "Turns it on and loads the textures again.");
        add("tessera.configuration.problems.report", "Report");
        add("tessera.configuration.problems.report.tooltip", "Copies the details and opens a new issue on GitHub in your browser. Paste them there with Ctrl+V. Nothing is sent until you send it.");
        add("tessera.configuration.problems.logs", "Open Logs");
        add("tessera.configuration.problems.logs.tooltip", "Shows the folder with latest.log, which helps to find out what happened.");
        add("tessera.configuration.problems.crash", "Crashed the game last time");
        add("tessera.configuration.problems.crashed", "The game crashed in it the last time (%s)");
        add("tessera.configuration.failed", "Turned off because it failed: %s");
        add("tessera.configuration.failed.fix", "\"Parts that failed\", on the first screen, says how to fix it.");
        add("tessera.configuration.module.compression", "Compression");
        add("tessera.configuration.module.animations", "Animated textures");
        add("tessera.configuration.module.gpu", "Work on the GPU");
        add("tessera.configuration.module.layout", "Atlas layout");
        add("tessera.configuration.module.pages", "Paged atlas");
        add("tessera.configuration.module.sizes", "Texture sizes");
        add("tessera.configuration.module.mipmaps", "Mipmaps");
        add("tessera.configuration.module.shaders", "Shaders and filtering");
        add("tessera.configuration.module.streaming", "Mipmap streaming");
        add("tessera.configuration.module.entities", "Entity mipmaps");
        add("tessera.configuration.module.loose_textures", "Entity textures");
        add("tessera.configuration.module.memory", "Freeing memory");
        add("tessera.configuration.module.cache", "Disk cache");
        add("tessera.configuration.module.vram", "Video memory budget");
        add("tessera.configuration.module.frames", "Frame rendering");
        add("tessera.configuration.module.world", "World drawing");
        add("tessera.configuration.module.faster_entities", "Drawing of entities");
        add("tessera.configuration.module.debug", "Debug information");
        add("tessera.configuration.note.needsCompression", "Needs Compression on.");
        add("tessera.configuration.note.notWithShader", "Not used while the shader plays the animations.");
        add("tessera.configuration.note.needsAnimated", "Needs animated atlases to be compressed.");
        add("tessera.configuration.note.notPossibleHere", "Not possible on this system or in this version of Minecraft.");
        add("tessera.configuration.note.includedInGpu", "Everything on the GPU does this already.");
        add("tessera.configuration.note.onWithGpu", "Always on while the GPU encodes.");
        add("tessera.configuration.note.includedInImages", "Included in Free Sprite Images.");
        add("tessera.configuration.note.needsShaderAnimations", "Needs Split Animations or Shader Animations on.");
        add("tessera.configuration.note.notWhilePaged", "Not while the block atlas is paged.");
        add("tessera.configuration.note.notWithPages", "Not with the shader effects or mip streaming that are on.");
        add("tessera.configuration.note.notWithSplit", "Split Animations plays them already.");
        add("tessera.configuration.note.needsMipmapFilter", "Needs a mipmap filter other than Minecraft's.");
        add("tessera.configuration.note.notWithShaderPack", "A shader pack is in use: it reads the textures its own way.");
        add("tessera.configuration.note.noLimit", "(no limit)");
        add("tessera.configuration.note.off", "(off)");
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
