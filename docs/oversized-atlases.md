# Oversized atlases

When the base RGBA image would exceed one Java buffer, CPU compression reads
full-width strips and stores each compressed mip chain separately. The GPU
still receives one texture. Packed shader frame layouts stay uncompressed
on this path.

## Paged block atlas (Minecraft 1.21.1, experimental)

The strips above still end in one texture, so the GPU's largest texture size
remains the limit. With `pagedAtlas` on, block textures that fill more than
half of the largest atlas are laid out in square pages instead, at their own
size. The first page is a plain texture for what moves; the others are layers
of a BC7 array on texture unit 47, and the block shaders are rewritten to read
from them. UVs and the vertex format stay as they are.

It needs OpenGL 4.2 or its extensions and BC7. It is not made while texture
filtering, shader or split animations, mip streaming, entity mipmaps or surface
effects are on. A mod that reads or writes the block atlas itself, or quantizes
UVs, will not work with it. `-Dtessera.forcePages=true` with
`-Dtessera.pageSize=2048` tries it with textures of any size.

## Disk space

The default 512 MiB cache budget grows by the size of cached strips, up to
1536 MiB extra (2048 MiB total). Pruning uses a single oldest-first list.
These are pruning targets. Writes can temporarily exceed them.

- Set `-Dtessera.cache.stripMB=256` for up to 256 MiB extra. Values are
  clamped to 0 through 1536. Zero disables the allowance.
- Set `-Dtessera.cache.maxMB=1024` for a 1024 MiB total budget including
  strips. An explicit total overrides the allowance.

## Measuring reload time

Use an empty cache in a separate test instance, then restart unchanged.
Record the atlas dimensions, format, strip counts, cache errors and
"synchronous tiled CPU stage" time on both runs. This render-thread time
includes fingerprinting, cache I/O and encoding retries. It excludes later
streaming preparation and GPU upload. Identical strips can hit entries
written earlier in the same pass. The log counts these separately. Subtract
that count from total reuse to see hits from outside this pass.

## Colour edits with arrangeAtlases

On unpadded BC1 and BC7 atlases with mipmaps, Tessera caches equal-sized
sprites in name order while each sprite owns whole 4x4 blocks. After
reading or encoding the strips it moves the compressed blocks back to
their arranged positions. The game's UVs and colour grouping stay intact.

The first shared or retained mip and all smaller mips use the live layout
and separate cache entries. The log reports their hits separately. For
16x16 sprites aligned to 16 texels, levels 0 through 2 can reuse strips
independently of levels 3 and 4. A colour edit can still invalidate every
small strip. Resizing sprites or changing the sprite set can also affect
the larger strips. If mip generation would cross the split, or the base
layout is unaligned, Tessera uses the original whole-chain cache.
