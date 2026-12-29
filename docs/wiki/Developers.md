# Developers

Source code, issues and docs: **[github.com/bichal/Tessera](https://github.com/bichal/Tessera)**

Bug reports and PRs are welcome; please open an issue first for larger changes.
[GitHub Issues](https://github.com/bichal/Tessera/issues): include Minecraft/NeoForge/Tessera versions, GPU, OS
and your log.

- [Building](Building.md): from source, the native encoders, and the tests
- [Releasing](Releasing.md): for maintainers
- [Architecture](https://github.com/bichal/Tessera/blob/main/docs/ARCHITECTURE.md): how it is put together, and the rules for new code
- [Modules](https://github.com/bichal/Tessera/blob/main/docs/MODULES.md): every file and what it is for; search it before writing something new

## Events

`AtlasCompressEvent` is posted on the render thread, on `NeoForge.EVENT_BUS`. On Fabric, give a listener to
`AtlasCompressEvent.addListener`.

| Event | When | What it has |
|---|---|---|
| `AtlasCompressEvent.Pre` | before an atlas is compressed | the format: choose another one (`setTargetFormat`), or cancel it and the atlas stays as it is |
| `AtlasCompressEvent.Post` | when it is in VRAM | the format it got, the bytes saved, and the bytes it takes |

```java
@SubscribeEvent
static void onCompress(AtlasCompressEvent.Pre event) {
    if (event.getAtlasLocation().getNamespace().equals("mymod")) {
        event.setCanceled(true); // written to while the game runs
    }
}
```

Atlases with animated textures can only be BC1 or BC7, or what the GPU encodes with `everythingOnGpu`: with another format
they stay RGBA8888. Up to Minecraft 1.21.1 the events of the very first load may not arrive, as NeoForge's bus does
not deliver any until mods have loaded.

`TesseraFeatures` says whether the native encoder is in use, and what the encoder is called.

A resource pack or a mod can also say how its textures are to be drawn: see
[Block surfaces](How-it-works.md#block-surfaces).

## Project layout

```
docs/                   # ARCHITECTURE.md, MODULES.md, wiki/ (these pages), changelogs/, media/
native/                 # the JNI library, in C++
  atlas_kernel.*        # sprite digest, atlas assembly, mip chain, alpha bleed
  mip_kernel.*          # mip levels of a sprite: Kaiser and other filters in linear light
  frame_kernel.*        # animation frames, blended steps included
  bc1_punch_through.*   # BC1 with one-bit alpha
  bc7_colour.*          # BC7 blocks with visibly wrong colours, searched again
  bc7enc_simd.h         # SSE2 loops for bc7enc (called through vendor/patches/)
  parallel.*            # splits one image over the cores
  *_bridge.*, bc1_encoder.*   # the glue of the encoders under vendor/
  vendor/               # those encoders: bc7enc_rdo, basis_universal, icbc and astc-encoder (fetched, not committed)
  test/                 # native tests
src/main/java/net/bichal/mods/tessera/
  api/                  # AtlasCompressEvent, TesseraFeatures
  atlas/                # an atlas from its sprites to the GPU: layout, pixels, mip chain, encoding, disk cache keys, upload
  cache/                # the disk cache's files
  client/               # settings screen, notices
  compat/               # what differs between game versions, loaders and drivers
  compress/             # which encoder does what; animations, streaming, loose textures, and the shaders that are rewritten
  compress/backend/     # the native library and its Java stand-in
  compress/gpu/         # everythingOnGpu: slices of work between frames, encoders (GLSL among the resources), checks
  compress/software/    # the pure-Java encoders
  config/               # the settings, declared once for both loaders
  entity/               # fasterEntities
  frame/                # fasterFrames
  gui/                  # F3
  keybinds/             # F3+4 (NeoForge up to 1.21.4)
  health/               # turns off what fails, and blames crashes
  mesh/                 # fasterWorld: building the sections, and the colours of biomes
  mixin/                # hooks into the game, all of them short
  selftest/             # the checks of a real game (see Building)
  vram/                 # VRAM budget
  world/                # fasterWorld: drawing them; the order of translucent quads, and what is looked up once per tick
```

[Back to Home](Home.md)
