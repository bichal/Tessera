# Architecture

How Tessera is put together: what runs when, on which thread, who owns what, and what happens when something fails.
[How it works](wiki/How-it-works.md) explains the techniques, and [Modules](MODULES.md) lists every class with its parts.
**Look there before you write something new:** it probably exists.

- [In one picture](#in-one-picture)
- [Packages and what they may use](#packages-and-what-they-may-use)
- [When things run](#when-things-run)
- [The way of an atlas](#the-way-of-an-atlas)
- [The way of an animation frame](#the-way-of-an-animation-frame)
- [The world, entities and frames](#the-world-entities-and-frames)
- [Threads](#threads)
- [Who owns what](#who-owns-what)
- [What happens when something fails](#what-happens-when-something-fails)
- [One source for all versions](#one-source-for-all-versions)
- [The native library](#the-native-library)
- [Rules for new code](#rules-for-new-code)

## In one picture

Tessera never replaces the game's objects. It waits for the game to do its work, and then exchanges the result for a smaller or
faster one that looks the same. So whatever fails, what the game made is still there.

```mermaid
flowchart LR
    game[Minecraft] --> mixin[mixin/<br>hooks, all short]
    mixin --> health{health/<br>is the module on?}
    health -- no --> game
    health -- yes --> textures & world

    subgraph textures [Textures]
        atlas[atlas/<br>layout, pixels, mips, keys] --> compress[compress/<br>tasks, animations, shaders, streaming]
        compress --> backend[compress/backend/<br>native library or Java]
        compress --> gpu[compress/gpu/<br>encoders in shaders]
        backend --> software[compress/software/<br>encoders in Java]
        atlas --> cache[cache/<br>on disk]
    end

    subgraph world [World]
        draw[world/<br>drawing sections]
        mesh[mesh/<br>building sections] --> entity[entity/<br>vertices, batches]
        frame[frame/<br>work repeated per frame]
    end

    backend --> native[(native/<br>C++ over JNI)]
    cache --> celeris[(Celeris<br>settings, loaders, failsafe,<br>codec, files, workers, OpenGL helpers)]
```

## Packages and what they may use

From the bottom up. A package should only use those in its own row or above it in this table.

| Layer | Packages | What they are for |
|---|---|---|
| Library | Celeris | What any mod needs: the file of the settings, questions to the loader, what turns parts off, the codec, workers, OpenGL state. See its [MODULES.md](https://github.com/bichal/Celeris/blob/main/docs/MODULES.md) |
| Ground | `util`, `config`, `compat`, `vram` | Settings, what differs between versions, loaders and drivers, helpers without state |
| Safety | `health` | Turns off a part that fails, and has the textures loaded again without it |
| Encoders | `compress/backend`, `compress/software`, `compress/gpu`, `native/` | Texels in, blocks out. They know nothing of atlases |
| Textures | `cache`, `atlas`, `compress` | From sprites to blocks in video memory, and everything that keeps them right afterwards |
| World | `world`, `mesh`, `entity`, `frame` | Less work for the processor per frame. Of the textures' code they use nothing |
| Surface | `client`, `gui`, `keybinds`, `api`, `datagen` | What the player and other mods see |
| Hooks | `mixin` | Only hands over to one of the above |
| Checks | `selftest` | Runs inside a real game, and only when asked to |

These pairs use each other today, against that order. Do not add to them; when you touch one, take it apart:

| Pair | Why | How to take it apart |
|---|---|---|
| `atlas` ↔ `compress` | `CompressionPipeline.Target`, the format, is an inner type of the pipeline, and everything needs it | A `Target` of its own in the encoder layer |
| `health` ↔ `config` | A setting asks whether its module has failed | Fine: it is the one place where a setting is overridden |
| `health` ↔ `atlas`, `compress`, `compress/gpu` | The checks of the modules are written in `HealthChecks`, and `Health` resets the cache and the GPU state | Each module brings its own check |
| `compress` ↔ `gui` | Sizes are reported to `DebugOverlay`, which draws them | The numbers belong next to `VramBudgetEngine` |
| `compress` → `selftest` | Counters behind `TesseraSelfTest.ENABLED` | Fine while they are only counters |

## When things run

| Moment | Entry point | What happens |
|---|---|---|
| The game starts | `Tessera.init` | Log filter, `Health.start` (did the last run crash in Tessera?), the tick hook. The thread *Tessera warm-up* loads the native library and the cache's codec, and tries the modules |
| There is a GL context | `Tessera.warmUpGl`, `TextureAtlasUploadMixin` (`<init>`) | Formats, video memory and shader units are asked for once and kept, since other threads have no context to ask |
| Resources are loaded | `SpriteLoaderMixin`, `SpriteContentsMipsMixin`, `SpriteOrderMixin` | Before stitching: sizes (`AtlasFit`), mip levels (`SpriteMips`), places (`SpriteOrder`), room for frames (`ShaderAnimations`) |
| An atlas is about to be uploaded | `TextureAtlasUploadMixin`, `upload` HEAD | **All that belonged to the atlas before is released here**: animations, banks, sprite map, streaming, pending loose textures. The generation goes up, so that nothing still being encoded lands on the new one |
| An atlas has been uploaded | the same, `upload` RETURN | `TextureFiltering.register`, then `InPlaceAtlasCompressor.compress` |
| A shader is compiled | `AtlasShaders.rewrite` | Rewritten if a setting needs it; `ShaderCheck` compiles it first, and the game gets its own source back if that fails |
| Every client tick | `Tessera.onClientTick` | `ClientTicks.next`, `Health.tick`, the on/off flags, finished animation work, loose textures, streaming |
| Animations advance | `cycleAnimationFrames`, or `uploadAnimationFrames` from 1.21.11 on | See [below](#the-way-of-an-animation-frame) |
| The world changes | `LevelRendererMixin`, `RegionLevelRendererMixin`: `allChanged`, `setLevel`, `close` | The regions are closed with all of their buffers, and made anew when needed |
| A setting changes | `Tessera.applySettingsChange` | The cache is reopened if its folder changed, and resources are loaded again. Nothing is changed in place |

## The way of an atlas

`InPlaceAtlasCompressor` decides, and `AtlasPolicy` and `AtlasFormats` know the rules.

```mermaid
flowchart TD
    up[The game has uploaded an RGBA atlas] --> want{AtlasPolicy:<br>compress it?}
    want -- no --> keep[It stays as it is]
    want -- yes --> fp[Fingerprint<br>digest of layout and texels, kind of alpha]
    fp --> plan[Plan<br>AtlasFormats, AtlasCompressEvent.Pre, animations]
    plan -- no format --> keep
    plan --> hit{AtlasChains:<br>on disk?}
    hit -- yes --> send
    hit -- no, everythingOnGpu --> task[GpuAtlasTask in GpuPipeline<br>slices between frames]
    hit -- no --> px[AtlasPixels<br>one RGBA image with its mips]
    px --> enc[AtlasEncoder on a worker<br>ReusedBlocks copies what has not changed]
    enc --> store[(AtlasChains.store)]
    enc --> send[StreamedUpload<br>a piece per frame]
    task -- too poor or broken --> px
    task --> store2[GpuStoreTask] --> store
    send --> put[AtlasUpload.toTexture<br>or VulkanTextures.replace]
    task --> put
    put --> reg[Animations registered, VRAM recorded,<br>AtlasCompressEvent.Post]
```

- Whatever reads the game's sprite images (the fingerprint, the assembly) runs **before the upload returns**: the game may close
  them after that.
- The generation of the atlas is checked again right before the upload. A result that comes too late is dropped, never drawn.
- With `mipStreaming`, `SplitAtlas` puts the first levels in a file and `StreamedAtlas` brings back those that are near.
- Textures outside the atlases take a way of their own (`LooseTextures`): read back, encoded by the CPU or the GPU, checked, replaced.

## The way of an animation frame

There are several, because drivers differ. The first that can be used is taken, from top to bottom:

| Way | Class | When |
|---|---|---|
| The shader reads what moves from a small texture beside the atlas, uncompressed; each frame is uploaded there once as it comes up, straight from the game's images | `ShaderAnimations` with `MovingSprites` | `splitAnimations`, and the shaders could be rewritten |
| The shader picks the frame; nothing is uploaded | `ShaderAnimations` | `animationsInShader`, and the shaders could be rewritten |
| The GPU encoded all frames and copies them | `GpuAnimations` | `everythingOnGpu` |
| Encoded frames are kept in video memory and copied | `GpuFrameBank` | `animationFramesInVram`, with OpenGL 4.3 or `ARB_copy_image` |
| Encoded frames go into the image of the atlas | `VulkanTextures.write` | The game draws with Vulkan |
| Encoded frames go through a small texture | `UploadRelay` | Intel's integrated GPUs, whose driver stalls otherwise |
| Encoded frames go through a ring of mapped memory | `AnimationPboRing` | Compressed atlas, a real GPU |
| Encoded frames are uploaded directly | `CompressedAnimationUploader.send` | Always possible |
| Atlas that stayed RGBA: the same bank, ring and direct upload, without blocks | `UncompressedAnimationBank` | Up to 1.21.10, without Kerria |
| The game does it | | Everything else |

The first two leave the atlas alone once it is there, so it is compressed as one without animations: in any format, with nothing encoded for
them. With `splitAnimations` the frames are not in it either: its sprites' own places hold the first one, for shaders that are not rewritten.

`AnimationReader` finds out which frame the game is at, and `AnimationFrames` is **the place** that knows how two frames are
blended, for each version. `AnimationPrecoder` encodes all of them in advance, `FrameEncoder` those that are needed sooner, and
`DeepLevels` keeps the smallest mip levels up to date, where sprites share blocks.

## The world, entities and frames

| | 1.20 to 1.21.4 | 1.21.6 to 26.1 | 26.4 |
|---|---|---|---|
| Drawing sections | `TerrainRegions`, or `SectionLayers` without them | `SectionRegions` | `TerrainDraws` |
| What both share | `RegionArena`: buffers, command lists, trimming, the check of the driver | the same | |
| What faces away | `QuadFaces`: a mesh is put in order by side as it is built, and only the sides in view are listed | the same | The game's own way |
| Sections to build, block entities | `KnownSections` | the same, but for block entities on 1.21.5 | the same |
| Building sections | `SectionMesher` on 1.21 and 1.21.1, `BiomeBlender` | `BiomeBlender` | `BiomeBlender` |
| Entities | `EntityBatches`; writers on 1.21 and 1.21.1 | writers of quads and cubes | the same |
| Work per frame | `frame/` | | |

- On 1.21.5 to 26.2 `RepeatedBinds` also spares the driver what is bound already. 1.21.5, 26.2 and 26.3 have no regions: the game's own way stays.
- `WorldDrawing.on`, `MeshBuilding.fast`, `EntityDrawing.fast` and `FrameSpeed` are the switches. They put together the setting, the health of
  the module and the mods that draw by themselves. The mixins of these packages ask one of them, never `Config` directly.
- `ClientTicks` has the numbers of the tick and the frame. Whatever is kept for a tick compares against it, so nothing has to be cleared.
- Everything in `mesh/` and most of `entity/` writes vertices through `DirectVertexWriter`. A test compares the result with the game's,
  byte by byte.

## Threads

| Thread | Started by | What runs there | How the result comes back |
|---|---|---|---|
| Render thread | the game | All of OpenGL and Vulkan, and reading the game's sprites | |
| *Tessera warm-up* | `Tessera.init` | Loads libraries, tries the modules. Ends by itself | Static fields |
| *Tessera animation worker* | `AnimationWorker`, when there is work; ends after 30 seconds without | Precoding, better re-encodes, `DeepLevels`. **One** thread, so that patches stay in order | `AnimationWorker.handOff`, run once per tick |
| *Tessera GPU pipeline* | `GpuPipeline.submit`; ends with the last task | Nothing: it waits, and asks the render thread for the next slice | `Minecraft.execute` |
| The game's background pool | `TesseraCompat.backgroundExecutor` | Encoding, disk, loose textures, tiles of streaming | `Minecraft.execute`, or a queue read per tick |
| Celeris's workers | Celeris's `Parallel.forEach` | Pieces of one job; the caller works along | Returns when all are done |
| Threads of the native library | `tessera::ParallelItems` | Rows of blocks of one image | Joined before the call returns |
| The game's section builders | the game | `mesh/`, uploads prepared for the regions | The game's own upload queue |

A cache that is not made for several threads belongs to exactly one, and only that thread clears it.

## Who owns what

Java's garbage collector knows nothing of video memory or of `malloc`. For each of them there is one owner, one method that frees
it, and one moment when that is called.

| What | Owner | Freed by | When |
|---|---|---|---|
| RGBA image of an atlas (`calloc`) | `AtlasPixels` | `close`, try-with-resources in the worker's job | Right after encoding, also when it fails or cannot be submitted |
| Scratch image for blocks that changed | `ReusedBlocks` | `finally` | After each level |
| Buffers for uploading an atlas | `StreamedUpload` | `finish` | Uploaded, outdated or failed |
| Frames, queries, jobs of `everythingOnGpu` | the `GpuPipeline.Task` that made them | `release` | Its last slice, or when the pipeline is turned off |
| Blocks on their way to the disk | `GpuStoreTask` | the store job | Written, or failed |
| Frame banks, frame table, frame textures | the player or state of that atlas | `CompressedAnimationUploader.unregister`, `AtlasPlayer.stop` | The atlas is uploaded again |
| RGBA frames of an atlas that is not compressed | `UncompressedAnimationBank` | `unregister` | The same, or it has been compressed |
| Relay, caches of encoded blocks | `UploadRelay`, `FrameEncoder`, `DeepLevels` | `CompressedAnimationUploader.unregister` | The last compressed atlas goes |
| PBO ring | `AnimationPboRing` | the same | The last atlas goes that has frames, compressed or not |
| Texture of what moves, and its scratch buffer | `MovingSprites`, through its player | `AtlasPlayer.stop` | The atlas is uploaded again |
| The game's own textures of every frame, from 1.21.11 on | the game | `GameSprites.closeFrameTextures`, sooner than the game does | Tessera shows the frames of that atlas from then on |
| Pool, tables, feedback buffers and file of streaming | `StreamedAtlas` | `AtlasStreaming.release` | The block atlas is uploaded again |
| Sprite map, and the ground and patches for the surfaces | `TextureFiltering`, `GroundMap`, `SceneView` | `unregister` | The same |
| Buffers of the entities' batches | `EntityBatches` | `release`, from 1.21 on | `fasterEntities` is off |
| Regions, their buffers, arrays and command lists | `RegionArena`, through `TerrainRegions` or `SectionRegions` | `close` | `allChanged`, `setLevel`, the renderer closes |
| Mip levels made for a sprite | the game's `SpriteContents` | the game, or `SpriteImages` sooner | Ten seconds after the last atlas |
| Files of the cache | `AtlasCache` | try-with-resources; written with Celeris's `AtomicFiles` | Each access |

Some things are made once and kept until the game ends, because they are small and always needed: the programs, samplers and
framebuffer of `GpuBlocks`, the empty textures the shaders read when a feature is off, the lookup tables of `SpriteMips`,
up to four contexts of astcenc. **Such a thing needs a limit, and may not hold a level, a chunk or an atlas.**

## What happens when something fails

Every module has an entry in `health/Module`: the settings that count as off without it, and the classes whose fault a crash would be.
A class that belongs to none cannot be turned off, so `ModuleTest` has a list of those and fails when a new one is on neither.

1. **Before its first use** a module is tried, if `HealthChecks` has a test for it. If that fails, it stays off.
2. **While it runs**, `Health.guard` (over Celeris's `Failsafe`) catches what it throws, turns off the module the stack trace points to, and loads the resources again
   without it. `Health.always` is for what must run even when the module is off, such as releasing.
3. **If the game crashed**, `Failsafe.start` reads the report at the next start. The module that was to blame starts turned off.
4. The settings screen says what is off and why, and can try it again.

Below that, each part has a way of its own to go on:

| Part | First | Then | At last |
|---|---|---|---|
| Encoding on the CPU (`CompressionPipeline.onCpu`) | native library | Java encoder, for that image | the texture stays RGBA |
| `everythingOnGpu` | GPU, every band checked | the CPU, for that atlas and the rest | the atlas stays RGBA |
| `gpuCompression` | compute shader | the CPU | |
| Format | the smallest for the content | the next larger one (`AtlasFormats.fallback`) | RGBA |
| Texels: digest, assembly, mips, bleeding | `AtlasKernel` | the same in Java | |
| Upload of an atlas | memory the driver keeps mapped | a piece per frame | all at once |
| Animation frames | see [above](#the-way-of-an-animation-frame) | | the game's own way |
| Rewritten shaders | compiled by `ShaderCheck` | the game's source | |
| Streaming | pool and file | a tile that cannot be read is tried again | the whole atlas, after three failures or an error of OpenGL |
| Regions | tried off screen by `RegionCheck` | one vertex array for all sections | the game's own way, with every section built again |
| Building sections | `SectionMesher` | the game's code, for that block or for all | |
| Disk cache | the stored chain | encoding again | no cache |
| Splitting work | Celeris's workers | one thread | |

## One source for all versions

- [Stonecutter](https://stonecutter.kikugie.dev/) builds eight versions from the same files, each for NeoForge and Fabric. The active one is 1.21.1; what
  belongs to others is in comments: `//? if >=1.21.10 {`.
- One build runs on several versions of the game (`mod.stonecutter.properties.toml`): that of 1.21.10 on 1.21.5 to 1.21.10, that of 26.1 on 26.1 to
  26.3. A condition is about the **build**. What differs within a build is asked for while the game runs: Celeris's `Mods.gameVersion`,
  `Mods.hasClass`, or reflection.
- `compat/` is where that belongs: `GlTextures` (textures as OpenGL sees them), `GameSprites` (what is inside of sprites), `Platform` (ticks),
  `TesseraCompat` (executor, ids), `ModCompat` and `ShaderMods` (other mods).
- `OptionalMixins` decides which mixins are applied, by version and by the mods that are there. `tessera.mixins.json` has those that always are.

## The native library

`JniCompressionBackend` loads `tessera_bridge` with Celeris and compares the version of its interface. `AtlasKernel` is the door to
everything that is not an encoder. All of `native/` keeps to this:

- The functions Java calls are all in `vendor/bc7enc_rdo/tessera_bridge.cpp`. They check their arguments and answer with a negative number; they never throw.
- Compiled without exceptions, but for `parallel.cpp`, which starts threads. Memory is asked for with `nothrow` and held by `unique_ptr`.
- No thread, reference or array of Java outlives the call.
- What also exists in Java or GLSL gives **the same bytes**, and says so in both places. Change them together.

## Rules for new code

1. **Search [Modules](MODULES.md) first.** If something does nearly what you need, extend it. A second copy will not get the first one's fixes.
2. **A mixin only hands over.** Logic goes into a class that a unit test can run without the game.
3. **Every way in is guarded** by `Health`, with a module of its own or an existing one, and its classes are listed in `Module`.
4. **Every resource has one owner** and one method that frees it, which can be called twice. If a constructor makes more than one, it frees the
   first when the second fails.
5. **Release at the same moments as everything else:** `unregister` for what belongs to an atlas, `close` for what belongs to a world.
   A static field never holds a level, a chunk or an atlas past that.
6. **Say what happens when it fails**, down to what the game does by itself. Ask OpenGL for errors after allocating; a driver out of memory does not throw.
7. **State changes last.** Move on to the next buffer, slot or generation once the step has worked, not before.
8. **Nothing is allocated per block, vertex or frame.** Scratch space belongs to the job or the thread.
9. **OpenGL only on the render thread**, through `GlTextures`, `ShaderUnits` or `GlState`, so that the game's idea of what is bound stays right.
10. **Whatever has a twin** in Java, C++ or GLSL is changed in all of them, and a test compares them.
