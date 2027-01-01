# Changelog

Notes for each release are in [`docs/changelogs/`](./docs/changelogs/). This file lists changes as they land,
grouped as Added, Changed, Deprecated, Removed, Fixed and Security. Versions follow SemVer.

## [Unreleased]

### Added

- Contributors are named in the mod's metadata and under Links and Credits: scatterlogical.
- `pagedAtlas` (Minecraft 1.21.1, experimental, off by default): block textures too large for the GPU's largest texture
  stay at full size, compressed in the layers of an array that the shaders read from.
- Identical static sprites share one place in their atlas on Minecraft 1.21.1 (`deduplicateSprites`, on by default).
- Atlases too large for a single Java buffer, such as 32768x32768, are compressed on the CPU in strips, which are
  cached on disk and reused while their sprites stay the same.

### Fixed

- Sprites that other mods draw straight into their atlas while playing, such as XyCraft's, are updated in compressed
  atlases too.
- With `releaseSpriteImages` and ModernFix, some items showed the missing texture: its dynamic resources make item
  models during play, from images that had been freed. Full-size images are now kept with ModernFix.

## [0.5.5.1] - 2026-12-30

### Fixed

- The game crashed as it started, with a `ClassNotFoundException` for `selftest.ModesRun` (0.5.5 only): the released jars
  leave that class out, and two mixins still referred to it.

## [0.5.5] - 2026-12-29

### Added

- Minecraft 1.20 to 1.20.6, on NeoForge and Fabric. The file for 1.20 and 1.20.1 is for Forge as well.
- Minecraft 26.4 and 26.4.1, on NeoForge and Fabric, with a file of their own.
- Tessera's settings within Sodium's and Embeddium's video settings across every supported Minecraft version: on Sodium 0.8 and later
  (1.21.1, 1.21.11 and 26.1 on) through its config API, on Embeddium 0.3 and 1.0 (1.20 to 1.21.4) grouped under Tessera in its sidebar,
  and on Sodium 0.5 to 0.7 (1.20 to 1.21.10, with or without Reese's Sodium Options) under a Tessera tab. Locked options show why,
  and "Presets and More" opens Tessera's own screen.
- With `animationFramesInVram`, which is on by default now, atlases with animations, the blocks among them, are compressed on Intel's integrated GPUs too.
  Their OpenGL driver stalls when a frame is uploaded into a compressed texture (12 frames per second on an Iris Xe), but not
  when it is copied from another one: 1100, as with nothing compressed.
- `fasterWorld` (on by default): the world is drawn with less work for the processor, which is what limits the frame rate
  wherever the graphics card is not. On 1.20 to 1.21.4 its sections share one vertex array instead of having one each: 487 to
  717 frames per second on an RTX 4080 with 1.21.1. Later versions skip repeated binds, sections with nothing in them and
  lookups of what is not there. It looks the same. Sodium does this its own way, and the setting is locked with it.
- `fasterWorld` on 1.20 to 1.21.4: the sections are kept together in regions of 8x8x8, each drawn with one call per layer. Water and
  glass as well, from the farthest region to the nearest. The world takes about a tenth of the game's own calls to the graphics driver.
  With all of Tessera, the processor's time per frame goes from 1019 to 406 microseconds standing still, 1197 to 457 turning and 1228 to
  410 flying (1.21.1, render distance 12). A test draws three meshes this way first, and a graphics driver that gets them wrong keeps the sections
  apart, as do resource packs with terrain shaders of their own and mods that draw sections themselves. A vertex is rounded at
  another point of the sum this way: 160 of the 409,920 pixels of a test picture change, most of them by one step of 255.
- `fasterWorld` on 1.21.6 to 1.21.11 and 26.1: the sections are kept together in regions there too, with the game's own shader and
  in its own render pass. The processor's time per frame goes from 732 to 387 microseconds standing still, 910 to 424 turning and
  834 to 439 flying (1.21.11, render distance 12, with all of Tessera). Up to 550 of the 409,920 pixels of a test picture change, nearly all
  of them by less than 4 steps of 255.
- `fasterWorld` on 26.4: the lists of what to draw are only made again when something in them has changed.
- `fasterWorld`: the colours that grass, leaves and water take from the biomes around are worked out for 16x16 blocks at once, and not
  for each block from the start. They are the same, bit for bit.
- `fasterWorld` on 1.21 and 1.21.1: turning the blocks of a section into vertices takes 1.3 milliseconds of a worker and 0.2 MB
  instead of 5.3 and 1.6, measured while flying. The vertices are the same, byte by byte. The
  game's own code stays if another mod has changed it, as Create and the Fabric API do.
- `fasterWorld`: in every frame the game goes through all the sections in view to find those to build again, and once more for those
  with chests, signs and the like. Now it does only when a section has changed or the view has. On every version, except for the second
  part on 1.21.5.
- `fasterEntities` (on by default), on 1.20 to 1.21.4: the entities that have the same texture are drawn together, with one call for all
  instead of one or more for each mob and another for its shadow. The processor's time per frame goes from 3245 to 1648 microseconds
  with 256 mobs in sight, and with Sodium from 2668 to 1410. On 1.21.1 the vertices of mobs, chests, signs, dropped items and letters
  are written in one step as well, and the normal and the colour of an item's quad are worked out once and not for each corner. They
  look the same: what depends on the order, such as slimes, name tags and enchantments, is drawn as before. The first part works with
  Sodium too, and steps aside with Iris, Oculus and ImmediatelyFast.
- `fasterEntities` from 1.21.5 on: the game draws entities together by itself there, but still writes each corner attribute by attribute.
  The vertices of dropped items (1.21.5 to 26.1 and 26.4) and of mobs, chests and signs (1.21.9 to 26.1 and 26.4) are written in one
  step now. On 26.4, frames per second went from 528 to 723 with many chests in sight, from 295 to 360 with many dropped items and
  from 546 to 606 with 256 mobs, measured without a graphics card. Particles on 1.21.11 and 26.4 too.
- `fasterFrames` (on by default), on 1.20 to 1.21.4: what the game prepares again in every frame, though it has not changed, is kept: the
  textures each shader uses, and on 1.21 and 1.21.1 the lines of the F3 screen. With F3 open, the processor's time per frame goes from
  1545 to 564 microseconds with all of Tessera.
- Up to 1.21.1 the game asks the graphics driver about 30 times per frame where the textures of a shader go, which it knows. NVIDIA's
  driver has to catch up with everything before it can answer. It is not asked any more, as the game itself does from 1.21.2 on.
- The colours of the sky and the fog are mixed from the 216 biome cells around the camera, which the game looks up for each of the two
  in every frame. They are looked up once per tick now, as the game itself does from 1.21.11 on; mixing is still done for each frame.
  It is up to a tenth of the processor's time, with Sodium as well. On 1.20 to 1.21.10. The colour of the sky is mixed once per frame
  and not twice.
- In every tick the game takes 1334 blocks around the player and works out the biome of nearly each one, only to see whether it has
  particles of its own, as those of the Nether do. The lists of biomes of the sections around are looked at first, and most of the time
  none has. It was two fifths of the time of the slowest frames standing still, with Sodium as well. On 1.20 to 1.21.10.
- Particles: the light where they are is looked up when they move, once per tick, instead of in every frame, and those with only air
  around are not tested against blocks. On 1.21 and 1.21.1 they are written in one step too. In the smoke of 64 campfires, the
  processor's time per frame goes from 808 to 633 microseconds (1473 without Tessera), and with Sodium from 677 to 448.
- Translucent quads, such as water, glass, dropped items and texts, are sorted by distance in a quarter of the time, into the same
  order. On every version but 1.21.5 to 1.21.8. Sodium has its own way. Up to 26.1, batches of items and texts are sorted without
  making an object for each quad, and not at all if they are in order.
- Atlases with animations, the blocks among them, are compressed on graphics cards that have ASTC and not BC7 as well,
  those for ARM. Every frame is encoded once, as with BC7.
- `surfaceRelief` (off, experimental): the textures of blocks have depth, up to the outline of the block (silhouette
  parallax occlusion mapping), texel by texel for pixel art and smooth for finer ones. It is guessed from how light each texel is and
  can be very inaccurate. `reliefOutlines` (on) turned off keeps the outline straight. `variedTextures` (off, experimental) makes gravel,
  cobblestone, stone, dirt and the like look different from block to block without a seam, those included that the game turns,
  and `groundTransitions` (off, experimental) lets grass, dirt, sand and stone run into each other over the block's edge. They
  work with Sodium as well. Resource packs and mods can say how their textures are to be taken, in `tessera_textures.json`.
- `mipStreaming` looks ahead: the detail of what you are moving towards is loaded before it is needed.
- `mipmapFilter` (`game` by default): mip levels made as game engines make them when they import a texture, with a box,
  Mitchell, Kaiser or Lanczos filter over up to 12x12 texels, in linear light, weighted by alpha, each sprite and frame by
  itself. `mipmapSharpness` sharpens them. `preserveCutoutCoverage` keeps the share of a cutout texture that is drawn the
  same on every level. They replace the game's in the sprite, so compression, animations, the GPU's encoder, the disk
  cache and shader packs all work with them. Native, with the same bytes from the Java version.
- `textureFiltering` (`game` by default, experimental): the shaders that draw the block atlas filter it, `smooth`, `rgss`,
  `bilinear` or `bicubic`, with nothing bleeding in from the sprites around. `anisotropicFiltering` (off, experimental)
  adds up to 16 samples along the direction a texture is seen at a slant in, and `mipmapBias` shifts the mip level.
  The game's shaders and Sodium's are rewritten, as for `animationsInShader`, and the two work together or apart. The
  self-test compiles every filter and draws sprites up close, from afar, squeezed and turned: no pixel may leave the
  colours of its sprite.
- `mipStreaming` (off, experimental): the block atlas starts at a lower mip level, and a pool of a fixed size
  (`streamingPoolMb`) has the detail of the textures that are near, as the texture streaming of game engines. The vertex
  shaders say which ones those are. A 16384x16384 atlas of a 512x pack takes 5 MB and the pool instead of 341 MB.
- `entityMipmaps` (off, experimental): the textures of mobs, armor and other entities get mipmaps, and `textureFiltering`
  and `anisotropicFiltering` filter them too.
- Atlases are compressed where the game draws with Vulkan too (Minecraft 26.2 and 26.3): it used to leave them as they were.
- `compressLooseTextures` works with Vulkan, on Minecraft 26.2 and later.
- With Vulkan on Minecraft 26.3 and later: `splitAnimations`, `animationsInShader`, `smoothAnimations`, `textureFiltering`, `anisotropicFiltering`, `mipmapBias`,
  `textureView`, `entityMipmaps` and everything under block surfaces. The ground of a test world is the same as with OpenGL, pixel by pixel.
- `animationsInShader`, `textureFiltering` and all that goes with them work on Minecraft 26.3.
- The settings screen shows in red what this version of Minecraft or Vulkan cannot have, and says where it works.
- What fails is turned off instead of crashing the game. Every part of Tessera is tried before it is used and guarded while
  it runs; the shaders it rewrites are compiled once before the game gets them. The textures are loaded again without it, its
  settings are locked, and the settings screen says why, with a button to try again and one that copies the
  details and opens a bug report. A part that crashed the game starts turned off the next time.
- *Links and Credits* in the settings: Tessera's pages, and the notices and licenses of the software it includes.
- `arrangeAtlases` (on by default): sprites of one size and similar colours are placed next to each other in their atlas.
  See Fixed.
- `maxTextureResolution` (off): textures of blocks and items larger than this are made smaller as they load, with the filter of
  the mip levels. It saves VRAM, RAM, encoding and stitching alike.
- `fitToBudget` (off): the largest textures of blocks and items are made smaller until their atlas fits the VRAM budget, as
  the streaming pool of an engine does. Where an atlas would be larger than the GPU allows, that is done anyway: the game
  would have crashed.
- `textureView` (off, experimental): colours the blocks by the mip level each pixel is read from, by the samples that
  anisotropic filtering takes, or by what is still being streamed, as the view modes of game engines. F3 says how textures are filtered.
- `splitAnimations` (off, experimental): the block atlas is split in two. What does not move is compressed on its own and never
  written to again; what moves is in a small uncompressed texture beside it, with only the frame shown now, and the next one of those that
  are blended. No frame is encoded, nor kept in VRAM, RAM or the disk cache, and none is written into a compressed texture, which Intel's
  integrated GPUs stall at. Needs what `animationsInShader` does, and is used instead of it.
- `smoothAnimations` (off, experimental): with `splitAnimations` or `animationsInShader`, blends the frames of every animation, not only of
  those whose texture asks for it.
- The settings screen has sections for mipmaps and for filtering, and Best Looks uses them.
- `-PselftestSettings` runs the self-test with any settings, and `-PselftestPack` with a resource pack.

### Changed

- The files are about a third smaller. The native library has only the encoders Tessera uses (650 KB instead of 1090 on Linux), with
  the same output and speed, the icon is the size it is shown at, and what only a developer needs is left out.
- What any mod could use is in Celeris now, and Tessera takes it from there: the settings file of both loaders, the questions to the
  loader, what turns a failing part off and blames crashes, work over the cores, the codec's buffers and the OpenGL helpers. Nothing changes in the files.
- On Minecraft 1.21.11 and later the game keeps every frame of every animation in video memory, uncompressed, to draw them into its atlases. Tessera
  shows the frames of a compressed atlas itself, so it frees them: 0.7 MB with the game's own textures, 47 MB with as many frames of 128x128.
- The credits in the mod's metadata name everyone whose work is in it, not only its author.
- Tessera needs Celeris 0.4.5 or newer. Without it the game starts anyway, with Tessera off, and a window on the title
  screen has a button that downloads it from GitHub to the `mods` folder and one that opens its releases. It gets the file
  for the player's system, or the complete one if it does not know it, and only takes the one of that release, by its SHA-256.
- The settings are declared once for both loaders, and have the same names, limits and comments in either file. On Fabric a
  file that cannot be read is kept as `tessera.properties.unreadable` instead of being written over, and a value that
  cannot be is named in the log.
- A preset leaves alone what is locked: it used to write settings that another mod or this version does not allow.
- `AtlasCompressEvent.Post` counts the levels that `mipStreaming` keeps out of an atlas as saved, as F3 does.
- The log has one line for each atlas, with what it takes and what it would have, instead of one for each mip level.
- NeoForge's mods screen (26.2 and later) shows the logo in its list, and the banner over the description.
- `asyncUpload` (on by default): a compressed atlas reaches the GPU through a buffer that a background thread writes, or a
  piece per frame before OpenGL 4.4. The render thread no longer copies all of it at once.
- ASTC is encoded faster: 2 to 3 times for whole atlases and about 11 times for frames of animations, as its contexts are
  kept and `compressionQuality` 4 is astc-encoder's "fast" instead of its "medium" (0.4 to 0.7 dB less).
- The Java ASTC encoder, for where the native library does not load, works as the GPU's does: 33 dB on the block atlas,
  which it used to leave uncompressed. It has 4x4 blocks only.
- The disk cache works by the sprite: with a new mod or another resource pack, only the textures that changed are encoded,
  and the blocks of all others come from the atlases encoded before. It used to be all or nothing.
- `everythingOnGpu` uses the disk cache: the blocks are read back in small pieces once they are in use, and the next start
  with the same textures encodes no atlas again. Blocks the CPU encoded earlier serve too.
- `compressLooseTextures` compresses the mip levels of a texture that has some.
- The tables the rewritten shaders read are updated without touching the game's texture units where the driver has direct
  state access.
- A 4x4 block without a visible texel keeps its mean colour instead of turning black, so that a filter that reaches into it
  finds the colour around. The disk cache is filled again once for that.
- `gpuCompression` no longer needs the native library: its blocks are checked with the decoder in Java without it.
- `fasterWorld` with regions (1.20 to 1.21.4, 1.21.6 to 1.21.11 and 26.1): the sides of blocks that face away from the camera are no longer
  sent to the graphics card, which had to work out where their corners are only to leave them out. In a forest by a river seen from above,
  39% fewer corners go to it, in the same number of draws. The picture is the same.
- `fasterEntities`: angles of mobs that are in range already are no longer divided, normals are packed as whole numbers, and poses are used
  again up to Minecraft 1.21.4. With 80 mobs in sight the render thread takes 13% less time per frame.
- `fasterWorld` up to 1.21.10: the colours of the sky and the fog are mixed from one colour for each biome instead of 216 in every frame.
  With the poses, the render thread leaves 66 KB of garbage per frame instead of 192 with 80 mobs in sight.
- Smaller files: the self-tests are no longer in the jar and its icon is there once, and the native library is 9% smaller, with the
  same blocks and the same speed.
- Without the native library, BC1 and BC7 are encoded on all cores.

### Removed

- `-Dtessera.compressAnimated=true`, which compressed the blocks on Intel's integrated GPUs whatever the settings: 12 frames per second,
  and a crash in the driver after half a minute on an Iris Xe.
- The VRAM budget that a world's server could set: nothing ever set it.
- What read an earlier layout of the disk cache, whose entries could no longer be found.
- `TesseraFeatures.isFfmActive()` and `isSimdActive()`, which only passed on what Celeris says: ask `CelerisFeatures`.

### Fixed

- Far away grass changed its colour a little, over and over, on some versions, and so did other blocks. On the smallest mip level
  it shared a compressed block with an animated texture, and a new frame of that changed all sixteen. With `arrangeAtlases`
  textures whose colour changes now share their blocks with each other only.
- F3+S, which writes the game's textures to files, crashed the game on 1.21.5 to 1.21.10 and left out the compressed ones on 1.21.11
  to 26.3.
- An error in the log when the settings file is made the first time, on the Forge and NeoForge versions whose file watcher
  tells of it before the loader has read it.
- `fasterWorld` on Intel's OpenGL driver for Windows, Minecraft 1.20 to 1.21.4 (0.5.5-beta.1 only): the driver refuses to take
  the last section out of the vertex array they share, with an error for every layer of every frame. The array kept a buffer
  that was gone after a reload, and the game crashed in the driver. A buffer of Tessera's own takes its place now.
- Clearing old entries from the disk cache deleted any `.bc7`, `.bc1` or `.tmp` file in its folder, whoever had put it there:
  with `cacheDirectory` on a folder that has other files, those were at risk.
- Intel's integrated GPUs with `animationFramesInVram`: the smallest mip levels, and frames that did not fit in the memory kept for them,
  were still uploaded into the compressed atlas, after which the OpenGL driver for Windows converts all of it on the processor before it draws.
  They go through a small texture of their own now.
- A damaged file in the disk cache could have blocks copied from outside of what was read, and crash the game. Sizes and
  lengths are checked against the image now.
- Sprites of the GUI's atlas, which is encoded in a way of its own, could be taken for another atlas, and the other way around.
- Blocks that the Java encoder made where the native one failed were kept as the native one's.
- An atlas that its format would not do for on a smaller mip level only stayed uncompressed, instead of taking the other format.
  One whose smaller level the driver did not take was drawn black.
- `gpuCompression` left the storage buffers of other renderers bound whole where they had a part of one bound, waited
  for the GPU without an end if it stopped answering, and leaked an image when the render thread was too late to start it.
- `asyncUpload` left its buffer behind when compression was turned off in the middle of an upload.
- With Vulkan, an atlas that could not be replaced left the new image behind, or the game with half of the change.
- `everythingOnGpu` turned itself off after a reload, saying that the graphics card does not encode right: what lies between the sprites of an atlas was never
  written, and the check compared it.
- `mipStreaming` and `everythingOnGpu` work together: the processor encodes the atlas that is streamed.
- The shaders of Embeddium from Minecraft 1.21 on are rewritten too: `splitAnimations`, `textureFiltering` and the like did nothing with it. Settings that a mod with
  shaders out of reach, such as Nvidium, leaves without effect are locked, and say which mod it is.
- The names of atlases on F3 no longer run into the left column on 1.21.11.
- The game crashed when a world was opened on Minecraft 26.2 and 26.3 (since 0.5.5-beta.2). The self-test now applies every mixin, those of the world too.
- F3 did not show Tessera's lines on Minecraft 1.21.5 to 1.21.9, nor on Fabric from 1.21.10 on unless they were turned on in
  the debug options. The self-test looks for them now.
- `everythingOnGpu`: an atlas that the GPU gave back to the CPU could be given a format whose animation frames the CPU does not
  encode. When its animations failed, their textures were deleted twice, which could take those of others. An error in the
  middle of the check of an atlas left the count of pixels running, and the game could not begin one of its own. The texture
  with the frames of an animation could be wider than the GPU takes.
- An empty `cacheDirectory` in the file put the disk cache in the game's folder.
- The disk cache could not be written on a file system that does not replace files at once, as some network drives.
- The filter that keeps a harmless message of the game (MC-293754) out of the log looked at the messages of every mod.
- Compressed textures had texels of the wrong hue: grey pebbles in dirt were purple, and the specks of iron ore and the stone
  around them green and violet. The encoders only looked at the size of the error; blocks whose colours are visibly off are now
  encoded again by a search that keeps the hue. The textures are encoded anew once, on the next start.
- `animationsInShader`, `textureFiltering` and the rest of what rewrites shaders never worked on Windows up to Minecraft
  1.21.11: the game gets OpenGL 3.2 there, and Tessera asked for the 3.3 that has sampler objects instead of for them.
- On Minecraft 26.3 Tessera bound textures behind the back of the game, which could then draw with another one.
- One texture of an odd size, 17x17 from any mod or pack, took the mipmaps from every block: the game gives an atlas as many
  as its worst sprite can be halved. `evenTextureSizes` (on by default) enlarges such a texture by a whole factor, which
  looks the same, and the atlas keeps its levels.
- Far away blocks took the colour of others: bricks turned blue and planks green. On the smallest mip level sixteen sprites
  share a compressed 4x4 block, which cannot hold sixteen unrelated colours, and the game places sprites by name. With
  `arrangeAtlases` those that look alike share their blocks. On vanilla's block atlas that level goes from 22.7 to 30.6 dB,
  and the one before from 28.6 to 33.5.
- Without the native library, as on Android, many blocks of opaque textures came out a step short of opaque: alpha 254 instead
  of 255, which lets what is behind show through where a texture is drawn blended. They are encoded anew once.
- Without the native library the mip levels of an atlas were always made with a plain average: `mipmapFilter` did nothing, and
  leaves thinned out with distance. They are now the ones the game or `mipmapFilter` made, as with it.
- Frames of animations for the smallest mip levels could be written into another texture where the frames are not kept in
  video memory, as on macOS or with `animationFramesInVram` off, when they were finished between two ticks.
- When the graphics driver had no memory for another page of `animationFramesInVram`, the frames that came next were lost.
- A graphics card that fell far behind could be given the memory of a frame it was still reading, and show a part of another one.
- Atlases with animations that stay uncompressed, as particles, could keep a frame of the wrong moment at one mip level.
- With Mesa, as on most Linux computers, the frames of uncompressed atlases were never kept in video memory up to Minecraft
  1.21.4: the game makes those atlases in a format that its driver does not copy from the one Tessera used.
- A reload while animations were being compressed could clear a list that the background thread was still using.
- `everythingOnGpu`: the edges of animated textures could darken from afar, as parts of a frame without anything visible were
  black instead of the colour that the mip levels give them.
- Up to Minecraft 1.21.10, atlases with animations that stay uncompressed took 16 MB of video memory each for their frames,
  however few they had. It is as much as they need now: for vanilla's particles and GUI 0.1 MB instead of 32.
- Memory that was not given back: up to Minecraft 1.21.10, the frames kept in video memory while an atlas was still being
  compressed stayed there after it was; `groundTransitions` kept the last world in memory after it was left, and its 8 MB of
  video memory after it was turned off, as `variedTextures` and `fasterEntities` did with theirs; the threads that build the world kept
  colours of worlds before; and what the GPU encoders, `mipStreaming` and `entityMipmaps` had made was lost when they failed to start.
- A native encoder that failed on one entity texture (`compressLooseTextures`) turned off the compression of everything. That texture
  is encoded in Java now, as atlases and frames were already.
- `everythingOnGpu`: without memory for the copy that goes to the disk cache, the game ended in its "Out of Memory" screen and nothing
  was compressed on the GPU any more. The atlas is used and only not kept on disk.
- Some graphics drivers only find out that they have no memory when it is written to. Atlases uploaded in pieces, the frames of
  animations and the textures of `mipStreaming` are now looked at once there, and go the simpler way if the driver did not take them.
- `mipStreaming` asked for a part of a texture that could not be read again and again, with a line in the log each time. After three it
  goes back to whole textures. An entity texture that could not be read back was given up at once; it is tried once more.
- `fasterWorld` turned off left on what it does for particles, for the ambient particles of biomes and for the colours of the sky and
  the fog. A crash in these also turned nothing off.
- An error while another mod asked for the buffers of a section could end the game. The sections are drawn the game's own way now.
- A `cacheDirectory` that is no name for a directory, as `a?b` on Windows, ended in an error with every atlas. The usual one is used.
- With Embeddium the game ended as its video settings were opened, on 1.20.2 to 1.20.6 (0.5.5-beta.2 only): it could not take the name of
  Tessera's banner in the jar.
- Tessera's settings never showed within Embeddium 1.0 (1.21.1 to 1.21.4, 0.5.5-beta.2 only): each page and group of options needs a
  name of its own there, and all that said so was a line in the log.
- Another mod that keeps the game going after an error in the middle of a frame could leave the next one with the buffers or biomes
  of the last.

## [0.5.0] - 2026-12-22

### Added

- `everythingOnGpu` (off, very experimental): the GPU does all of Tessera's work. Fragment shaders encode every atlas,
  and with `compressLooseTextures` the textures outside them, from the texture the game uploaded, with the game's own mip
  levels, into BC1, BC7 or ASTC 4x4, and the blocks go to the compressed texture without leaving the GPU. It decodes and
  checks its own result, encodes every animation frame and blended step once, and shows them by copying blocks within the
  GPU. The CPU assembles, encodes, hashes and stores nothing. On vanilla's blocks it is as close as the CPU encoder
  (BC7 37.0 dB against 36.6, BC1 30.1 against 30.1; ASTC 34.9). It needs OpenGL 3.2 only, no compute shaders, and turns itself off,
  leaving the work to the CPU, if the check fails or the driver reports an error. An NVIDIA T4 encodes a 4096x4096 atlas
  with its mip levels to BC7 at the default quality in 0.7 s, in slices of at most 16 ms, and to BC1 in 0.12 s. The
  self-test makes sure that the CPU encoded nothing.
- `animationsInShader` (off, very experimental): the shaders that draw the blocks play their animations, as game engines
  play flipbooks. Every frame is in the block atlas from the start, compressed and cached like any other texture; the
  shader looks up which animation a texel belongs to and where its current frame is, and blends it with the next one
  where the texture asks for it. Each tick sends a table of about 2 KB instead of frames: nothing is uploaded or
  copied, no blended frame is encoded or kept, and the images of animated sprites can be freed. It works with formats
  and sprites that frames cannot be written into (ASTC, 18x18 cells). The game's shaders are rewritten as they are
  compiled, and Sodium's. Up to Minecraft 26.2, with the native library, not on macOS; off while a shader pack is in use
  and with Kerria, Nvidium or Embeddium installed. The self-test draws the whole atlas through rewritten shaders and
  checks every texel.
- One settings screen for both loaders, opened from NeoForge's mod list too: what the textures take now, presets
  (Balanced, Best Looks, All GPU, Least Memory), options grouped by what they do, a Cancel button, what closing it will do, and
  the size of the disk cache with buttons to open its folder and to clear it. An option that does nothing as things are
  is locked and says why: with Kerria installed, those of animated textures name it.
- `releaseSpriteMipmaps` (on by default): frees the mip levels the game keeps in RAM for every static sprite after
  uploading its atlas, which nothing in the game reads again. 2.5 MB in vanilla, 23 MB with a 128x pack of the blocks.
- `releaseSpriteImages` (off): the full-size images too, 9 MB more in vanilla and 70 MB with that pack. Not those of items,
  which item models are made from (on NeoForge even while playing). Some mods read the others after loading.
- `compressLooseTextures` (off, experimental): also compresses the textures of entities and the title screen's
  panorama, to a quarter of their VRAM. With every vanilla entity loaded, those textures go from 33.3 to 13.4 MB. The
  self-test loads them all and compares each with its file.
- `trimAtlases` (off, experimental): cuts the empty part off atlases. A 128x pack's block atlas goes from 8192x4096 to
  4544x4096.
- Settings that trade something for better looks, all off (or at the balanced value) by default:
  - `compressionQuality` goes up to 8: bc7enc also tries the partitions it normally skips, the closest result is chosen
    by the texels that can be seen, and each block is refined bit by bit. 0.3-0.4 dB above the default on most vanilla
    atlases, in 7 to 9 times its encoding time, on the first launch only.
  - `highQualityOpaqueAtlases`: BC7 (or ASTC 4x4) instead of BC1 (or ASTC 6x6) for atlases without partial transparency,
    for twice their VRAM. Vanilla's paintings go from 28.7 to 36.9 dB.
  - `animationMemoryMb` (32): what the blended steps of an atlas's animations may take in memory (see Changed).
  - `animationFramesInVram`: the experimental GPU frame bank without `gpuCompression`, which still turns it on. Its limit
    is twice `animationMemoryMb` when that is more than 64 MB.
- The disk cache keeps the encoded animation frames too, under a digest of the images and timings they come from. Every
  launch after the first reads them (about 20 ms for vanilla's, 0.1 s for a 128x pack's) instead of encoding them again.
- Native test `bc7enc_simd_test` (`-DTESSERA_BUILD_TESTS=ON`): bc7enc with its SIMD loops against bc7enc without them.
- `vramBudgetAuto` (off by default): takes the VRAM budget from the GPU, three quarters of its dedicated VRAM (NVIDIA)
  or of the free VRAM at startup (AMD), and the configured `vramBudgetTargetMb` where the driver does not say. F3 shows
  the VRAM Tessera uses against the budget and where the budget comes from.
- `compressGuiAtlas` (off by default, experimental): also compresses the GUI atlas. Its fully transparent texels are
  set to 0 instead of bled, and after encoding every BC7 block that holds one is decoded (a pure-Java BC7 decoder,
  checked bit for bit against the native one on every mode); where one does not come back as exactly 0, the block is
  encoded again with one endpoint at 0 (mode 6, 5 or 4, whichever fits the visible texels best). The crosshair, which
  inverts the colour behind it by the sprite's RGB, stays clean. On vanilla 1.21.11, 138 of 65536 blocks are
  re-encoded, every one of the 90723 transparent texels decodes as 0, and the GUI keeps 41.5 dB; the self-test checks
  it. With ASTC the GUI atlas stays RGBA8888. Animated GUI sprites keep the usual per-frame path.
- `gpuCompression` (off by default, marked experimental in its tooltip and in the log): the switch for encoding BC7
  on the GPU. It needs compute shaders, image load/store, shader storage buffers, `glCopyImageSubData` and BC7
  (OpenGL 4.3; never on macOS), checked on the render thread. Before a GPU encoder may touch an atlas it has to pass a
  startup check: it encodes a fixed test image, the native decoder decodes it, and it must come back the right size,
  above 30 dB PSNR and with no cutout texel on the wrong side of the alpha threshold. F3 shows which encoder BC7 goes
  through, and why not the GPU when it was asked for.
- A BC7 compute-shader encoder (`ComputeBc7Encoder`, `bc7_encode.comp`, GLSL 4.30): modes 6 and 5 for every block,
  modes 1 and 3 (opaque) and 7 (alpha) on the best two-subset partitions by PCA residual. Lines are fitted by PCA,
  quantized with every p-bit choice and refined twice by least squares; no index may move a texel across the cutout
  threshold, and opaque texels are steered to stay at 255. On the vanilla atlases it is within 0.2 dB of the CPU
  encoder's default preset (above it on items and particles). Texels and blocks go through shader storage buffers,
  the program and buffer bindings are restored, and large images are split into dispatches of 65536 blocks. It runs
  in the startup check, and with `gpuCompression` on and the check passed it encodes the BC7 atlases (every mip
  level) while the game loads. A compression thread hands the encode to the render thread through Minecraft's task
  queue and waits (the render thread never waits on compression, so this cannot deadlock); each result is
  spot-checked on the CPU (256 blocks decoded natively, no cutout texel flipped, above 24 dB) before it is used, and
  a failed check sends that image to the CPU. An exception or a 30 s timeout turns the GPU path off for the session.
  Animation frames stay on the CPU: a GPU encode holds the render thread until its result is read back. GPU-encoded
  chains are cached apart from CPU ones (tag `g`). Self-test on llvmpipe: every BC7 atlas through the GPU, none sent
  back, sprite PSNR level with the CPU encoder, no GL errors.
- An experimental GPU frame bank for animations, with `gpuCompression` on: the compressed blocks of each frame drawn
  are put once in VRAM pages of the atlas's own format (2048x2048, up to 64 MB per atlas), and drawing that frame
  again is a `glCopyImageSubData` from the bank into the atlas instead of a `glCompressedTexSubImage2D` that sends the
  blocks from the CPU every tick. A bank that fills up starts over, and one that keeps filling up turns itself off;
  regions that are not whole 4x4 blocks are uploaded as before. F3 shows the bank's VRAM. Self-test (1.21.11 Fabric
  and 1.21.1, setting on): every animation upload goes through the bank, frames check out, no GL errors.

### Changed

- BC1 is encoded by [icbc](https://github.com/castano/icbc) (MIT) instead of rgbcx: at the default quality it is closer to
  the original (30.51 dB against 30.38 on vanilla's blocks, 35.35 against 35.16 on a high-resolution pack's) in a third to
  the same time, and as close as rgbcx's slowest level in a tenth of its. The native library is 280 KB smaller (Linux
  x86_64). BC1 atlases in the disk cache are encoded again once.
- `gpuCompression` uses the BC7 encoder of `everythingOnGpu`, which also tries three subsets per block.
- Less work on the render thread and less memory while atlases are compressed. Self-test, 1.21.1, vanilla textures, 4
  cores with software OpenGL, median of three launches: what Tessera takes from the render thread over the first
  resource load goes from 257 to 61 ms, and from 338 to 60 ms with the atlases in the disk cache. With a 128x pack of
  the block textures: an animation tick from about 9 ms to under 1 ms, the frame precode from 18.4 s to about 4 s, and
  the game's peak memory from 3.9 to 2.2 GB. The encoded blocks are the same, bit for bit. In detail:
  - Every distinct 4x4 block of an image is encoded once per thread and copied for its repeats (four in five blocks of
    a vanilla atlas are one), threads take block rows as they get free instead of a fixed share each, and bc7enc is
    skipped for a block bc7f already encoded exactly. bc7enc's three hottest loops have SSE2 versions
    (`native/bc7enc_simd.h`, called through a small patch). BC7 encodes take a half to a seventh of the time.
  - The work around the encoders moved to the native bridge (ABI 4): the atlas fingerprint and assembly, read straight
    from the sprites' own memory; the mip chain, built in place after the base level; the alpha bleed, done on each
    block as it is read; BC1's one-bit alpha; and the animation frames. It runs once per reload, before the JIT has
    compiled the Java versions, which took 200 ms for the mip levels of a 1024x1024 atlas that native code does in 2.
    The Java versions stay as the fallback, and tests compare both.
  - The assembled atlas and its mip levels live in one allocation, freed as soon as the atlas is encoded. They used to
    take three, which only a garbage collection gave back.
  - Up to 1.21.10, the pixels of a blended animation frame are no longer built. The game blended every pixel of every
    interpolated sprite each tick, and Tessera hashed the result to find its blocks; now they are found by frame and
    progress before that work starts, as on 1.21.11+.
  - Animation frames are built and encoded a few megabytes at a time. All of them used to be in memory at once: 0.6 GB
    for a 128x pack. Where every blended step would take more than `animationMemoryMb` encoded, a transition is blended
    in fewer steps (256 down to 8) until they fit; vanilla's textures and packs up to 32x keep them all by default.
  - Up to 1.21.10, animations hold their current frame while the frames are being precoded, as on 1.21.11+.
  - The native bridge and the disk cache's codec are loaded on a background thread while the game starts. Loading zstd
    alone held the render thread for about 0.1 s on the first atlas served from the cache.
  - Tessera no longer counts near-duplicate sprites (see Removed), which compared every pair of sprites on the render
    thread.
  - The first launch after updating encodes every atlas again: the fingerprint is another one.
- Needs Celeris 0.3.2 or newer. 0.3.1.1 was built with JNI names Java cannot link, so its native zstd never loaded:
  the disk cache fell back to deflate, could not read entries written with zstd and encoded those atlases again.
  0.3.2 also lets the atlas work share Celeris's workers with other mods' runs instead of doing it alone.
- Atlas fingerprinting and assembly write each padded sprite row with one bulk copy instead of a store per texel, and
  fold the row's alpha with two integer ops per texel. That code runs once per reload, mostly before the JIT compiles
  it, where the per-texel stores took 8 s of worker time over one reload in a profile. Output is unchanged.
- Atlas fingerprinting and assembly split sprites into parallel chunks by texels as well as by count: a chunk closes
  at 16 sprites or 128x128 texels, so atlases of a few large sprites, which were one chunk done by the calling thread
  alone, spread over the workers too. Fingerprints and cache keys are unchanged.
- A freshly encoded atlas is written to the disk cache on a task of its own, after it is handed back for upload, so
  the upload no longer waits for zstd (about 1.8 s over a resource pack change in one profile).
- GPU BC7 encodes no longer hold the render thread until the GPU is done: a compression thread now advances the
  encode in steps, one every couple of milliseconds, each one reading back the slices whose fence has signalled and
  queueing at most two more, with the texels uploaded band by band. Frames keep coming while the GPU works. One image
  is on the GPU at a time; while it is busy the other compression threads encode on the CPU, so both work at once.
  A job with no progress for 30 s turns the GPU path off, as a stuck encode did before.
- Load-time work Tessera does in Java is split over Celeris's shared worker threads, with the calling thread working
  alongside: the atlas fingerprint and the copy of its sprites (both on the render thread), the alpha bleed and the
  mip levels of large images, and building and hashing every precoded animation frame (one sprite per chunk, taken
  back in sprite order, so the result does not depend on the threads). When another mod holds those threads, the
  work runs on the calling thread as before. The fingerprint now digests each sprite separately, so the first launch
  after updating misses the whole-chain cache once.
- Assembling an atlas writes each sprite straight into its place in the atlas, in parallel over Celeris's worker
  threads, and fingerprints it there for the near-duplicate count. It used to copy every sprite into a packed buffer,
  copy that buffer again, fingerprint the sprites one after another on the render thread and copy them into the
  atlas a third time. The alpha shape of each sprite, which nothing read, is no longer worked out
  (`NativeFamilyDetector` is gone).
- From 1.21.10 on, sprite pixels are read a row (or a whole image) at a time from the image's memory, which already
  holds them as RGBA, instead of one checked call and a channel swap per pixel: the atlas copy, its fingerprint and
  the animation precode snapshot.
- The mip box filter averages whole texels in integer registers, two channels at a time, with the same rounding.
  It went through Celeris's vector operations on float rows, which without `jdk.incubator.vector` ran as several
  scalar passes per row.
- 1.21.11+: while an atlas's animation frames are being precoded, its animations hold their current frame instead of
  encoding each frame they show on the render thread, the stutter after every resource reload. Once the precoded
  frames are in, every animation is drawn again from them.
- The pixel unpack state is reset only before the first frame of a tick written from the CPU. Frames copied from the
  GPU frame bank do not read it, so a tick served entirely from the bank skips the reset.
- Animations cost the render thread about an eighth of what they did on 1.21.11+ (self-test, vanilla block atlas:
  4.5 ms per tick down to 0.6 ms, the largest tick 9.5 ms down to 4.1 ms). Every interpolated frame used to be
  rebuilt texel by texel and hashed each tick only to find its blocks in the content cache; now its content key is
  remembered by frame and progress (recorded by the precode, and by the first draw of a blend the precode missed), so
  a known blend is a map lookup. The padded-region texel mapping is worked out once per frame and level instead of
  per texel (also cuts the background precode from 3.3 s to 2.2 s), and frames encoded on the render thread go
  through the native encoder at preset 0 (bc7f) instead of the pure-Java one.
- Background results (precoded frames, best-quality keyframes) reach the render thread through Celeris's lock-free
  `AsyncResultQueue` instead of a `ConcurrentLinkedQueue`; an overflow queue keeps anything that does not fit.
- Animated sprites no longer bind the atlas, reset the pixel unpack state and drain the background results one sprite
  at a time: that is done once per atlas and tick (about an eighth of what animations cost the render thread in a
  spark profile on a real GPU).
- F3's Tessera lines are rebuilt once a second, or as soon as the compression stats change, instead of every frame.
- The self-test reports everything animations cost the render thread per tick, not only the encodes, and how many
  blends were found by frame and progress, and how many compressed uploads a tick makes.
- The smallest mip levels of animated sprites (those past the last level where sprites own whole 4x4 blocks) are
  patched, encoded and cached on a background thread ("Tessera animation worker") and handed back as finished uploads,
  so the render thread no longer encodes any animation frame (self-test, vanilla block atlas: about 500 encodes per
  200 ticks down to none). Those levels follow a few ticks behind, which only shows at a distance. The self-test
  reports that thread's patches, encodes and time per tick.
- Those smallest levels are sent to the worker every 8 ticks, one frame per sprite (the latest), instead of every
  tick; the thread keeps each level's compressed blocks, writes the patched rectangles into them and the render
  thread uploads, per level, the band of block rows that changed: one call where there were dozens of small uploads
  or bank copies (self-test, vanilla block atlas: 165 compressed writes per tick down to 125, half the patches). The
  self-test reads those levels back and checks them against their copies. Only the runs of rows that changed are
  sent (runs up to 4 block rows apart go as one), not every row between the first and last, and the buffers those
  bands are staged in are reused instead of allocated and zeroed for every band, which was most of that thread's
  time in a profile with a modded block atlas. Patches take the fastest preset (bc7f alone, `compressionQuality` 1 at
  most; a level's first, whole encode keeps the atlas's): the worker's time per tick is less than half, with the
  levels' PSNR against their copies unchanged in the self-test.
- Animations use one background thread instead of two ("Tessera animation encoder" for precodes and best-quality
  keyframes, "Tessera animation mips" for the smallest levels): it starts when there is work and stops after 30 s
  without any.
- A sprite's region is not uploaded again at a mip level that already holds the same blocks (cached blocks are never
  changed, so the same buffer means the same content), as with blends that come out identical at the smaller levels;
  the self-test counts these. Each sprite's frame no longer allocates its texel maps unless its blocks have to be
  built.
- BC7 is encoded by bc7f (Basis Universal's real-time BC7 encoder, which uses the whole format) and, from
  `compressionQuality` 2 up, also by bc7enc: each 4x4 block keeps whichever decodes closer to the source. On the vanilla
  atlases the default preset is 0.15-1.5 dB PSNR above the old encoder at any of its presets, and 2.5-4 times faster
  on four cores.
  `compressionQuality` 0 and 1 are bc7f alone (one atlas in a few milliseconds). Fully opaque blocks keep alpha 255
  (bc7f's mode 6 p-bit optimisation is off). Cache entries from the old encoder are not reused (`v3`).
- The native BC7 and BC1 encoders run on every core: the bridge splits each image into bands of block rows. Until now
  they ran on one thread (the upstream loops are OpenMP, which the bridge was never built with), whatever the comments
  said. Images under 1024 blocks (animation frames, small mip levels) stay on the calling thread.
- bc7enc_rdo is vendored down to its block encoders and BC7 decoder (no `rdo_bc_encoder`, `ert`, `utils`), without
  the patch; basis_universal's transcoder module is a new `[vendor.*]` entry.

### Removed

- The `dedupSimilarityThreshold` setting and the near-duplicate count behind it. It never merged any sprite: all it
  changed was a line in the log. Settings files that still have it are read as before.

### Fixed

- Compressed atlases have the game's own mip levels. Tessera used to average the texels itself, but the game does more:
  it keeps leaves and other cutout textures from thinning out with distance, and from 1.21.11 on a pack can choose how
  the levels of each texture are made. On 1.21.11 the block atlas's levels go from 16-27 dB away from the game's to
  35-50 dB, which is what BC7 leaves. The self-test compares every level with the game's.
- Fabric, from Minecraft 26.2 on: the settings screen crashed the game when a section was opened or it was closed, as
  the game shows screens in another way there.
- NeoForge 21.5 to 21.8 (Minecraft 1.21.5 to 1.21.8): other mods were never detected, as the way Tessera asked for them
  does not exist there.
- From 1.21.11 on, water, lava, fire and every other animated block stood still with mipmaps off: the game then packs
  sprites in cells of 18x18, and compressed frames are written in whole 4x4 blocks. Such an atlas is now left as
  RGBA8888, and so is any other with an animated sprite that is not made of whole blocks (the particle atlas, for the
  18x18 frames of `vibration`). The self-test has a round without mipmaps.
- 1.21.2 to 1.21.4: blended animation frames follow the formula of those versions, alpha included, instead of 1.21.1's.
- A reload stops the encoding of the previous atlas's animation frames instead of waiting for it to end.
- The native bridge carries on with the threads it has when the system refuses another one, instead of ending the game.
- Fabric: the first start after an update that adds settings no longer loses the ones declared after them. The file was
  written again before every setting had been read, so the next start found `vramBudgetTargetMb`, `vramBudgetAuto`,
  `cacheDirectory` and `showExtendedDebugBreakdown` at their defaults.
- An atlas still being encoded when `compressionQuality` changes is kept in the disk cache under the quality it was
  encoded with, not the new one. One the GPU encoder left halfway is not kept.
- Uploading one atlas again no longer drops the encoded animation frames of all the others, nor a precode still running
  for them.
- Running out of memory while animation frames are precoded no longer leaves the animations of 1.21.11+ frozen.
- The unpacked native library is reused only if its bytes are the ones in the jar. Only its size was compared, and the
  temporary directory may be shared with other users.
- Severe FPS drops on Intel integrated GPUs (Intel UHD) with `compressAnimatedAtlases` on: their drivers stall on the
  small compressed uploads each animation frame needs, leaving the GPU idle. Animated atlases now stay RGBA8888 on Intel
  GPUs (Arc excluded); `-Dtessera.compressAnimated=true` turns them back on.
- `vramBudgetTargetMb` was ignored on any GPU that reports its VRAM (three quarters of it was used instead), and the
  animation frame bank grew regardless of the budget. The configured value is now the budget unless `vramBudgetAuto`
  is on, and the bank adds a page only while the atlases and the bank fit in it (it starts over with the pages it
  has, or stays off).

## [0.4.0] - 2026-11-24

### Added

- Atlases with animated sprites (the block atlas) are compressed again, by default (`compressAnimatedAtlases`, on):
  `CompressedAnimationUploader`, `AnimationReader` and the `SpriteContents.upload` mixin are back. Every keyframe is
  precoded once in the background when the atlas is registered, and so is every blended step of the interpolated
  ones (up to 16384 per atlas), each mip level's frames stacked in one native encode, so the render thread no longer
  encodes them; only copying the sprites' images stays on it. The smallest mip levels (where a sprite shares 4x4
  blocks with its neighbours) follow frame starts only, not every blended step. On Fabric 1.21.11 the animation state is read through the access widener
  (`tessera-named-1.21.11.accesswidener`) instead of by name, which an intermediary-named production run would not
  find. Only BC1 and BC7 (4x4 blocks); with Kerria installed
  those atlases stay RGBA8888 and F3 shows their size. Frame 0 alone no longer decides BC1: every frame of an
  animated sprite must be opaque. A chain served from the disk cache rebuilds the deep levels' RGBA it needs for
  per-block frame patches.
- BC1 with one-bit alpha (`BC1A`, `GL_COMPRESSED_RGBA_S3TC_DXT1_EXT`) for static atlases without mip levels whose texels
  are all fully opaque or fully transparent: 4 bits per texel instead of BC7's 8, alpha exact. It starts from the
  native (or Java) opaque BC1 encode and refits only the blocks with transparent texels. Below 32 dB PSNR on the
  visible texels the atlas is encoded as BC7 instead, and that chain is cached under its own key.
- After uploading level 0, Tessera checks that the driver stored it compressed; atlases with immutable texture
  storage are left alone. Either way the atlas stays as vanilla uploaded it instead of being half compressed.
- Whole-atlas cache entries: a digest of an atlas's layout and sprite pixels keys its entire encoded mip chain in one
  file (`...-chain-q<quality>...`), so an unchanged atlas skips pixel assembly, mip generation, per-level hashing and
  encoding on the next launch.
- The native sources (bc7enc_rdo, astc-encoder) are pinned in `[vendor.*]` of `mod.stonecutter.properties.toml` and
  fetched by `bichal vendor` (bichal-build-logic), which CI runs before every native build; the `fetch.sh` scripts
  are gone and the bc7enc_rdo patches live in `native/vendor/patches/`.
- ASTC for ARM GPUs (Apple Silicon, Android): a `Target` per block format (BC1, BC7, ASTC 4x4, ASTC 6x6) with its
  own block size, `AstcGpuSupport` (`GL_KHR_texture_compression_astc_ldr`), and `AtlasFormats`, which picks BC1 / ASTC
  6x6 for opaque atlases and BC7 / ASTC 4x4 for atlases with transparency, from what the driver takes.
- ARM's astc-encoder in the native bridge (`nativeCompressAstc`, `nativeDecompressAstc`, ABI 3), built with NEON on
  arm64 and SSE4.1 on x86_64, and macOS (Apple Silicon and Intel) among the native platforms.
- A pure-Java ASTC encoder for platforms without the bridge (Android launchers). It refuses an image whose estimated
  PSNR is below 27 dB (4x4) or 24 dB (6x6), leaving that atlas as vanilla.
- `-Dtessera.formats=astc|bc` and the self-test properties `-PselftestFormats` and `-PselftestCompat`.
- Fabric builds for every Minecraft version (`<version>-fabric` nodes): settings in `config/tessera.properties`, F3 lines
  through mixins, `AtlasCompressEvent.addListener`, and a client self-test run (`:<version>-fabric:selftest`).
- `ModCompat`: Kerria detection (logged; Kerria and Tessera work on different atlases).
- `CompressionConsumptionTest`: GPU footprint of BC1 and BC7 against RGBA8888 and the time of one encode.
- `NativeBridgeSelfTest`: loads the bundled bridge, checks the ABI it reports, and round-trips a 67 x 37 gradient
  through encode and decode (decoded PSNR must be at least 30 dB).
- Native decoder export `nativeDecompressBc7`, used only by the round-trip test.
- `scripts/verify-jni-symbols.sh` and the Gradle task `verifyJniSymbols` (part of `check`): every `native` method
  must have an exported `Java_*` symbol, and every exported `Java_*` symbol must come from a `native` method.
- `scripts/check-no-binaries.sh`: fails when git tracks a native binary.
- `.github/workflows/release.yml`: release gate for `v*` tags (native build from source in Docker, glibc floor 2.17,
  JNI symbols, native test).

### Changed

- The VRAM budget is advisory, as its setting says: an atlas over it is still compressed (and a warning logged).
  Before, it was left RGBA8888, which takes two to eight times more than the compressed chain.
- Disk cache: only the whole-chain entry is written (per-level entries were a second copy of the same blocks); old
  per-level entries are still read. Entries are packed at zstd level 9 instead of 3.
- F3 no longer says "UNSUPPORTED (macOS)": macOS takes BC1 for opaque atlases, so the status follows what was
  compressed.
- The upload no longer assumes 4x4 blocks or OpenGL 4.3: level sizes come from the format's block size, and the GL
  debug group is only used where the context has it (macOS and OpenGL ES layers do not).
- The disk cache stores entries compressed with Celeris's codec (native zstd when loaded, deflate otherwise): 2668 KiB of
  blocks from a vanilla client took 307 KiB. The entry layout changed (`TSR3`); old entries are misses and get replaced.
- Animated textures stay RGBA8888: an atlas holding animated sprites is never compressed. The code that wrote animation
  frames as BC blocks is gone (`CompressedAnimationUploader`, `AnimationReader`, the `SpriteContents.upload` mixin).
- The format follows the content: an atlas whose texels are all opaque is stored as BC1, one with transparency as BC7.
- Native libraries are no longer committed. CI builds them per platform. Local builds without them use the Java
  encoder.
- JNI ABI is 2 (adds `nativeDecompressBc7`).
- The Linux x86_64 bridge is rebuilt from the fixed source in an Ubuntu 20.04 chroot. It requires glibc 2.14 at most,
  as before.

### Removed

- The committed binaries under `natives/` (linux-x86_64, linux-aarch64, windows-x86_64). The aarch64 and Windows
  libraries will be built by CI again; the Java encoder is used until a release includes them.

### Fixed

- A Fabric production client (intermediary names on 1.21.x) left every atlas uncompressed: the background executor,
  the GL id of a texture, the 1.21.1 pixel getter and the animation timeline were looked up by Mojang name only. Each
  lookup now tries the intermediary name as well; `selftestProd` runs the self-test with the remapped jar.
- Intel's Windows driver crashed when an atlas was compressed again after a graphics setting change: it applies the
  pixel unpack state vanilla leaves set (row length, skips) to compressed uploads. Tessera resets it before uploading.
- The JNI entry points were exported as `Java_com_bichal_*` and `Java_com_panzer_*`, but the Java class is
  `net.bichal.mods.tessera.compress.backend.JniCompressionBackend`. The committed binary did not load, so jars built from it
  used the Java encoder without an error. Released jars were not checked. Entry points are now `Java_net_bichal_*`.
