package net.bichal.mods.tessera.mixin;

import com.mojang.blaze3d.vertex.VertexSorting;
import net.bichal.mods.tessera.world.QuadOrder;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
//? if neoforge && <1.20.2 {
/*import org.spongepowered.asm.mixin.Overwrite;
*///?} else {
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
//?}

/** Translucent quads, of the world and of items and texts, sorted faster into the same order. */
@Mixin(VertexSorting.class)
public interface VertexSortingMixin {

    // The Mixin of Forge 1.20.1 has no injections into interfaces.
    //? if neoforge && <1.20.2 {
    /*@Overwrite
    static VertexSorting byDistance(VertexSorting.DistanceFunction function) {
        return points -> {
            float[] distances = new float[points.length];
            for (int i = 0; i < distances.length; i++) {
                distances[i] = function.apply(points[i]);
            }
            return QuadOrder.farthestFirst(distances);
        };
    }
    *///?} else {
    @Inject(method = "byDistance(Lcom/mojang/blaze3d/vertex/VertexSorting$DistanceFunction;)Lcom/mojang/blaze3d/vertex/VertexSorting;",
            at = @At("HEAD"), cancellable = true)
    private static void tessera$byDistance(VertexSorting.DistanceFunction function, CallbackInfoReturnable<VertexSorting> cir) {
        cir.setReturnValue(points -> {
            //? >=1.21.10 {
            /*float[] distances = new float[points.size()];
            Vector3f point = new Vector3f();
            for (int i = 0; i < distances.length; i++) {
                distances[i] = function.apply(points.get(i, point));
            }
            *///?} else {
            float[] distances = new float[points.length];
            for (int i = 0; i < distances.length; i++) {
                distances[i] = function.apply(points[i]);
            }
            //?}
            return QuadOrder.farthestFirst(distances);
        });
    }
    //?}
}
