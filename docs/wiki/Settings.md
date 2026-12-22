# Settings

In the game: Mods, then Tessera, then Config (on Fabric with [Mod Menu](https://modrinth.com/mod/modmenu)). The screen has
presets, shows what the textures take now, and locks what does nothing as things are, saying why. Or in the file,
`config/tessera-client.toml` on NeoForge and `config/tessera.properties` on Fabric (written on first start; restart
after editing it):

| Option | Default | Effect |
|---|---|---|
| `compressionQuality` | `4` | BC7 quality preset, `0` (fastest) to `8` (best). `0`-`1`: bc7f alone; `2`-`7`: bc7f and an increasingly thorough bc7enc, best per block; `8`: every partition too, and each block refined bit by bit |
| `disableNativeCompression` | `false` | Turns compression off; atlases stay vanilla |
| `compressAnimatedAtlases` | `true` | Also compresses atlases with animated textures (the block atlas), with every frame encoded once; off keeps them RGBA8888. Ignored while Kerria is installed. Stays off on Intel integrated GPUs (driver stalls) unless `-Dtessera.compressAnimated=true` |
| `everythingOnGpu` | `false` | **Very experimental.** The GPU does all of the work: see [How it works](How-it-works.md). It encodes every texture where the game has put it, checks the result, and encodes and blends the frames of animated ones; the CPU encodes nothing. The disk cache is not used: textures are encoded again each time they load. Needs only what the game itself does (OpenGL 3.2, no compute shaders). If anything goes wrong the CPU takes over until the game is restarted, and F3 and the log say why |
| `gpuCompression` | `false` | **Experimental.** Encodes BC7 on the GPU (OpenGL 4.3, not macOS) once a GPU encoder passes its startup check; otherwise stays on the CPU. F3 shows which one is used. BC7 atlases are encoded on the GPU while the game loads, each result spot-checked on the CPU; animation frames stay on the CPU |
| `highQualityOpaqueAtlases` | `false` | Stores atlases without partial transparency (paintings, for example) as BC7 or ASTC 4x4 instead of BC1 or ASTC 6x6: closer colours for twice their VRAM, still a quarter of vanilla's |
| `compressGuiAtlas` | `false` | **Experimental.** Also compresses the GUI's atlas. Its transparent texels stay exactly empty, as the crosshair needs. Not with ASTC |
| `compressLooseTextures` | `false` | **Experimental.** Also compresses the textures of entities and the title screen's panorama, from 128x128 up, some seconds after they load, to a quarter of their VRAM. Textures a mod writes to are left alone, and so is any that would not look the same (see [How it works](How-it-works.md)) |
| `releaseSpriteMipmaps` | `true` | Frees the mip levels the game keeps in RAM for every sprite after uploading its atlas. Animated sprites keep theirs, unless the shaders play them |
| `releaseSpriteImages` | `false` | Frees the sprites' full-size images too, but for those of items, which item models are made from. Some mods read them after loading, and crash or misbehave without them |
| `trimAtlases` | `false` | **Experimental.** Cuts the empty part off atlases, whose size is then no power of two |
| `animationMemoryMb` | `32` | Memory the blended steps of an atlas's animated textures may take. High-resolution packs blend in fewer steps to stay within it |
| `animationFramesInVram` | `false` | **Experimental.** Keeps animation frames in VRAM and copies them on the GPU instead of uploading them every tick (OpenGL 4.3, not macOS). Always on with `gpuCompression` |
| `animationsInShader` | `false` | **Very experimental.** The shaders that draw the blocks play their animations: see [How it works](How-it-works.md). Restart the game after changing it. Needs the native library and OpenGL 4.2 or its extension; not on macOS, nor from Minecraft 26.3 on. Off while a shader pack is in use, and with Kerria, Nvidium or Embeddium installed |
| `vramBudgetTargetMb` | `2048` | VRAM Tessera may use. Going over it logs a warning and stops the frames kept in VRAM from growing; atlases are compressed all the same, as that always takes less than vanilla |
| `vramBudgetAuto` | `false` | Takes the budget from the GPU instead: three quarters of its VRAM (NVIDIA) or of the free VRAM at startup (AMD). Where the driver does not say, `vramBudgetTargetMb` counts |
| `cacheDirectory` | `tessera-cache` | Disk cache folder, relative to the game directory |
| `showExtendedDebugBreakdown` | `false` | F3 also lists what each atlas saves |

### Better looks for a slower first launch, more RAM or more VRAM

The defaults are the balanced choice. These trade something for more:

| Change | What you get | What it costs |
|---|---|---|
| `compressionQuality = 8` | 0.3-0.4 dB closer to the original textures than the default on most vanilla atlases | Encoding takes 7 to 9 times as long. Only on the first launch with a set of textures: the disk cache keeps the result |
| `highQualityOpaqueAtlases = true` | Paintings and other fully opaque atlases closer to the original (paintings: 36.9 dB instead of 28.7) | Twice the VRAM of those atlases (not the block atlas, which has transparency) |
| `animationMemoryMb = 128` or more | Animated textures of packs of 64x and up fade in finer steps. Nothing changes with vanilla's | That much more RAM at most, and a longer first launch |
| `animationFramesInVram = true` | No upload from the CPU for animation frames already drawn | Up to 64 MB of VRAM per atlas, or twice `animationMemoryMb` if that is more. Try it: it depends on the driver, and software OpenGL is slower with it |

### Less memory still

Off by default because another mod may not expect them. Try them with yours; the game reloads its resources when one
changes.

| Change | What it saves | What can go wrong |
|---|---|---|
| `compressLooseTextures = true` | VRAM: 18 MB of the panorama's 24 in vanilla, and three quarters of what large entity textures take: hundreds of MB with a high-resolution pack | A mod that writes into an entity texture it did not create would fail to |
| `trimAtlases = true` | VRAM: up to half of an atlas. A 128x pack's block atlas goes from 8192x4096 to 4544x4096 | A mod or shader pack that takes the atlas's size for a power of two would misplace its textures |
| `everythingOnGpu = true` | CPU time and RAM while textures load and while animations play: nothing is assembled, encoded, hashed, read or stored by the CPU | A weak GPU may drop frames while textures load. Every start and reload encodes everything again |
| `animationsInShader = true` | CPU time every tick, and RAM: no animation frame is uploaded or copied, and the encoded ones are not kept in memory. With `releaseSpriteImages`, the images of animated sprites go too | A mod that draws blocks with shaders of its own shows water, lava and the like without movement |
| `releaseSpriteImages = true` | RAM: 9 MB in vanilla, 70 MB with a 128x pack of the blocks | A mod that looks at a block's colours or transparency while playing finds no image, and may crash |

The disk cache is capped at 512 MB (of compressed data on disk); change it with `-Dtessera.cache.maxMB=<MB>`.

[Back to Home](Home.md)
