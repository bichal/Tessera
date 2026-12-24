# Building

This page is for people who want to build Tessera from source.

## What you need

- **JDK 25** to run Gradle. The build downloads Java 17 and 21 by itself for the versions before 26.1.
- The shared build logic in a folder named `bichal-build-logic`, next to Tessera's:

```bash
git clone https://github.com/bichal/BichalBuildLogic.git bichal-build-logic
git clone https://github.com/bichal/Tessera.git
```

- CMake and a C++ compiler, only for the native library.

[Celeris](https://github.com/bichal/Celeris) comes from its Maven repository, or from your local one if you ran
`./gradlew publishToMavenLocal` in it. If Tessera needs a version that is not released yet
(`ci_build_from_source` in `mod.stonecutter.properties.toml`), do that first.

## Build and run

```bash
./gradlew :1.21.1:build             # compile and test, on NeoForge; :1.21.1-fabric:build for Fabric
./gradlew :1.21.1:runClient         # a test game
./gradlew :1.21.1:selftest          # the self-test, on either loader (see below)
./gradlew :1.21.1:runData           # write the language files again (src/generated/resources)
./gradlew buildAndCollect           # release jars, in build/libs/<version>/
```

All versions at once need a lot of memory: add `--max-workers=1` if Gradle runs out of it.

## Native library

A build without it uses the Java encoders, and skips the tests that need it. To build it for your computer:

```bash
../bichal-build-logic/bichal vendor .     # fetches the encoders, at the commits pinned under [vendor.*] in the TOML
./gradlew buildNativeTesseraBridge        # builds native/ with CMake, runs its tests, and puts the library in natives/
```

`./native/build-linux.sh` builds it for Linux on x86_64 and AArch64 in Docker, from any system, as CI does. The binaries
are never committed: CI builds every platform and puts them in the released jars. The build logic's wiki has
[more about native libraries](https://github.com/bichal/BichalBuildLogic/blob/main/docs/wiki/Native-libraries.md).

## Self-test

`selftest` starts a real game without anyone at it, reads every atlas back from the GPU, and compares it with the sprites it was
made of. It checks animations, the rewritten shaders, streaming and the loose textures as well. It fails with what is wrong,
and leaves its report in `versions/<version>/run-selftest/tessera-selftest.txt`. On a machine without a screen, run it
with `xvfb-run -a`; software OpenGL will do.

`selftestProd` does the same with the built jar in a production Fabric client, up to 1.21.11: the names of the game's classes are
different there.

| Property | Does |
|---|---|
| `-PselftestSettings=<section.key>=<value>[;...]` | any settings, by their name in the file: `"mipmaps.mipmapFilter=kaiser;filtering.textureFiltering=smooth"` |
| `-PselftestPack=<zip>` | turns a resource pack on |
| `-PselftestMods=<jar>[,<jar>]` | adds other mods |
| `-PselftestFormats=astc` (or `bc`) | only one family of formats: the way of an ARM GPU, on a desktop one |
| `-PselftestCompat=true` | without the native library: the Java encoders |
| `-PselftestStreaming=true` | fails unless the block atlas is streamed. For a pack of 128x or more, `mipStreaming` and a small pool |
| `-PselftestScreen=true` | opens the settings screen and all of its sections, instead of checking the atlases |
| `-PselftestDump=<folder>` | writes every compressed atlas there, as it was and as it came out, in raw RGBA |
| `-PselftestWorld=<commands file>` | builds a world to take screenshots of, instead of checking the atlases |
| `-PselftestModes=true` | how long frames take with each way of handling the animated blocks, instead of checking the atlases. Up to 1.21.1, and from 26.1 on |

In your own game, `-Dtessera.formats=astc` and `-Dtessera.compatMode=true` do what the two properties of that name do.
`-Dtessera.selftest=true -Dtessera.selftest.modes=true` compares the ways of handling the animated blocks on your graphics
card, and closes the game after some minutes. It opens a world of its own and does not change your settings file.

[Back to Home](Home.md)
