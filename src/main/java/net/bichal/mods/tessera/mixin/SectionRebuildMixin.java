package net.bichal.mods.tessera.mixin;

import org.spongepowered.asm.mixin.Mixin;
//? <1.21.10 {
import net.bichal.mods.tessera.world.RegionUpload;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;
import java.util.function.BiConsumer;
//?}
//? >=1.20.2 && <1.21.10 {
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
//?}
//? <1.20.2
/*import org.spongepowered.asm.mixin.injection.Redirect;*/

/** {@code fasterWorld}: the task that builds a section again knows for which place of the world it does. */
//? >=1.20.2 && <1.21.10
@Mixin(targets = "net.minecraft.client.renderer.chunk.SectionRenderDispatcher$RenderSection$RebuildTask", priority = 1500)
//? <1.20.2
/*@Mixin(targets = "net.minecraft.client.renderer.chunk.ChunkRenderDispatcher$RenderChunk$RebuildTask", priority = 1500)*/
//? >=1.21.10
/*@Mixin(net.minecraft.client.renderer.LevelRenderer.class)*/
public abstract class SectionRebuildMixin /*? if <1.21.10 {*/ implements RegionUpload.Task /*?}*/ {

    //? <1.21.10 {
    @Unique
    private RegionUpload tessera$build;

    @Override
    public void tessera$build(RegionUpload build) {
        tessera$build = build;
    }

    @Inject(method = "cancel", at = @At("HEAD"))
    private void tessera$cancel(CallbackInfo ci) {
        if (tessera$build != null) {
            tessera$build.cancel();
        }
    }

    //? >=1.20.2 {
    @WrapOperation(method = "doTask", require = 0, at = @At(value = "INVOKE",
            target = "Ljava/util/Map;forEach(Ljava/util/function/BiConsumer;)V"))
    private void tessera$submit(Map<?, ?> layers, BiConsumer<?, ?> upload, Operation<Void> original) {
        if (tessera$build == null) {
            original.call(layers, upload);
        } else {
            tessera$build.submit(() -> original.call(layers, upload));
        }
    }
    //?} else {
    /*@Redirect(method = "doTask", require = 0, at = @At(value = "INVOKE", remap = false,
            target = "Ljava/util/Map;forEach(Ljava/util/function/BiConsumer;)V"))
    private <K, V> void tessera$submit(Map<K, V> layers, BiConsumer<K, V> upload) {
        if (tessera$build == null) {
            layers.forEach(upload);
        } else {
            tessera$build.submit(() -> layers.forEach(upload));
        }
    }
    *///?}
    //?}
}
