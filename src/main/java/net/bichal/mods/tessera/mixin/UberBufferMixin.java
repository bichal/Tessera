package net.bichal.mods.tessera.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
//? >=26.1 {
/*import com.mojang.blaze3d.vertex.TlsfAllocator;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import net.bichal.mods.tessera.world.WorldDrawing;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;
*///?}

/** {@code fasterWorld}: from 26.1, where in the buffers of all sections each one is, asked for every layer of each, every frame. Empty before. */
@Pseudo
@Mixin(targets = "com.mojang.blaze3d.vertex.UberGpuBuffer")
public abstract class UberBufferMixin {

    //? >=26.1 {
    /*@Shadow
    @Final
    @Mutable
    private Map<Object, TlsfAllocator.Allocation> allocationMap;

    /^* The same, without a node to go to for each key. ^/
    @Inject(method = "<init>", at = @At("RETURN"))
    private void tessera$map(CallbackInfo ci) {
        if (WorldDrawing.wanted()) {
            allocationMap = new Object2ObjectOpenHashMap<>(1024, 0.5f);
        }
    }
    *///?}
}
