# Oversized atlases

When the base RGBA image would exceed one Java buffer, CPU compression reads
full-width strips and stores each compressed mip chain separately. The GPU
still receives one texture. Packed shader frame layouts stay uncompressed
on this path.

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
