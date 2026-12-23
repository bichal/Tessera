# Memory savings

This is Tessera's corner of the F3 screen in a normal world: the textures take **3.96 MB** of video memory instead
of **15.84 MB**.

<p align="center"><img src="https://raw.githubusercontent.com/bichal/Tessera/main/docs/media/active_mod.png" alt="F3: Atlas VRAM 3.96 MB of 15.84 MB, saved 11.88 MB"></p>

The more textures your packs and mods add, the more it saves. An earlier version, for comparison:

| Earlier version | Now |
|:---:|:---:|
| ![Earlier version saving 6.13 MB](https://raw.githubusercontent.com/bichal/Tessera/main/docs/media/old_active_mod.png) | ![Current version saving 11.88 MB](https://raw.githubusercontent.com/bichal/Tessera/main/docs/media/active_mod.png) |

## RAM

The game keeps every texture it has sent to the graphics card in RAM as well, and never reads most of it again. Ten
seconds after the last one, Tessera frees it:

| Option | Vanilla | With a 128x pack of the blocks |
|---|---|---|
| `releaseSpriteMipmaps` (on) | 2.5 MB | 23 MB |
| `releaseSpriteImages` (off) | 9 MB more | 70 MB more |

## Going further

These are off by default; [Settings](Settings.md) says what can go wrong with each.

| Option | What it saves |
|---|---|
| `compressLooseTextures` | Mobs and the title screen: with every vanilla entity loaded, their textures go from 33.3 to 13.4 MB |
| `maxTextureResolution` | Whatever detail you can do without: each halving takes three quarters off, in VRAM and in RAM |
| `mipStreaming` | With a pack of 256x or more, the detail of every block that is not near: the block atlas of a 512x pack takes 5 MB and a pool of 64 instead of 341 |
| `trimAtlases` | The empty part of an atlas: a 128x pack's block atlas goes from 8192x4096 to 4544x4096 |

[Back to Home](Home.md)
