//? <1.21.10 {
package net.bichal.mods.tessera.mixin;

import com.google.common.collect.ImmutableList;
import net.minecraft.client.renderer.RenderStateShard;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** {@code fasterEntities}: what a render type sets before drawing, for {@link BatchedTypeMixin}. */
@Mixin(targets = "net.minecraft.client.renderer.RenderType$CompositeState")
public interface CompositeStateAccessor {

    @Accessor("states")
    ImmutableList<RenderStateShard> tessera$states();
}
//?}
