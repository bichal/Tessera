# Requirements and files

| Your setup | Tessera |
|---|---|
| **Minecraft** 1.20 to 1.21.11 and 26.1--26.3, NeoForge or Fabric (Fabric API); Forge on 1.20 and 1.20.1 |  Download the file made for your version |
| **Windows**, **Linux** | Supported: BC1 / BC7 (PC graphics cards) or ASTC (ARM GPUs, if the driver has it) |
| **macOS** (Apple Silicon, Intel) | Uses whichever of BC1, BC7 and ASTC the OpenGL driver offers; macOS's own OpenGL has no BC7 |
| **Android launchers** (Pojav and similar) | Works with the pure-Java encoder: ASTC, where the OpenGL layer exposes it. Atlases the Java encoder cannot do well stay uncompressed |
| **Servers** |  Not needed: it runs on your computer only, and you can join any server with it |

| Minecraft | Tessera file |
|---|---|
| 1.20, 1.20.1 (Forge or NeoForge) | `tessera-<version>+1.20.1.jar` |
| 1.20.2--1.20.4 | `tessera-<version>+1.20.4.jar` |
| 1.20.5, 1.20.6 | `tessera-<version>+1.20.6.jar` |
| 1.21 to 1.21.4 | `tessera-<version>+1.21.1.jar` |
| 1.21.5--1.21.10 | `tessera-<version>+1.21.10.jar` |
| 1.21.11 | `tessera-<version>+1.21.11.jar` |
| 26.1--26.3 | `tessera-<version>+26.1.jar` |

## Celeris

Tessera needs [Celeris](https://github.com/bichal/Celeris) in the same `mods` folder. The Modrinth and CurseForge apps
install it with Tessera. If it is missing or too old, the game starts with Tessera off, and a window on the title screen has:

- **Download**: gets the version Tessera was made with from Celeris's GitHub releases, checks that it is that very file, and
  puts it in your `mods` folder. It takes the file for Windows, Linux or macOS, whichever you have, and the one for all of
  them on any other system. Then start the game again. An older Celeris can stay there: the newest one is used.
- **See versions**: opens those [releases](https://github.com/bichal/Celeris/releases), to get it yourself.
- **Play without Tessera**: goes on to the title screen.

Tessera downloads nothing until you press the button.

## JVM flags

Tessera works without any setup. These JVM flags unlock Celeris's fastest code paths:

| Minecraft (Java) | Add to your JVM arguments |
|---|---|
| 1.20 to 1.20.4 (Java 17) | None: that Java has nothing for them to unlock |
| 1.20.5 to 1.21.11 (Java 21) | `--enable-preview --add-modules=jdk.incubator.vector` |
| 26.x and up (Java 25+) | `--add-modules=jdk.incubator.vector` |

Leave `--enable-native-access` out on NeoForge: with Java 21 it blocks one of the ways Celeris calls its native code.

Where to put them:

- **Modrinth App**: instance > Settings > Java and memory > Java arguments
- **CurseForge App**: Settings > Minecraft > Additional arguments
- **Prism Launcher**: instance > Settings > Java > JVM arguments

Without the flags nothing breaks; each feature uses its pure-Java fallback. Use `--enable-preview` only with the Java 21
that Minecraft 1.20.5 to 1.21.11 ship with.

[Back to Home](Home.md)
