![Tessera](./docs/media/banner.png)

<p align="center">
<img src="https://img.shields.io/badge/Video_memory-up_to_--75%25-1f9d55?style=for-the-badge" alt="Up to 75% less video memory">
<img src="https://img.shields.io/badge/Minecraft-1.20_--_26.4-3c8527?style=for-the-badge" alt="Minecraft 1.20 to 1.21.11 and 26.1 to 26.4">
<img src="https://img.shields.io/badge/NeoForge_and_Fabric-Client_only-e8710a?style=for-the-badge" alt="NeoForge and Fabric, client only">
</p>
<!-- publish:off -->
<!-- Only on GitHub: CurseForge wants links to other sites at the bottom of the page, after the description. -->
<p align="center">
<a href="https://modrinth.com/mod/olpctCIW"><img src="https://img.shields.io/badge/Download_on-Modrinth-1bd96a?style=for-the-badge&logo=modrinth&logoColor=white" alt="Download on Modrinth"></a>
<a href="https://www.curseforge.com/projects/1643537"><img src="https://img.shields.io/badge/Download_on-CurseForge-f16436?style=for-the-badge&logo=curseforge&logoColor=white" alt="Download on CurseForge"></a>
<a href="https://github.com/bichal/Tessera/releases"><img src="https://img.shields.io/badge/Download_on-GitHub-24292f?style=for-the-badge&logo=github&logoColor=white" alt="Download on GitHub"></a>
</p>
<!-- publish:on -->

> **Tessera makes Minecraft's textures take up to 75% less video memory, and the game looks the same.** It helps most with high-resolution resource packs and large modpacks.

![The same village without and with Tessera: 13.3 MB of textures become 3.3 MB](./docs/media/comparison.jpg)

Minecraft 1.21.1 with its own textures. The blocks of a 512x pack go from 1365 MB to 341.

## What you get by installing it

- **Smaller textures in video memory.** Blocks, items, particles and paintings are kept in a compressed format that your graphics card reads directly. Animated ones too: each frame is compressed once.
- **A faster world.** Drawing it takes less work for the processor: from 487 to 717 frames per second in Minecraft 1.21.1, on a laptop with an RTX 4080 and a render distance of 16. Sodium does this in its own way, so with it there is nothing left to do here.
- **Less RAM.** The game keeps copies of textures it has already sent to the graphics card. Tessera frees the ones nothing reads again, 23 MB with a 128x pack of the blocks.
- **Compression in the background.** The game does not freeze for it, and keeps the result on disk for the next start.

F3 and the settings screen show how much you are saving. Shader packs and other visual mods keep working.

## What you can turn on

All of this is off at first. Turn it on in Tessera's settings, one by one or with a preset. Most of it is experimental, and the settings say which.

### Block surfaces

**Texture Relief** gives the textures of blocks depth, from 0 to 4. It guesses the depth from how light each pixel is, so some textures suit it better than others.

![Texture Relief from 0 to 4 on a brick pillar](./docs/media/relief.jpg)

**Ground Transitions** lets grass, dirt, sand and stone run into each other over the edge of the block. **Varied Textures** makes cobblestone, gravel and the like look a little different on every block.

![Ground Transitions off and on](./docs/media/ground-transitions.jpg)

### Everything else

- **Texture filtering:** smooth, bilinear, bicubic and anisotropic, without textures bleeding into each other. Mobs and armour can have it too.
- **Better mipmaps:** the smaller versions of textures that are drawn from afar, made as game engines do, so that they stay sharp.
- **Mipmap streaming:** for packs of 256x and up. Only what is near you is in video memory in full detail, and the 341 MB of that 512x pack become 5, plus 64 for what is near.
- **Smaller textures:** a limit to their size, or whatever fits in your video memory.
- **More to compress:** mobs and the GUI as well, or all of the work on your graphics card instead of the processor.

Block surfaces and texture filtering need OpenGL 4.2, or Vulkan on Minecraft 26.3 and later. Mipmap streaming needs OpenGL 4.2. None of them works on macOS, and they are off while a shader pack is in use.

## Requirements

- **Minecraft** 1.20 to 1.21.11, or 26.1 to 26.4. Take the file made for your version.
- **NeoForge, or Fabric** with Fabric API. Forge on 1.20 and 1.20.1.
- **[Celeris](https://github.com/bichal/Celeris)**, a library, in the same `mods` folder. If it is missing or too old the game still starts, and Tessera offers to download it for you.
- **Windows, Linux or macOS.** It also runs on Android launchers such as Pojav.

Only you need it: servers and other players do not.

How much you save depends on your graphics card, because the blocks are most of the total and some of them are animated:

| Graphics | What is compressed | To have the blocks too |
|---|---|---|
| NVIDIA, AMD, Intel | Blocks, items, particles, paintings and the rest. Mobs and the GUI if you turn them on | Nothing to do |
| Intel's integrated graphics without OpenGL 4.3 | What has no animations, such as paintings: their driver stalls when a compressed texture is updated | "Split Animations", the preset All GPU, or Vulkan on Minecraft 26.2 and later |
| Macs, Android and ARM computers | The same as on NVIDIA, if the OpenGL driver has ASTC. If it does not, only paintings and the like, or nothing | There is no other way yet |

That setting and that preset are experimental. If the driver has none of the formats Tessera uses, the textures stay as they were. With Kerria installed, those with animations are left to it, the blocks among them.

## Learn more

The **[Tessera wiki](https://github.com/bichal/Tessera/wiki)** explains every setting, how it works and what the memory numbers mean. It also has a guide for developers.

<p align="center">
<!-- publish:only curseforge -->
<a href="https://modrinth.com/mod/olpctCIW"><img src="https://img.shields.io/badge/Also_on-Modrinth-1bd96a?style=for-the-badge&logo=modrinth&logoColor=white" alt="Also on Modrinth"></a>
<!-- /publish:only -->
<!-- publish:only modrinth -->
<a href="https://www.curseforge.com/projects/1643537"><img src="https://img.shields.io/badge/Also_on-CurseForge-f16436?style=for-the-badge&logo=curseforge&logoColor=white" alt="Also on CurseForge"></a>
<!-- /publish:only -->
<a href="https://github.com/bichal/Tessera/issues"><img src="https://img.shields.io/badge/Found_a_bug-Report_it-d73a4a?style=for-the-badge&logo=github&logoColor=white" alt="Report a bug"></a>
<a href="https://github.com/bichal/Tessera/tree/main/docs/changelogs"><img src="https://img.shields.io/badge/Whats_new-Changelog-2f81f7?style=for-the-badge&logo=github&logoColor=white" alt="Changelog"></a>
</p>

<!-- bichal:license -->
## License

| Content | License |
|---|---|
| Source code | [AGPL-3.0](https://www.gnu.org/licenses/agpl-3.0.html), see [`LICENSE-AGPL`](./LICENSE-AGPL) |
| Artwork, branding and documentation | [CC BY-NC-SA 4.0](https://creativecommons.org/licenses/by-nc-sa/4.0/), see [`LICENSE-CC`](./LICENSE-CC) |
| bc7enc_rdo (bundled) | [MIT OR Unlicense](https://github.com/richgel999/bc7enc_rdo), see [`NOTICE`](./NOTICE) |
| ICBC (bundled) | [MIT](https://github.com/castano/icbc), see [`NOTICE`](./NOTICE) |
| ASTC Encoder (astcenc) (bundled) | [Apache-2.0](https://github.com/ARM-software/astc-encoder), see [`NOTICE`](./NOTICE) |
| Basis Universal (bc7f encoder) (bundled) | [Apache-2.0](https://github.com/BinomialLLC/basis_universal), see [`NOTICE`](./NOTICE) |

**Source code:** you may study, modify and redistribute it under the AGPL; if you run a modified version as a network service, its source must be available to that service's users.

**Artwork:** credit Bichal, no commercial use without permission, and share derivatives under the same license.

See [`LICENSE`](./LICENSE) for the full summary.
<!-- /bichal:license -->

## Credit

Tessera is made by Bichal. If you use, modify, or redistribute Tessera, or build on it, keep this credit and name Bichal as the original author. This requirement is an additional term under section 7 of the AGPL-3.0.

Want to use Tessera in a closed-source or commercial project? Contact Bichal for a separate commercial license.

---

<!-- bichal:footer -->
Code: **AGPL-3.0** · Art: **CC BY-NC-SA 4.0** · Made by **Bichal**
<!-- /bichal:footer -->
