//? >=1.21 && <1.21.10 {
package net.bichal.mods.tessera.mixin;

import net.bichal.mods.tessera.mesh.PalettedData;
import net.minecraft.util.BitStorage;
import net.minecraft.world.level.chunk.Palette;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(targets = "net.minecraft.world.level.chunk.PalettedContainer$Data")
public abstract class PalettedDataMixin implements PalettedData {

    @Shadow
    @Final
    private BitStorage storage;

    @Shadow
    @Final
    private Palette<?> palette;

    @Override
    public BitStorage tessera$storage() {
        return this.storage;
    }

    @Override
    public Palette<?> tessera$palette() {
        return this.palette;
    }
}
//?}
