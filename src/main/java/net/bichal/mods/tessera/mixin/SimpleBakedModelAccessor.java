//? >=1.21 && <1.21.10 {
package net.bichal.mods.tessera.mixin;

import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.SimpleBakedModel;
import net.minecraft.core.Direction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.List;
import java.util.Map;

@Mixin(SimpleBakedModel.class)
public interface SimpleBakedModelAccessor {

    @Accessor("unculledFaces")
    List<BakedQuad> tessera$unculledFaces();

    @Accessor("culledFaces")
    Map<Direction, List<BakedQuad>> tessera$culledFaces();
}
//?}
