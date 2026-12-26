//? >=1.21 && <1.21.10 {
package net.bichal.mods.tessera.mixin;

import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.WeightedBakedModel;
import net.minecraft.util.random.WeightedEntry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.List;

@Mixin(WeightedBakedModel.class)
public interface WeightedBakedModelAccessor {

    @Accessor("totalWeight")
    int tessera$totalWeight();

    @Accessor("list")
    List<WeightedEntry.Wrapper<BakedModel>> tessera$list();

    @Accessor("wrapped")
    BakedModel tessera$wrapped();
}
//?}
