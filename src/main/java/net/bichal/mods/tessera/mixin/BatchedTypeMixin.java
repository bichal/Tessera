//? <1.21.10 {
package net.bichal.mods.tessera.mixin;

import com.mojang.blaze3d.vertex.VertexFormat;
import net.bichal.mods.tessera.entity.BatchedType;
import net.bichal.mods.tessera.entity.EntityBatches;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

import java.util.List;

/** {@code fasterEntities}: reads in the state of a render type in what order it can be drawn. */
@Mixin(targets = "net.minecraft.client.renderer.RenderType$CompositeRenderType")
public abstract class BatchedTypeMixin extends RenderType implements BatchedType {

    @Shadow
    @Final
    private RenderType.CompositeState state;
    @Unique
    private EntityBatches.Order tessera$order;
    @Unique
    private EntityBatches.Batch tessera$batch;

    private BatchedTypeMixin(String name, VertexFormat format, VertexFormat.Mode mode, int size, boolean crumbling, boolean sort,
                             Runnable setup, Runnable clear) {
        super(name, format, mode, size, crumbling, sort, setup, clear);
    }

    @Override
    public EntityBatches.Order tessera$order() {
        EntityBatches.Order order = tessera$order;
        if (order == null) {
            tessera$order = order = tessera$look();
        }
        return order;
    }

    /** Only what the game's own types for entities are made of: any other piece of state may be there for the order. */
    @Unique
    private EntityBatches.Order tessera$look() {
        List<RenderStateShard> states = ((CompositeStateAccessor) (Object) state).tessera$states();
        if (mode() != VertexFormat.Mode.QUADS || !canConsolidateConsecutiveGeometry() || !states.contains(LEQUAL_DEPTH_TEST)
                || !states.contains(MAIN_TARGET) || !states.contains(DEFAULT_TEXTURING) || !states.contains(NO_COLOR_LOGIC)
                || !(states.contains(NO_LAYERING) || states.contains(VIEW_OFFSET_Z_LAYERING))) {
            return EntityBatches.Order.STRICT;
        }
        if (states.contains(NO_TRANSPARENCY) && states.contains(COLOR_DEPTH_WRITE)) {
            return EntityBatches.Order.OPAQUE;
        }
        return states.contains(COLOR_WRITE) && (states.contains(ADDITIVE_TRANSPARENCY) || states.contains(RENDERTYPE_ENTITY_SHADOW_SHADER))
                ? EntityBatches.Order.OVERLAY : EntityBatches.Order.STRICT;
    }

    @Override
    public EntityBatches.Batch tessera$batch() {
        return tessera$batch;
    }

    @Override
    public void tessera$batch(EntityBatches.Batch batch) {
        tessera$batch = batch;
    }
}
//?}
