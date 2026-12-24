# Releasing

This page is for maintainers.

## Steps

1. Set the new version under `[mod]` in `mod.stonecutter.properties.toml`.
2. Write what changed for players in `docs/changelogs/VERSION.md`, with the latest file there as a model. In
   `CHANGELOG.md`, give the changes under *Unreleased* the version and the date.
3. Commit and push. Every push does a dry run. In that CI run, open the `release-preview` artifact and check the pages
   and files.
4. From the `bichal-build-logic` folder, check the release, then start it:

```bash
./bichal release tessera          # is the changelog there, and is everything committed and in sync?
./bichal release tessera --push   # the same, then pushes the tag v<version>
```

To let people try it before that, add `--beta` or `--alpha`: it tags the next one of that version (`v<version>-beta.1`,
then `-beta.2`...), as often as you like and with nothing to commit. The sites show it as a beta or an alpha.

The tag makes CI build the native library on every platform and all of the jars, test them, and publish them to GitHub,
Modrinth and CurseForge. If one of the sites fails, the others still get theirs, and the *Publish release* workflow
uploads the files that are missing. The build logic's wiki explains
[how a release works](https://github.com/bichal/BichalBuildLogic/blob/main/docs/wiki/Publishing.md).

A version of Tessera can only be released once the version of Celeris it needs is: if the TOML has
`ci_build_from_source = true`, release Celeris first, and take that line out. An alpha or beta can come out before, with the
last alpha or beta of that Celeris: release one of it first. Neither has to wait for a site to approve Celeris, as Tessera
downloads it from its GitHub release (`offer_download = true` under `[depends_on.celeris]`).

## This wiki

The pages are in `docs/wiki/`: edit them there, and not in the wiki. The *Mods* workflow of the build logic brings them here,
with each release that it starts, or alone with the action *wiki*.

[Back to Home](Home.md)
