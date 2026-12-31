# Scatternauts paged atlas playtest

This code targets NeoForge 1.21.1, Java 21 and desktop OpenGL 4.2 or newer with BC7.
The blocks atlas switches to pages above half the available square area, using dimensions
aligned for the requested mip level. It bypasses AtlasFit, compact stitching and streaming.
The ordinary atlas path still applies to smaller packs and other atlases.

Each page is 8192 pixels square. The first cell is a writable 2D texture with sixteen rows
reserved to distinguish it from ordinary textures. It holds animated, multi-frame and custom
SpriteContents. Other cells reference compressed layers on texture unit 47. The shader uses
the array depth to reconstruct the same virtual grid as the packer. No sprite spans cells.
The layout keeps original sprite dimensions. Mip depth is limited by sprite divisibility.
Insufficient live space or unsupported sprite dimensions stop the load with an error.

This is a renderer experiment. Check custom shaders, PBR companions, mods using direct
OpenGL pixel readback or writes, external bindings of unit 47 and quantized UVs before deployment.
The array is recreated on reload. Unchanged compressed strips can be read from the disk cache.

## Verification

* Run PageLayoutTest with TESSERA_HOLDERS pointing to one attempted layout's Holder lines,
  one line per sprite. The optional replay checks for overlap, loss, ordering and alignment.
  A log only describes dimensions and frame counts. Custom sprite classes require a real run.
* Run PageSamplingTest with TESSERA_GL_TEST=1 and the test JVM argument -Dtessera.pageSize=256
  under a desktop GL context. It reads back four coloured regions with the production shader.
* Compile PageProbe.java against the NeoForge client classpath and package the output
  with META-INF/neoforge.mods.toml as a separate test mod. Use an isolated test instance.
  The probe creates a fresh flat world, places a wall, captures pages-100.png, reloads resources,
  captures pages-200.png and stops the client. With Create installed it adds an encased cogwheel.
  Use -Dtessera.testWorld=true -Dtessera.forcePages=true -Dtessera.pageSize=2048 for a small
  fixture. Omit the last two options to exercise automatic selection with the full pack.
  Look for Tessera/Pages counts, identical wall placement and warm strip hits.
  Never distribute this probe with the playtest mod.
