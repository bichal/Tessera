# How it works

- Every atlas is re-encoded after vanilla's upload, with its full mip chain, in the smallest format its content
  allows, including atlases that hold animated textures, such as the block atlas with water, lava and fire:
  - Each animation frame is **precoded**: when the atlas is compressed, every frame of every animated texture, and
    every blended step of the interpolated ones (prismarine, magma, sculk, command blocks...), is encoded once in the
    background, a few megabytes of frames at a time. From then on a frame change is a small upload of blocks already
    encoded. Up to 1.21.10, where the game blends these textures pixel by pixel on the CPU every tick, that work is
    skipped too. Only the smallest mip levels, where a sprite is a couple of texels and shares 4x4 blocks with its
    neighbours, are re-encoded when a new frame starts, on a background thread.
  - Blended steps take memory: about 2 MB for vanilla's textures, but some 100 MB for a 128x pack. Where they would take
    more than `animationMemoryMb` (32), each transition is blended in fewer steps, from 256 down to 8, until they fit.
    Vanilla's textures and packs up to 32x keep every step.
  - The frames are kept in the disk cache as well, under a digest of the images and timings they come from, so only the
    first launch encodes them.
  - Frames are written per 4x4 block, so atlases with animations use BC1, BC7 or ASTC 4x4, never ASTC 6x6. An atlas
    with an animated sprite that is not made of whole blocks stays RGBA8888, as the block atlas from 1.21.11 on when
    mipmaps are off.
  - With [Kerria](https://modrinth.com/mod/kerria-opt) installed, atlases with animated textures stay RGBA8888, since
    Kerria writes their frames as RGBA8888; Tessera compresses the rest. The `compressAnimatedAtlases` setting
    turns the frame path off.

  An atlas stays one texture: chunks, items, particles, Sodium and shader packs all sample a single texture per
  atlas, so its animated sprites cannot be moved to a second texture without changing how the game renders.
- The format follows the content and the GPU:

  | Atlas | PC graphics cards | ARM GPUs (ASTC) |
  |---|---|---|
  | all texels opaque | BC1, 4 bits per texel | ASTC 6x6, 3.56 bits per texel |
  | texels opaque or fully transparent, no mipmaps | BC1 with 1-bit alpha, 4 bits per texel | ASTC 4x4, 8 bits per texel |
  | any partial transparency | BC7, 8 bits per texel | ASTC 4x4, 8 bits per texel |

  BC1 with 1-bit alpha keeps alpha exact at half of BC7's size. It is checked after encoding: an atlas whose colours
  would fall below 32 dB PSNR is encoded as BC7 instead (and remembered in the cache). Mipmapped atlases never take
  it, because averaging a sprite's edge into its mip levels produces partial alpha.

  Where a GPU has none of them, the atlas stays as vanilla. Tessera checks the driver at startup
  (`GL_EXT_texture_compression_s3tc`, `GL_ARB_texture_compression_bptc`, `GL_KHR_texture_compression_astc_ldr`), and
  after uploading checks that the driver took the format; if not, the atlas stays as vanilla uploaded it.
- Encoding runs on a background thread, and so does the copy to the GPU (`asyncUpload`): it goes into a buffer the driver
  keeps mapped, with OpenGL 4.4, or a piece per frame. The render thread only makes the texture from the buffer.
- Fully transparent texels are colour-bled as they are encoded, so cutout and GUI textures get no fringes.
- Most of an atlas repeats itself: four in five 4x4 blocks of vanilla's are a copy of another one (empty space, flat
  colours). Each thread remembers the blocks it has encoded and copies the result for a repeat.
- The mip levels are the ones the game made for each sprite, so leaves are as dense from afar as in vanilla, or
  Tessera's own with `mipmapFilter` (see [Mipmaps](#mipmaps)). Without the native library, texels are averaged instead.
- Sprites that look alike are neighbours in the atlas (`arrangeAtlases`). On the smallest mip level a 16x16 sprite is one
  texel, and sixteen of them share a compressed 4x4 block; no format can hold sixteen unrelated colours in one. The game
  places the sprites of one size by name. Tessera gives them the same places in another order: it halves them along what
  they differ in most, colour or transparency, until sixteen are left, and then swaps sprites between similar groups while
  that helps. Bricks no longer look blue from afar. Textures whose colour changes as they are animated, such as fire, have
  blocks of their own: with each new frame, all sixteen of a block change a little.
- The work around the encoders (reading the sprites, assembling the atlas, its mip levels, the animation frames) is in
  the native library as well. It runs once per resource reload, before Java has compiled the same loops, and takes
  Java tens of times longer then. Where the library is not available the Java versions do it, with the same result.
- A content-addressed disk cache (`tessera-cache/`, size-capped, least-recently-used eviction) skips re-encoding
  unchanged atlases. Entries are stored compressed with Celeris (zstd), typically at about a tenth of their size.
  An atlas is keyed by a digest of its layout and sprite pixels: the whole encoded mip chain is one file, so a launch
  with nothing changed skips pixel assembly, mip generation and encoding.
- When something did change (a new mod, another resource pack), only that is encoded. After each atlas the cache lists its
  sprites, with a digest of their texels, as the derived data cache of an engine keeps every asset by itself. A block is
  encoded without looking at the others, so those of a sprite that an earlier atlas had are copied from there, wherever it
  was, to the same bytes. Another version of two textures in a 128x pack takes under a second instead of four.
- The native encoders (bc7f from [Basis Universal](https://github.com/BinomialLLC/basis_universal) together with
  bc7enc from [bc7enc_rdo](https://github.com/richgel999/bc7enc_rdo) for BC7, [icbc](https://github.com/castano/icbc) for BC1, ARM's
  [astc-encoder](https://github.com/ARM-software/astc-encoder) for ASTC) use every core and are loaded over JNI (no launch flags), bundled
  for Windows x86_64, Linux x86_64 and AArch64 (glibc 2.31+) and macOS (Apple Silicon and Intel). Anywhere else, or if
  they fail to load (Android launchers use bionic libc), pure-Java encoders take over. The Java ASTC encoder
  works as the GPU's does, below, and has 4x4 blocks only: about 33 dB PSNR on the block atlas, where astc-encoder gets 36.
- Those encoders go by how far each channel is off, which is not what one sees. BC7 draws the 16 texels of a block on
  one, two or three straight lines through the colours, and a grey pebble in brown dirt lies on none: it came out
  purple, and the brown specks of iron ore green, with an error that looked small. From `compressionQuality` 2 up,
  Tessera therefore measures every BC7 block the way the eye does, in OKLab with its colour axes counting double, and
  those too far off are encoded again by a search of its own over all of BC7's modes: about a quarter of the blocks of
  16x textures, one in fifty of those of 128x ones. Dirt goes from 38.5 to 44.9 dB with it, and what is left of the
  error is brightness rather than hue. The GPU's encoder (`gpuCompression`, `everythingOnGpu`) does not do this yet.

## Mipmaps

A mip level is a texture at half the size, for when it is drawn from further away. The game makes them by averaging 2x2
texels. With `mipmapFilter` Tessera makes them as game engines do when they import a texture:

- **In linear light.** Averaging the numbers in the file makes everything darker than it looks: a chessboard of black and
  white is as bright from afar as grey 188, not 128.
- **Weighted by alpha.** Invisible texels do not tint the edges of leaves or glass. They get the colour around them, for
  what blends texels later: filters and block compression.
- **With a wider filter.** 2x2 texels let detail through that the smaller level cannot hold, which shimmers, and lose some
  that it could. Mitchell looks at 8x8 texels, Kaiser and Lanczos at 12x12. At the edges the texture is mirrored, so no
  texel counts for more than another.
- **With the same coverage.** The share of a cutout texture that is drawn stays the same on every level: the alpha of each is
  scaled so that as many of its texels pass the shader's test as on the first one.
- **One frame at a time.** Nothing bleeds from one frame of an animation, or one sprite, into the next.

The levels replace the game's in the sprite itself, before the atlas is put together, so everything after that works with
them: compression, animations, `everythingOnGpu`, the disk cache, and atlases that are not compressed. From 1.21.11 on, a
texture whose `.mcmeta` names a `mipmap_strategy` other than `auto`, or a cutoff bias, keeps the game's levels.
The work is done natively, on the threads the game makes its own mip levels on.

The game gives an atlas as many levels as its worst sprite can be halved into whole texels: with one of 17x17 among a
thousand, no block has any. Tessera looks the sprites over before the atlas is laid out, and enlarges such a one until it can
be halved as often as the others, each texel to a square of the same (`evenTextureSizes`).

`fitToBudget` looks at their sizes too: if the atlas would not fit the VRAM budget, or the GPU, the limit for the largest
textures is halved until it does. All sizes are settled at once and tried out with the game's own stitcher, padding and gaps
included, before any image is touched. Neither setting takes mip levels from the atlas.

`maxTextureResolution` uses the same filter to make a texture smaller as it is loaded, before anything else has seen it. A
texture with only opaque and invisible texels stays that way.

## Texture filtering

A texture of its own can simply be given a bilinear or an anisotropic filter. An atlas cannot: the filter would blend the
edge of each sprite with whatever lies next to it. `textureFiltering` and `anisotropicFiltering` work inside the atlas:

- A small texture says which sprite each cell of the atlas belongs to, and where that sprite ends. In vanilla it takes 18 KB.
- The shaders, rewritten as for the animations below, look the pixel's sprite up once and hold every sample far enough
  inside it for the filter not to reach out, on each mip level by itself. No padding is needed, and nothing bleeds in.
- The samples are the GPU's own bilinear ones, through a second binding of the atlas: one per pixel up close, two between
  mip levels. `smooth` moves the coordinate towards the middle of the texel, so that only the last pixel before its edge
  is blended. `bicubic` reads 4x4 texels up close, and cuts off what overshoots.
- `anisotropicFiltering` works out the ellipse the pixel covers on the texture. The mip level comes from its shorter axis, and
  as many samples as it takes, up to the setting, are spread along the longer one.
- A sample counts as much as it can be seen, so the invisible texels of leaves do not darken their edges. A cutout texture
  is drawn where at least half of the pixel is there, whatever the shader's own threshold.
- The atlas is told apart from other textures the same shaders draw by its size. It gets up to 64 more rows for that.

From 1.21.11 on the game has a Texture Filtering option of its own. Where a sprite is filtered by Tessera, that one is not
used.

### Entities

The game gives the textures of mobs, armor and other entities no mipmaps, so what is far away flickers. With
`entityMipmaps` they get some as they are loaded, made like those of blocks, down to where the head of a mob is two texels
wide. The rewritten shaders do the filtering texel by texel, whatever the game says about the texture. After the last level
there is one more of a single colour, by which the shaders tell such a texture from others.

Skins, maps and other textures made while playing stay as they are. So do chests, beds, signs, banners and the like, which
have atlases of their own.

## Block surfaces

The rewritten shaders of [Texture filtering](#texture-filtering) can do more with a block's face than read its texture. Each
pixel works out where in the world it is, from the camera and its own depth, and with that which block and which face it belongs
to. The game's vertices need not say so, and neither do Sodium's, so it is the same with both.

- **`surfaceRelief`**, 1 to 4: the dark texels of a texture lie lower than the light ones, by up to that many 32nds of
  a block. Engines call it silhouette parallax occlusion mapping: the line of sight is followed into the surface until
  it meets something, or until it leaves the block for the air next to it, so the outline of a block has the relief
  too. Up to 32 texels per block every texel is a column of its own, with walls, so pixel art stays pixel art; finer
  textures are smooth. It is flat again where a texel is about a pixel wide, and only opaque textures that do not move
  have it.

  **It can be very inaccurate.** A texture only has colours, and the depth is guessed from them: a dark spot becomes a hole and
  a pale one a bump, whether that is what was painted or not. `tessera_textures.json`, below, can put single textures right. The
  edge between two faces that are both in view stays straight, and so does an outline next to anything but air or plants.
  `reliefOutlines` turned off leaves every outline straight, which spares the graphics card the pixels behind it.
- **`variedTextures`**: gravel, cobblestone, stone, dirt and other textures without anything to recognise look
  different from block to block, and there is no seam. Turning them, as the game does with dirt, sand or stone, cuts
  through all that lies on the edge of a block and has the light fall from another side. Here the texture stays as it
  is, which fits together, and patches of it, in the middle of each block and over each corner, show it shifted, one
  of four ways each. Where a patch ends is worked out when the textures are loaded, as tools do that make a texture
  tile: it is the minimum cut, the way around through its texels along which the two differ least. The textures that
  the game turns are laid the same way up again. One that does not fit together itself, or that no cut would do for,
  is left as it is; if a resource pack still shows cuts, turn the setting off.
- **`groundTransitions`**: grass, dirt, sand, stone and the like run into each other over the block's edge. Of the two, the texture
  that lies higher at that texel is drawn, the less so the further it has come over. Both sides ask the same question, so
  they meet at the edge. A map of 128x64x128 blocks around the camera tells the shaders what lies next to what, for the outlines of
  `surfaceRelief` too; a few sections of it are written per tick.

No resource pack has to be made for it. One can say more, though, in `assets/<namespace>/tessera_textures.json`, and so can a mod:

```json
{
  "varied": ["minecraft:block/gravel"],
  "inverted": ["minecraft:block/bricks"],
  "flat": ["mod:block/machine_*"],
  "ground": {"minecraft:grass_block": "minecraft:block/grass_block_top#grass"}
}
```

`inverted` textures have their light texels at the bottom, such as the joints of bricks. `ground` has the texture of a block's
top; `#grass` gives it the biome's colour, and `""` takes a block off the list.

## Mipmap streaming

A block of a 512x pack shows all of its texels only from closer than two blocks, and few blocks are that close. With
`mipStreaming` the texture of the block atlas starts at the mip level where most sprites are 64 texels wide, or one before
it where smaller ones are in the same atlas. The levels before that wait in a file, and a pool of `streamingPoolMb` has
those of the sprites that are near:

- Every few ticks the vertex shaders note the sprites of the vertices that are close enough to need more detail, in a
  buffer that is read back once the GPU is through. Nothing has to know about models or other mods, and the fragment
  shaders stay free of it: writing there would keep the GPU from skipping what is hidden. While you move ahead, they also note
  what will be near in three quarters of a second, so that it is there in time. It comes after what is near already.
- What is missing is read from the file in the background, the nearest first, and at most 8 MB of it per tick go to the
  GPU. New detail fades in. What was seen longest ago makes room.
- The shaders of [Texture filtering](#texture-filtering) read a sprite's first levels from the pool and the others from the
  atlas.

Animated textures have no more detail than the atlas has. An atlas is left whole when all of its detail would fit in the pool.

## Animations in the shader

Normally the game writes the current frame of every animated texture into the atlas, and Tessera does the same with
compressed blocks. `animationsInShader` does it as game engines such as Godot, Unreal and Unity play flipbooks:

- When the block atlas is laid out, it gets room below its sprites for every frame of every animation. The frames are
  compressed with the rest and come from the same disk cache entry. In vanilla that is 565 frames in 320 more rows.
- A small texture says which animation each cell of the atlas belongs to, and another one, of two rows, where that
  animation's frame is now, where the next one is and how much of it to blend in. Only the second one changes, once per
  tick. It is written into four copies in turn, so that the GPU never waits for one it is using.
- Tessera adds a few lines to the game's shaders as they are compiled, and to Sodium's: before sampling the atlas they
  look the texel up, and move the coordinate to the frame. The mip level still comes from the original coordinate, so
  edges stay clean. Other textures drawn by the same shaders are told apart by their size.
- The game blends the frames of some textures only, those that ask for it. With `smoothAnimations` the shader blends all of
  them. As frames are never encoded together, it costs no memory.
- Intel's integrated GPUs, where `compressAnimatedAtlases` alone does nothing because their driver stalls when frames are
  uploaded into a compressed texture, can use it: no frame is written. On an Iris Xe the uploads left 12 frames per second;
  with the shaders, or with the frames copied from VRAM (`animationFramesInVram`), it runs as fast as with nothing compressed.
- The game's own coordinates still point at the sprite's place, which holds its first frame. A shader Tessera does not
  see, from another mod, draws that one.

## Split animations

With compressed blocks, what moves is what costs: every frame has to be encoded, kept somewhere, and copied into the atlas in each tick.
`splitAnimations` takes it out of the way. The block atlas becomes two textures:

- **What stands still**, compressed as if nothing in it moved, in the smallest format its content allows. It is never written to again.
- **What moves**, in a small texture of its own, uncompressed, as the game has it. It has only what is shown now: one place
  per animated texture, and a second one for the next frame of those that are blended. In vanilla the 51 animations of the blocks take
  0.16 MB this way, beside 0.7 for the rest of the atlas, however many frames they have.

The shaders tell which of the two to read, as with `animationsInShader`, and blend the frames. When a frame comes up it is sent once, straight
from the image the game keeps of it. So:

- No frame is encoded, on the CPU or the GPU, nor kept in VRAM, in the disk cache, or in RAM beyond the image the game itself keeps. The first launch with a new pack has less to do.
- No frame is ever written into a compressed texture. That is what the driver of Intel's integrated GPUs stalls at.
- Animated textures have their exact colours.

| | Frames in VRAM | Per tick | Encoding |
|---|---|---|---|
| Neither | with `animationFramesInVram`, as they come up | Blocks uploaded or copied for each new frame | Every frame, once |
| `animationsInShader` | All of them, compressed, in the atlas | A table of some hundred bytes | Every frame, with the atlas |
| `splitAnimations` | The one shown, and the next if it is blended, uncompressed | That table, and each new frame's texels | None |

It needs what `animationsInShader` needs and has its limits: a shader Tessera does not see draws the first frame. If both are on, this one is used.
Filters such as `textureFiltering` leave the animated textures as the game draws them, as they are no longer in the atlas.

## Everything on the GPU

With `everythingOnGpu` textures are compressed where they already are:

- The game has just uploaded an atlas, with the mip levels it made itself. A fragment shader reads a 4x4 block of it and
  its output, a pixel of an integer texture, is that block's bytes: BC1, BC1 with one-bit alpha, BC7, or ASTC 4x4. The
  pixels go to a buffer on the GPU, and the compressed texture is made from that buffer.
- The encoders are Tessera's own: a cluster fit for BC1, modes 0 to 3 and 5 to 7 for BC7, and for ASTC one colour
  line per block, one with its alpha apart, or two, each for its part of the block. On vanilla's blocks they come out as close as the CPU's at the same `compressionQuality`, or a little closer, and
  opaque texels stay opaque.
- Which format an atlas gets depends on its alpha. The GPU is asked: it draws the texels under the sprites that are not
  opaque, and those that are partly transparent, and an occlusion query says whether there were any.
- Every band of blocks is checked right after it is encoded. The GPU decodes it, as it will when the game draws it, and a
  shader adds up how far it is from the original, and how many texels ended up on the other side of the cutout threshold.
  Four numbers per band come back. A driver that gets a shader wrong is found out before the atlas is used: the option
  turns itself off, and the CPU compresses that atlas and the rest.
- Once an atlas is in use, its blocks are read back a megabyte at a time and written to the disk cache in the background. With
  the native library, the next start finds them there after a look at the sprites, which takes a few milliseconds, and
  encodes nothing but the animations. Blocks the CPU encoded in an earlier start serve too.
- Every frame of every animation is encoded once, and so is every step of those the game blends, into a buffer that stays
  on the GPU (about 2 MB in vanilla). Showing one copies its blocks from there into the atlas. If the steps would take
  more than `animationMemoryMb`, they are blended and encoded in the tick that shows them. Together with
  `animationsInShader`, not even that is left: every frame is in the atlas.
- All of it is done in slices between frames, each as large as the GPU gets through in a few milliseconds. Until an atlas is
  ready the game draws the one it uploaded.
- It uses nothing beyond OpenGL 3.2, which the game needs anyway: GLSL 1.50, integer render targets, pixel buffers, fences.

## Drawing the world

Where the graphics card is not the limit, the frame rate is what the processor needs to tell it what to draw, and most of
that is the world: thousands of sections of 16 blocks, each frame. `fasterWorld` has the game do less of it. What is drawn
looks the same.

- **1.20 to 1.21.4**: each layer of each section has a vertex array of its own, which is among the slowest things to change in
  a driver, and only the buffer in it differs. They share one, and only the buffer is changed. The game also goes through all
  the sections in view once per layer; they are sorted into layers in one go. Needs OpenGL 4.3 or
  `ARB_vertex_attrib_binding`, so not on macOS. Where the driver has OpenGL 3.2 it goes further: 8x8x8 sections keep their vertices
  in one buffer, a region, and those in view are drawn with one call per layer. Before it is used, a few small meshes are drawn that
  way where nobody sees them and read back; if they come out wrong, the sections stay apart. They also do with terrain shaders of a
  resource pack and with mods that draw sections themselves.
  - Water, glass and the like have to be drawn from the farthest to the nearest. No line of sight enters a region again once it has
    left it, and each region it goes into is more regions away from the camera's, counted along the three axes. So the regions are
    drawn by that count, the largest first, and within each one its sections in the game's order. When the game sorts the quads of a
    section again, their new order is copied over the old one.
  - A vertex is stored relative to its region and not to its section, so the sum that places it on the screen is rounded at another
    point. Of the 409,920 pixels of a test picture about 180 change, most of them by one step of 255, at the edges of blocks.
- **All versions**: in every frame the game asks each section in view whether it has to be built again, and whether it has chests,
  signs or other blocks that are drawn like entities. `KnownSections` keeps both lists and only makes them again when a section was
  marked or built, or when other sections are in view. On 1.21.5 the second is left to the game.
- **1.21.6 to 1.21.11, and 26.1**: regions here too, drawn inside the game's own render pass with its own shader. Each region has
  one entry in the buffer of uniforms, where each section had its own. Sections that are still fading in are drawn apart, as
  they need their own time, and tripwire is left to the game. A mod that asks a section for its buffers gets them: the vertices
  are read back from the region first. From 26.2 on the game can draw with Vulkan, and its own way stays.
- **Both kinds of regions**: a side of a block that faces away from you cannot be seen. The graphics card finds that out, but only after
  working out where its corners are. The worker that builds a section puts its quads in order by the side they face, and only the
  runs of sides that can be seen from the block the camera is in are drawn: three of six for a section you are not inside of. Quads
  that are not flat along an axis, as those of flowers, are always drawn, and so is everything where a mod draws without perspective.
  The lists are made again when the camera goes into another block. With render distance 12 in a forest by a river seen from above, 61%
  of the corners are left, in as many draws as before.
- **26.4**: the game writes the list of draws of each layer again in every frame. `TerrainDraws` keeps it for as long as the same
  sections are in view with the same meshes, none is fading in, and nothing has moved in the shared buffers.
- **1.21.5 to 26.2**: the same vertex array and index buffer are not bound again for each section.
- **From 1.21.6**: most sections in view are air or solid rock, with nothing to draw. Each remembers it, so that the game
  need not load their meshes from memory to find out.
- **From 26.1**: where a layer lies in the shared buffers is only looked up for those there are, and in a map that takes
  fewer steps.

On a laptop with an RTX 4080, 1.21.1 at a render distance of 16 went from 487 to 717 frames per second with the first of these
alone, and the slowest 1% from 221 to 305.

### Building the sections

When a chunk arrives or a block changes, worker threads turn the blocks of the section into vertices. They share the processor with the
rest of the game, so this decides how soon the world is there, and how even the frames are while you fly.

- **Colours of biomes**, on all versions: grass, leaves and water take the mean colour of the columns around them, 25 of them unless
  *Biome Blend* says otherwise, 225 at most. The game adds them up again for each block. `BiomeBlender` works out 16x16 blocks at once
  with a window that slides over them: one row comes in, one goes out. The colour is the same, bit for bit, and a mod that changes the
  colours of a biome is still asked for each column.
- **Vertices**, on 1.21 and 1.21.1: the game asks for the same neighbouring block, its light and its shade many times over, each time through
  several layers of the chunk. `SectionMesher` unpacks the section and one block around it once, looks each of them up once, and
  writes a vertex in one step. It allocates almost nothing. A test builds sections both ways and compares them byte by byte.
  - Liquids, and models with code of their own, are still drawn by the game's or the mod's code.
  - Before it is used, Tessera looks at the classes of the game it stands in for. If another mod has changed one, as Create does, the
    game's code stays. So it does with the renderer of the Fabric API, which builds the sections there.

### With other mods

Sodium and its relatives draw the world with code of their own, which is faster still. With one of them there is nothing left
for this to do, and the setting is locked.

Up to 1.21.1 the game also asks the driver, each time it draws, where the textures of the shader go. A driver with a thread of its own,
such as NVIDIA's, has to finish all it was told before it can answer, about 30 times per frame. Tessera answers with what the game
found out when it loaded the shader, as the game does by itself from 1.21.2 on.

## Drawing the entities

Up to 1.21.4 the game draws each mob as soon as the next one needs another texture, and its shadow in between: with two hundred
mobs in sight, that is several hundred calls for a few thousand triangles. `fasterEntities` keeps what has the same render type
until all of them are there, and draws it with one call.

- Only what gives the same picture in another order waits: opaque types, which test the depth and write it, and what is laid over
  them without writing depth, such as shadows and glowing eyes. A mob whose layers lie on each other, as a villager's clothes do,
  has them drawn in its order. Translucent types, name tags and enchantments are drawn by the game in their place.
- An entity whose renderer draws by itself, past the game's buffers, is noticed, and what comes before it is drawn first.
- On 1.21 and 1.21.1, the vertices of boxes, quads, letters and particles are written into the buffer in one step instead of attribute by attribute.
  A test compares them with the game's byte by byte. With Sodium, which has its own way of writing them, this part is left out.
- From 1.21.5 on the game draws them together by itself, and what is left is writing the vertices: of quads, which dropped items are made
  of, on 1.21.5 to 26.1 and 26.4, and of boxes, which mobs and chests are made of, on 1.21.9 to 26.1 and 26.4. 26.2 and 26.3 have other
  buffers.

With 256 mobs in sight, the processor's time for a frame went from 3245 to 1648 microseconds, and with Sodium from 2668
to 1410.

What is translucent has to be drawn from the farthest to the nearest. The game sorts the numbers of the quads by looking up and
comparing two distances at a time; Tessera sorts the distances themselves, digit by digit. The order is the same, and a test holds
it against the game's. This is always on, except on 1.21.5 to 1.21.8 and with Sodium. For what is drawn in batches, such as dropped
items and texts, `fasterEntities` also reads the middle of each quad and writes its indices straight from and to memory, up to 26.1.
The game makes an object for each quad first, and writes six indices one by one. Batches that are in order already, as most of the
interface is, need no indices of their own.

## What the game does again in every frame

`fasterFrames` leaves out work of the game whose result is known, up to 1.21.4:

- Each time a shader is used, the game puts together the names of twelve textures (`Sampler0` to `Sampler11`) and looks them up in a map,
  though most shaders have two or three. Tessera keeps those the shader has in a list. The driver gets the same calls.
- The F3 screen measures and lays out each line letter by letter in every frame, and most lines have not changed. On 1.21 and 1.21.1
  their vertices are kept and copied. Animated text (`§k`) is drawn anew. What F3 says of the noise and the biome of a place is worked
  out when the camera gets to another one, and the driver is asked for its name once.

## What the game looks up too often

The game asks the world the same things in every frame, though they change 20 times per second at most. Tessera keeps the answers until the
next tick (`ClientTicks`). It does so with Sodium as well, and there is no setting for it.

- The colours of the sky and the fog are each mixed from the 6x6x6 biome cells around the camera, 432 lookups through chunks and
  their palettes. `NearbyBiomes` keeps the cells in a table, and the game mixes them for the exact place of the camera in every frame,
  as before. From 1.21.11 on the game also looks once per tick, and Tessera leaves it alone. The fog and the sky ask for the colour of
  the sky one after the other, and the second gets what the first one got.
- Some biomes have particles in the air, as those of the Nether do. To find out, the game takes 1334 blocks around the player in every
  tick and works out the biome of each that is not a full block. Biomes have uneven borders, so that takes 8 distances for each.
  `AmbientParticles` asks each section around for the list of its biomes first. If none has such particles, the game does not ask for the
  biomes of the blocks. Ticks are what makes some frames slower than others. From 1.21.11 on the game needs less work for it.
- A particle moves once per tick, and that is when the light around it is looked up again.
- Each time it moves, the game gathers the shapes of the blocks around it to see whether it hits one. `EmptySpace` looks first whether
  they are all air. In a test of five million moves among campfires, fences and walls, it never missed one that hit something.

## With Vulkan

An image of Vulkan cannot change its format, so the atlas gets a new one. The game's own code makes it: Tessera has it ask the
device for compressed formats, and answers with one of them when it asks what the new image's format is in Vulkan. The game's
code also sends the blocks, those of the frames of animations included, and frees the old image once nothing uses it.

Textures outside the atlases are read back first. The game makes images that can be drawn with and written to; Tessera adds that they can be read, which costs
nothing. The panorama's six sides are layers of one image, and the game only knows how to copy the first, so it is told which one is meant.

Vulkan has no texture units. A pipeline has a list of what its shaders read, each by its name, and all of it has to be there when something is drawn. From 26.3 on
the game compiles its shaders itself, and Tessera has its say at four places: the text of a shader before it is compiled, the list of the pipeline, the start of a
render pass, where its textures are given along, and before the first one, when they are made. The shaders are the ones that OpenGL gets. If the game's compiler
does not take one, the game's own is compiled instead, and what needed it is turned off.

## Outside the atlases, and in RAM

- After uploading an atlas the game keeps every sprite's image in RAM, with its mip levels, and never reads the mip
  levels of a static one again. Ten seconds after the last atlas, Tessera frees them (`releaseSpriteMipmaps`), and the
  full-size images as well if asked to (`releaseSpriteImages`), but for those of items: item models are made from
  them.
- `compressLooseTextures` covers the textures that are in no atlas. It takes only those the game loads from a resource
  pack's image and never writes again, under `textures/entity`, `textures/models` and the panorama. Fonts, the GUI, the
  sky, maps, skins and the normal and specular maps of shader packs are left alone. The pixels are read back from
  the graphics card without waiting for it, so what a mod changed while loading is kept, and encoded in the background as BC7
  (or ASTC 4x4). Every channel of every texel counts, invisible ones too: empty texels have to come back as exactly
  0, and a texture that would fall below 38 dB PSNR stays as it was.
- `trimAtlases` works on the game's own layout: it only doubles an atlas's size, so one whose sprites end just past a
  power of two is half empty. The atlas is cut where its sprites end, in whole 4x4 blocks at every mip level. No
  sprite moves.

[Back to Home](Home.md)
