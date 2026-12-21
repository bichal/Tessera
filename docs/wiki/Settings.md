# Settings

NeoForge: the in-game mod settings, or `config/tessera-client.toml`. Fabric: `config/tessera.properties`
(written on first start; restart after editing it):

| Option | Default | Effect |
|---|---|---|
| `compressionQuality` | `4` | BC7 quality preset, `0` (fastest) to `8` (best). `0`-`1`: bc7f alone; `2`-`7`: bc7f and an increasingly thorough bc7enc, best per block; `8`: every partition too, and each block refined bit by bit |
| `disableNativeCompression` | `false` | Turns compression off; atlases stay vanilla |
| `compressAnimatedAtlases` | `true` | Also compresses atlases with animated textures (the block atlas), with every frame encoded once; off keeps them RGBA8888. Ignored while Kerria is installed. Stays off on Intel integrated GPUs (driver stalls) unless `-Dtessera.compressAnimated=true` |
| `gpuCompression` | `false` | **Experimental.** Encodes BC7 on the GPU (OpenGL 4.3, not macOS) once a GPU encoder passes its startup check; otherwise stays on the CPU. F3 shows which one is used. BC7 atlases are encoded on the GPU while the game loads, each result spot-checked on the CPU; animation frames stay on the CPU |
| `highQualityOpaqueAtlases` | `false` | Stores atlases without partial transparency (paintings, for example) as BC7 or ASTC 4x4 instead of BC1 or ASTC 6x6: closer colours for twice their VRAM, still a quarter of vanilla's |
| `animationMemoryMb` | `32` | Memory the blended steps of an atlas's animated textures may take. High-resolution packs blend in fewer steps to stay within it |
| `animationFramesInVram` | `false` | **Experimental.** Keeps animation frames in VRAM and copies them on the GPU instead of uploading them every tick (OpenGL 4.3, not macOS). Always on with `gpuCompression` |
| `vramBudgetTargetMb` | `2048` | Budget used when the GPU's VRAM can't be detected; going over it only logs a warning (a compressed atlas always takes less than the vanilla one) |
| `cacheDirectory` | `tessera-cache` | Disk cache folder, relative to the game directory |

### Better looks for a slower first launch, more RAM or more VRAM

The defaults are the balanced choice. These trade something for more:

| Change | What you get | What it costs |
|---|---|---|
| `compressionQuality = 8` | 0.3-0.4 dB closer to the original textures than the default on most vanilla atlases | Encoding takes 7 to 9 times as long. Only on the first launch with a set of textures: the disk cache keeps the result |
| `highQualityOpaqueAtlases = true` | Paintings and other fully opaque atlases closer to the original (paintings: 36.9 dB instead of 28.7) | Twice the VRAM of those atlases (not the block atlas, which has transparency) |
| `animationMemoryMb = 128` or more | Animated textures of packs of 64x and up fade in finer steps. Nothing changes with vanilla's | That much more RAM at most, and a longer first launch |
| `animationFramesInVram = true` | No upload from the CPU for animation frames already drawn | Up to 64 MB of VRAM per atlas, or twice `animationMemoryMb` if that is more. Try it: it depends on the driver, and software OpenGL is slower with it |

The disk cache is capped at 512 MB (of compressed data on disk); change it with `-Dtessera.cache.maxMB=<MB>`.

[Back to Home](Home.md)
