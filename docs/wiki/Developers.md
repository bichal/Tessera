# Developers

`AtlasCompressEvent.Pre` (cancellable; choose the format per static atlas: BC1, BC1A, BC7, ASTC) and `AtlasCompressEvent.Post` (bytes saved and
resident) are fired on `NeoForge.EVENT_BUS`; on Fabric, register a listener with
`AtlasCompressEvent.addListener`.

Source code, issues and docs: **[github.com/bichal/Tessera](https://github.com/bichal/Tessera)**

Bug reports and PRs are welcome; please open an issue first for larger changes.
[GitHub Issues](https://github.com/bichal/Tessera/issues): include Minecraft/NeoForge/Tessera versions, GPU, OS
and your log.

### Setup

Clone the shared build logic next to Tessera; the build reads it from `../bichal-build-logic`:

```bash
git clone https://github.com/bichal/BichalBuildLogic.git bichal-build-logic
git clone https://github.com/bichal/Tessera.git
```

Celeris is resolved from your local Maven repository (if you `publishToMavenLocal` it yourself) or from
`https://bichal.github.io/Celeris/maven`. Requirements: **JDK 21** for the game, **JDK 25** to run Gradle (the shared build logic needs it).

### Build and run

```bash
./gradlew :1.21.1:build        # compile + test (NeoForge); :1.21.1-fabric:build for Fabric
./gradlew :1.21.1-fabric:selftest   # headless client check, either loader (-PselftestDefaultPolicy=true: shipped defaults)
./gradlew :1.21.1:runClient    # dev client
./gradlew :1.21.1:runData      # regenerate lang files (src/generated/resources)
./gradlew buildAndCollect      # release jars (universal, per-system, sources) in build/libs/<version>/
```

### Native encoder

The JNI library is built from `native/` (CMake) against the vendored bc7enc_rdo, basis_universal, icbc and astc-encoder sources:

```bash
bichal vendor .   # fetch the pinned upstream sources ([vendor.*]: bc7enc_rdo, astc-encoder, basis_universal, icbc)

# Windows x86_64 (Visual Studio + CMake)
cmake -S native -B build-native/windows -A x64
cmake --build build-native/windows --config Release
mkdir -p natives/windows/x86_64 && cp build-native/windows/Release/tessera_bridge.dll natives/windows/x86_64/

# Linux x86_64 + AArch64 (Docker, from any OS)
JAVA_HOME=<path to a JDK> ./native/build-linux.sh
```

Native test (bc7enc with its SIMD loops against bc7enc without them):

```bash
cmake -S native -B build-native/test -DTESSERA_BUILD_TESTS=ON
cmake --build build-native/test --target bc7enc_simd_test
ctest --test-dir build-native/test
```

The binaries are not committed. CI builds them from `native/` on every platform's runner and bundles them into the
released jars. Locally, a build without them uses the Java encoder.

### Trying other formats

`-Dtessera.formats=astc` (or `bc`) limits Tessera to one family of formats, to see an ARM GPU's path on a desktop one;
`-Dtessera.compatMode=true` skips the native library. The self-test takes them as Gradle properties:

```bash
./gradlew :1.21.1:selftest -PselftestFormats=astc            # ASTC through the native encoder
./gradlew :1.21.1:selftest -PselftestFormats=astc -PselftestCompat=true   # ASTC through the Java encoder
```

Any setting can be tried, as `section.key=value` with `;` between them:

```bash
./gradlew :1.21.1-fabric:selftest "-PselftestSettings=mipmaps.mipmapFilter=kaiser;filtering.textureFiltering=smooth"
```

`-PselftestPack=<zip>` turns a resource pack on in the run. With a pack of 128x or more, `mipStreaming` and a small pool,
`-PselftestStreaming=true` has the run fail if the block atlas is not streamed.

### Releases and descriptions

This README is also the description on Modrinth and CurseForge (everything outside `publish:off` blocks). Changelogs
live in `docs/changelogs/<version>.md`; see [`docs/README.md`](https://github.com/bichal/Tessera/blob/main/docs/README.md) for the release steps and previews.

### Project layout

```
docs/                   # changelogs/, media/ (see docs/README.md)
native/
  CMakeLists.txt        # JNI library build
  build-linux.sh        # Linux x86_64 + aarch64 build in Docker
  astc_bridge.*         # the astc-encoder glue
  atlas_kernel.*        # sprite digest, atlas assembly, mip chain, alpha bleed
  mip_kernel.*          # mip levels of a sprite: Kaiser and other filters in linear light
  frame_kernel.*        # animation frames, blended steps included
  bc1_punch_through.*   # BC1 with one-bit alpha
  bc7enc_simd.h         # SSE2 loops for bc7enc (called through vendor/patches/)
  bc1_encoder.*         # the icbc glue
  parallel.*            # splits one image over the cores
  test/                 # native tests (-DTESSERA_BUILD_TESTS=ON)
  bc7f_bridge.*         # the bc7f (basis_universal) glue
  vendor/bc7enc_rdo/    # tessera_bridge.cpp (upstream sources are fetched, not committed)
  vendor/astcenc/       # ARM's astc-encoder (fetched)
  vendor/basisu/        # basis_universal's transcoder module, for bc7f (fetched)
  vendor/icbc/          # icbc, for BC1 (fetched)
src/main/java/net/bichal/mods/tessera/
  api/                  # AtlasCompressEvent
  atlas/                # Atlas assembly, order of its sprites, mip filters and chains, compression/upload driver
  cache/                # Disk cache
  compress/             # Pipeline, shader animations and texture filters, animated-frame uploader, JNI + pure-Java encoders
  compress/gpu/         # everythingOnGpu: slices of work between frames, encoders (GLSL among the resources), checks
  config/               # Config and rules
  gui/                  # F3 debug overlay
  mixin/                # TextureAtlas and SpriteContents hooks
  vram/                 # VRAM budget
```

[Back to Home](Home.md)
