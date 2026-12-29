# docs

| Path | Published to | When |
|---|---|---|
| `../README.md` | GitHub, and the Modrinth and CurseForge descriptions (minus `<!-- publish:off -->` blocks) | Modrinth: on the tag of each release (README pushes only render it). CurseForge: `bichal publish curseforge` puts it in the clipboard, to paste it (no API exists) |
| `changelogs/<version>.md` | Changelog of that version on Modrinth, CurseForge and the GitHub release | On the `v<version>` tag (CI fails if the file is missing) |
| `wiki/` | The [wiki](https://github.com/bichal/Tessera/wiki), which the README links to | By the Mods workflow of bichal-build-logic: with each *action: release*, or alone with *action: wiki* |
| `ARCHITECTURE.md`, `MODULES.md` | Nowhere: they are for whoever changes the code | Kept up in the same commit as the code |
| `media/` | Images used by the README (made absolute for Modrinth/CurseForge) | With the README |

[Releasing](wiki/Releasing.md) has the steps of a release, and
[Publishing](https://github.com/bichal/BichalBuildLogic/blob/main/docs/wiki/Publishing.md) what happens then.
To see what would be published: the **release-preview** artifact of any run of *CI* (open `preview.html`), or, after
`./gradlew buildAndCollect`, `../bichal-build-logic/bichal publish preview --mod . --out /tmp/preview`.
