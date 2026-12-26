//? if neoforge && >=1.21 && <1.21.10 {
package net.bichal.mods.tessera.mixin;

import net.neoforged.neoforge.client.ChunkRenderTypeSet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.BitSet;

@Mixin(value = ChunkRenderTypeSet.class, remap = false)
public interface ChunkRenderTypeSetAccessor {

    @Accessor("bits")
    BitSet tessera$bits();
}
//?}
