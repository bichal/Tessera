![Tessera](./docs/media/banner.png)

<p align="center">
<img src="https://img.shields.io/badge/Video_memory-up_to_--75%25-1f9d55?style=for-the-badge" alt="Up to 75% less video memory">
<img src="https://img.shields.io/badge/Minecraft-1.20_--_26.3-3c8527?style=for-the-badge" alt="Minecraft 1.20 to 1.21.11 and 26.1 to 26.3">
<img src="https://img.shields.io/badge/NeoForge_and_Fabric-Client_only-e8710a?style=for-the-badge" alt="NeoForge and Fabric, client only">
</p>
<p align="center">
<!-- publish:only modrinth -->
<a href="https://www.curseforge.com/projects/1643537"><img src="https://img.shields.io/badge/Download_on-CurseForge-f16436?style=for-the-badge&logo=curseforge&logoColor=white" alt="Download on CurseForge"></a>
<!-- /publish:only -->
<!-- publish:only curseforge -->
<a href="https://modrinth.com/mod/olpctCIW"><img src="https://img.shields.io/badge/Download_on-Modrinth-1bd96a?style=for-the-badge&logo=modrinth&logoColor=white" alt="Download on Modrinth"></a>
<!-- /publish:only -->
<!-- publish:only github -->
<a href="https://github.com/bichal/Tessera/releases"><img src="https://img.shields.io/badge/Download_on-GitHub-24292f?style=for-the-badge&logo=github&logoColor=white" alt="Download on GitHub"></a>
<!-- /publish:only -->
</p>

> **Tessera makes Minecraft use less video memory.** It shrinks the game's textures on your graphics card by up to **75%**, and the game looks exactly the same. Helpful with big resource packs, large modpacks, or a GPU without much memory.

## What it does

- Keeps the game's textures in a smaller format on your graphics card. The game looks the same. It picks the format your GPU takes: BC1 (with 1-bit alpha for cut-out textures) and BC7 on PC graphics cards, ASTC on ARM GPUs (Apple Silicon, Android).
- Compresses the block atlas too, animated textures included: each animation frame is encoded once, when the game loads. With [Kerria](https://modrinth.com/mod/kerria-opt) installed, atlases with animated textures are left to Kerria.
- Frees RAM too: the game keeps copies of the textures it has already sent to the graphics card, and Tessera drops the ones nothing reads again.
- Works in the background, so loading textures does not freeze the game.
- Leaves shaders and other visual mods working.
- Can draw textures better, if you want: sharper mipmaps, and smooth, bilinear, bicubic and anisotropic filtering made for texture atlases, as game engines have them. Textures larger than you need can be made smaller as they load. The detail of high-resolution packs can be kept in VRAM only for what is near.
- Shows the savings: press F3 to see how much video memory it saves.
- Has its own settings screen, with presets. The default one, Balanced, is stable. The others go further, and say so when they are experimental: compress mobs and the GUI as well, let the shaders play the animations, or leave all of the work to your graphics card.

It needs [Celeris](https://github.com/bichal/Celeris), a library, in the same `mods` folder. If you do not have it, or yours is too old, Tessera says so on the title screen and can download it for you.

## Requirements

- Minecraft 1.20 to 1.21.11 and 26.1 to 26.3, NeoForge or Fabric (with Fabric API), and Forge on 1.20 and 1.20.1, on your own computer (client only).
- Windows, Linux or macOS. On Android launchers (Pojav and similar) it works without native code, with a simpler encoder. What gets compressed depends on the formats your graphics driver offers: Tessera checks at startup and leaves everything as vanilla if it offers none.

## Learn more

The **[Tessera wiki](https://github.com/bichal/Tessera/wiki)** has the settings, how it works, the memory numbers and
the developer guide.

<p align="center">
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

<!-- publish:on -->

---

<!-- bichal:footer -->
Code: **AGPL-3.0** · Art: **CC BY-NC-SA 4.0** · Made by **Bichal**
<!-- /bichal:footer -->
