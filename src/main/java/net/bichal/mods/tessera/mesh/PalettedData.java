//? >=1.21 && <1.21.10 {
package net.bichal.mods.tessera.mesh;

import net.minecraft.util.BitStorage;
import net.minecraft.world.level.chunk.Palette;

/** Exposes package-private {@code PalettedContainer.Data} fields for bulk section unpacking. */
public interface PalettedData {

    BitStorage tessera$storage();

    Palette<?> tessera$palette();
}
//?}
