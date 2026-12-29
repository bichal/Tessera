# Settings

In the game: Mods, then Tessera, then Config (on Fabric with [Mod Menu](https://modrinth.com/mod/modmenu)). With Sodium (0.5 to 0.9,
with or without Reese's Sodium Options) or Embeddium (0.3 and 1.0), also in its video settings on every supported version: a page for each
section under Tessera in Sodium 0.8+ and Embeddium, or a Tessera tab in Sodium 0.5–0.7, with "Presets and More" for what follows. Tessera's own screen has
presets, shows what the textures take now, and locks what does nothing as things are, saying why. What this version of
Minecraft or Vulkan cannot have is red, and says where it works. So is what has failed: see [When something fails](#when-something-fails). Or in the file,
`config/tessera-client.toml` on NeoForge and `config/tessera.properties` on Fabric (written on first start; restart
after editing it). A value that cannot be counts as the default, and the log says so:

| Option | Default | Effect |
|---|---|---|
| `compressionQuality` | `4` | BC7 quality preset, `0` (fastest) to `8` (best). `0`-`1`: bc7f alone; `2`-`7`: bc7f and an increasingly thorough bc7enc, best per block, and blocks with visibly wrong colours searched again; `8`: every partition too, and each block refined bit by bit. For ASTC it is how thoroughly astc-encoder searches, from its "fastest" (`0`) over "fast" (`4`) and "medium" (`6`) to "exhaustive" (`8`) |
| `disableNativeCompression` | `false` | Turns compression off; atlases stay vanilla |
| `compressAnimatedAtlases` | `true` | Also compresses atlases with animated textures (the block atlas), with every frame encoded once; off keeps them RGBA8888. Ignored while Kerria is installed. On Intel's integrated GPUs with OpenGL, whose driver stalls at each upload of a frame, it does nothing unless the frames are on the GPU already: `splitAnimations`, `animationFramesInVram`, `animationsInShader` or `everythingOnGpu`. |
| `everythingOnGpu` | `false` | **Very experimental.** The GPU does all of the work: see [How it works](How-it-works.md). It encodes every texture where the game has put it, checks the result, and encodes and blends the frames of animated ones; the CPU encodes nothing. The disk cache keeps the atlases it encodes. Needs only what the game itself does (OpenGL 3.2, no compute shaders). If anything goes wrong the CPU takes over until the game is restarted, and F3 and the log say why |
| `gpuCompression` | `false` | **Experimental.** Encodes BC7 on the GPU (OpenGL 4.3, not macOS) once a GPU encoder passes its startup check; otherwise stays on the CPU. F3 shows which one is used. BC7 atlases are encoded on the GPU while the game loads, each result spot-checked on the CPU; animation frames stay on the CPU |
| `highQualityOpaqueAtlases` | `false` | Stores atlases without partial transparency (paintings, for example) as BC7 or ASTC 4x4 instead of BC1 or ASTC 6x6: closer colours for twice their VRAM, still a quarter of vanilla's |
| `arrangeAtlases` | `true` | Places textures of similar colours next to each other in their atlas, so that far away ones keep their colour. See [How it works](How-it-works.md). Off leaves the game's order, by name |
| `compressGuiAtlas` | `false` | **Experimental.** Also compresses the GUI's atlas. Its transparent texels stay exactly empty, as the crosshair needs. Not with ASTC |
| `compressLooseTextures` | `false` | **Experimental.** Also compresses the textures of entities and the title screen's panorama, from 128x128 up, some seconds after they load, to a quarter of their VRAM. Textures a mod writes to are left alone, and so is any that would not look the same (see [How it works](How-it-works.md)). Needs the native library, or `everythingOnGpu` |
| `mipStreaming` | `false` | **Experimental.** Keeps the full detail of block textures in VRAM only while they are near. See [Mipmap streaming](How-it-works.md#mipmap-streaming). For packs of 256x and up: it does nothing when all of the detail would fit in the pool. Needs the native library, mipmaps, the same as `textureFiltering`, and OpenGL: not with Vulkan. With `everythingOnGpu`, the CPU encodes the block atlas while it is streamed, as its detail goes to a file |
| `streamingPoolMb` | `64` | VRAM for the detail of what is near, `8` to `4096` |
| `releaseSpriteMipmaps` | `true` | Frees the mip levels the game keeps in RAM for every sprite after uploading its atlas. Animated sprites keep theirs, unless the shaders play them |
| `releaseSpriteImages` | `false` | Frees the sprites' full-size images too, but for those of items, which item models are made from. Some mods read them after loading, and crash or misbehave without them |
| `trimAtlases` | `false` | **Experimental.** Cuts the empty part off atlases, whose size is then no power of two |
| `animationMemoryMb` | `32` | Memory the blended steps of an atlas's animated textures may take. High-resolution packs blend in fewer steps to stay within it |
| `animationFramesInVram` | `true` | Keeps animation frames in VRAM and copies them on the GPU instead of uploading them every tick (OpenGL 4.3, not macOS). Always on with `gpuCompression`. Lets the block atlas be compressed on Intel's integrated GPUs. Takes up to 64 MB of VRAM per atlas, or twice `animationMemoryMb` if that is more |
| `splitAnimations` | `false` | **Experimental.** Splits the block atlas in two: what does not move is compressed on its own, and what moves is in a small texture beside it, uncompressed, with only the frame shown now. See [How it works](How-it-works.md#split-animations). Restart the game after changing it. Needs what `animationsInShader` needs, but not the native library, and is used instead of it |
| `animationsInShader` | `false` | **Very experimental.** The shaders that draw the blocks play their animations: see [How it works](How-it-works.md). Restart the game after changing it. Needs the native library or `everythingOnGpu`, and OpenGL 4.2 or its extension, or Vulkan from Minecraft 26.3 on; not on macOS. Off while a shader pack is in use, and with Kerria or Nvidium installed |
| `smoothAnimations` | `false` | **Experimental.** With `splitAnimations` or `animationsInShader`, blends the frames of every animation into each other, not only of those whose texture asks for it: water and lava flow instead of ticking |
| `mipmapFilter` | `game` | How the smaller versions of a texture that are drawn from afar are made: `game`, `box`, `mitchell`, `kaiser` or `lanczos`. See [Mipmaps](How-it-works.md#mipmaps). Works on every version, with or without compression, and with shader packs |
| `mipmapSharpness` | `0` | Sharpens those versions, `0` to `10` |
| `preserveCutoutCoverage` | `true` | With a `mipmapFilter` other than `game`: draws as much of leaves, grass and other cutout textures from afar as from close by |
| `maxTextureResolution` | `0` | Halves the textures of blocks and items larger than this as they load, as long as that costs no mipmaps; `0` leaves them. A power of two, `16` at least |
| `evenTextureSizes` | `true` | Enlarges textures of an odd size, such as 17x17, by a whole factor, so that the atlas keeps its mipmaps: the game gives it no more than its worst texture allows |
| `entityMipmaps` | `false` | **Experimental.** Gives the textures of mobs, armor and other entities mipmaps, which the game does not, and filters them as `textureFiltering` and `anisotropicFiltering` say. See [Entities](How-it-works.md#entities). Works with Nvidium too. Needs the same as `textureFiltering` otherwise, and with OpenGL 4.3 or `ARB_texture_query_levels` |
| `textureFiltering` | `game` | **Experimental.** How the shaders read the block atlas: `game`, `smooth`, `rgss`, `bilinear` or `bicubic`. See [Texture filtering](How-it-works.md#texture-filtering). Needs OpenGL 4.2 or its extension, or Vulkan from Minecraft 26.3 on; not on macOS. Off while a shader pack is in use, and for blocks with Nvidium installed |
| `anisotropicFiltering` | `0` | **Experimental.** Up to this many samples along the direction a texture is seen at a slant in, `2` to `16`. Needs the same as `textureFiltering` |
| `mipmapBias` | `0` | **Experimental.** Tenths of a mip level, `-20` to `20`. Negative is sharper from afar, and shimmers more. Needs the same as `textureFiltering` |
| `textureView` | `off` | **Experimental.** Colours the blocks by the mip level each pixel is read from (`mipmaps`: as it is, green, yellow, orange, red), or by the samples `anisotropicFiltering` takes (`samples`: from blue for 2 to red for 16), or by whether `mipStreaming` has the detail a pixel asks for (`streaming`: green, or red until it arrives). Needs the same as `textureFiltering` |
| `surfaceRelief` | `0` | **Experimental.** Gives the textures of blocks depth: dark texels lie up to this many 32nds of a block lower, `0` to `4`, up to the outline of the block. **Can be very inaccurate**: the depth is guessed from how light each texel is. See [Block surfaces](How-it-works.md#block-surfaces). Needs the same as `textureFiltering`, and 20 texture units |
| `reliefOutlines` | `true` | **Experimental.** `surfaceRelief` also shapes the outline of a block, where its edges and corners are seen against what is behind them. Off, they are straight and flat, and the graphics card has less to do |
| `variedTextures` | `false` | **Experimental.** Gravel, cobblestone, stone, dirt, sand and the like look a little different on every block, without a seam. If a resource pack shows cuts or odd joints with it, turn it off. Needs the same as `surfaceRelief` |
| `groundTransitions` | `false` | **Experimental.** Grass, dirt, sand, stone and other ground run into each other over the edge of the block, within 54 blocks. Needs the same as `surfaceRelief` |
| `asyncUpload` | `true` | Brings atlases to the GPU through a buffer that a background thread writes, instead of the game waiting for the copy. Takes the size of the atlas in memory once more for some frames |
| `fasterWorld` | `true` | Draws the world with less work for the processor, which is what limits the frame rate wherever the graphics card is not: its sections are drawn together, those with nothing in them are skipped, and building them takes less. The world looks the same. A mod that draws the world itself, such as Sodium, leaves it nothing to do. See [Drawing the world](How-it-works.md#drawing-the-world) |
| `fasterEntities` | `true` | Up to 1.21.4, draws the entities that share a texture together, with one call instead of one or more for each. On 1.21 and 1.21.1, and from 1.21.5 on except for 26.2 and 26.3, writes their vertices in one step. They look the same. Iris, Oculus and ImmediatelyFast draw entities their own way, and with one of them this does nothing. See [Drawing the entities](How-it-works.md#drawing-the-entities) |
| `fasterFrames` | `true` | Minecraft 1.20 to 1.21.4. Less work for what the game prepares again in every frame though it has not changed: the textures of each shader, and on 1.21 and 1.21.1 the lines of the F3 screen, which are drawn from what was drawn before. Everything looks the same. With Sodium, Iris, Oculus and ImmediatelyFast the parts they do themselves are left to them. See [What the game does again in every frame](How-it-works.md#what-the-game-does-again-in-every-frame) |
| `vramBudgetTargetMb` | `2048` | VRAM Tessera may use. Going over it logs a warning and stops the frames kept in VRAM from growing; atlases are compressed all the same, as that always takes less than vanilla |
| `vramBudgetAuto` | `false` | Takes the budget from the GPU instead: three quarters of its VRAM (NVIDIA) or of the free VRAM at startup (AMD). Where the driver does not say, `vramBudgetTargetMb` counts |
| `fitToBudget` | `false` | Makes the largest textures of blocks and items smaller until their atlas fits the budget. The block atlas of a 16384x16384 GPU takes 341 MB at most, so this does something with a budget below that. One that is too large for the GPU, which would crash the game, is made to fit whatever this says |
| `cacheDirectory` | `tessera-cache` | Disk cache folder, relative to the game directory. Other files in it are left alone |
| `showExtendedDebugBreakdown` | `false` | F3 also lists what each atlas saves |

### When something fails

Tessera tries each of its parts before it uses it, and watches them while the game runs. One that fails is turned off at once,
the textures are loaded again without it, and the game goes on; its settings are locked, and so is their section when nothing in
it is left. One that crashed the game, or took the graphics driver down, is turned off the next time you start it, which the
newest file in `crash-reports` tells. F3 names what is off. What your settings say is not changed.

The settings screen has a red button then. It lists what failed and why, with two ways to fix it:

1. **Try Again** turns it on and loads the textures again. An update of Tessera does the same for what crashed.
2. **Report** copies what failed, your versions and your graphics card, and opens a new issue on GitHub in your browser: paste
   them there. Nothing is sent until you send it.

*Links and Credits* has Tessera's pages, and the notices and licenses of the software in it.

### With Vulkan

From 26.2 on Minecraft can draw with Vulkan, if you choose it in its video settings. Tessera compresses atlases there as well,
animated ones included, with the same formats and the same disk cache, and so are textures outside of them (`compressLooseTextures`). From 26.3 on the
shaders are rewritten there too: `splitAnimations`, `animationsInShader`, `smoothAnimations`, `textureFiltering`, `anisotropicFiltering`, `mipmapBias`,
`textureView`, `entityMipmaps`, `surfaceRelief`, `reliefOutlines`, `variedTextures` and `groundTransitions` look the same as with OpenGL. On 26.2 these are locked.

What works through OpenGL itself does not: `everythingOnGpu`, `gpuCompression`, `animationFramesInVram`, `asyncUpload`, `vramBudgetAuto` and `mipStreaming`.

If Minecraft 26.2 with NeoForge does not get past its first window with Vulkan, and says "Window surface creation requires the window to have the client API set
to GLFW_NO_API", set `earlyWindowControl` to `false` in `config/fml.toml`. It is the loader's own window, with or without mods.

### Better looks for a slower first launch, more RAM or more VRAM

The defaults are the balanced choice. These trade something for more:

| Change | What you get | What it costs |
|---|---|---|
| `compressionQuality = 8` | 0.3-0.4 dB closer to the original textures than the default on most vanilla atlases | Encoding takes 7 to 9 times as long. Only on the first launch with a set of textures: the disk cache keeps the result |
| `highQualityOpaqueAtlases = true` | Paintings and other fully opaque atlases closer to the original (paintings: 36.9 dB instead of 28.7) | Twice the VRAM of those atlases (not the block atlas, which has transparency) |
| `animationMemoryMb = 128` or more | Animated textures of packs of 64x and up fade in finer steps. Nothing changes with vanilla's | That much more RAM at most, and a longer first launch |

### Textures as game engines draw them

| Change | What you get | What it costs |
|---|---|---|
| `mipmapFilter = kaiser` | Distant textures keep their brightness and more of their detail | Nothing while playing. A few milliseconds of CPU time per reload |
| `textureFiltering = smooth` | No jagged or crawling edges between texels, which stay as sharp as they are | One lookup more per pixel |
| `textureFiltering = rgss` | The least shimmer of all | Four samples per pixel |
| `textureFiltering = bilinear` or `bicubic` | Texels blend into each other: for packs of 64x and up | One sample per pixel; `bicubic` takes 16 up close |
| `anisotropicFiltering = 8` | Floors and walls that lead away stay sharp instead of blurring | Up to 8 samples, only for the pixels that need them |
| `entityMipmaps = true` | Mobs, armor and other entities no longer flicker from afar | A third more VRAM for their textures at most, and some lookups per pixel |
| `smoothAnimations = true` | Water, lava, fire and the like move without steps | One sample more per animated pixel |

All of them go together with everything else, animations in the shader included. The preset Best Looks has the first two,
`anisotropicFiltering` and `entityMipmaps`.

### Less memory still

Off by default because another mod may not expect them. Try them with yours; the game reloads its resources when one
changes.

| Change | What it saves | What can go wrong |
|---|---|---|
| `maxTextureResolution = 128` (or what you like) | Everything a high-resolution pack takes, VRAM, RAM and loading time: a 512x pack at 128 is a sixteenth | Nothing but the detail. Textures are made smaller with the filter of `mipmapFilter`, Kaiser by default |
| `mipStreaming = true` | VRAM, with a pack of 256x or more: the 341 MB of a 16384x16384 block atlas become 5 for a 512x pack, and those of `streamingPoolMb` | Detail takes some frames to arrive after a quick turn, and animated textures keep less of it. A mod that draws blocks with shaders of its own only shows the lower levels |
| `compressLooseTextures = true` | VRAM: 18 MB of the panorama's 24 in vanilla, and three quarters of what large entity textures take: hundreds of MB with a high-resolution pack | A mod that writes into an entity texture it did not create would fail to |
| `trimAtlases = true` | VRAM: up to half of an atlas. A 128x pack's block atlas goes from 8192x4096 to 4544x4096 | A mod or shader pack that takes the atlas's size for a power of two would misplace its textures |
| `everythingOnGpu = true` | CPU time and RAM while textures load and while animations play: nothing is assembled or encoded by the CPU | A weak GPU may drop frames while new textures load |
| `splitAnimations = true` | VRAM, RAM, disk and the time of the first launch: no frame of an animation is encoded or kept. It is the setting with the least of everything | A mod that draws blocks with shaders of its own shows water, lava and the like without movement |
| `animationsInShader = true` | CPU time every tick, and RAM: no animation frame is uploaded or copied, and the encoded ones are not kept in memory. With `releaseSpriteImages`, the images of animated sprites go too | A mod that draws blocks with shaders of its own shows water, lava and the like without movement |
| `releaseSpriteImages = true` | RAM: 9 MB in vanilla, 70 MB with a 128x pack of the blocks | A mod that looks at a block's colours or transparency while playing finds no image, and may crash |

The disk cache is capped at 512 MB (of compressed data on disk); change it with `-Dtessera.cache.maxMB=<MB>`.

[Back to Home](Home.md)
