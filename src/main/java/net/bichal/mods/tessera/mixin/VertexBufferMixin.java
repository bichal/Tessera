package net.bichal.mods.tessera.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
//? <1.21.10 {
import net.bichal.mods.tessera.world.SectionBuffer;
//? >=1.21 {
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.bichal.mods.tessera.world.TerrainRegions;
//?}
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
//?}

/** {@code fasterWorld}: up to 1.21.4, what a section is drawn from ({@link net.bichal.mods.tessera.world.SectionLayers}). Empty after. */
//? <1.21 {
/*@Mixin(com.mojang.blaze3d.vertex.VertexBuffer.class) // by its name as text, "upload" would not become Forge's
*///?} else {
@Pseudo
@Mixin(targets = "com.mojang.blaze3d.vertex.VertexBuffer")
//?}
public abstract class VertexBufferMixin /*? if <1.21.10 {*/ implements SectionBuffer /*?}*/ {

    //? <1.21.10 {
    @Unique
    private int tessera$vertices;
    @Unique
    private int tessera$indices;

    //? >=1.21 {
    @Inject(method = {"upload", "uploadIndexBuffer(Lcom/mojang/blaze3d/vertex/ByteBufferBuilder$Result;)V", "close"}, at = @At("HEAD"))
    //?} else
    /*@Inject(method = {"upload", "close"}, at = @At("HEAD"))*/
    private void tessera$changed(CallbackInfo ci) {
        tessera$vertices = 0;
        //? >=1.21 {
        if (tessera$regional) {
            TerrainRegions.discard((VertexBuffer) (Object) this);
        }
        //?}
    }

    //? >=1.21 {
    @Unique
    private volatile boolean tessera$regional;

    @Override
    public boolean tessera$regional() {
        return tessera$regional;
    }

    @Override
    public void tessera$regional(boolean regional) {
        tessera$regional = regional;
    }

    // A mod can inspect the format before binding the section. Leave the game's field alone so that
    // upload sets up the attributes of the section's VAO the first time it is actually needed.
    @ModifyReturnValue(method = "getFormat", at = @At("RETURN"))
    private VertexFormat tessera$format(VertexFormat format) {
        return tessera$regional ? DefaultVertexFormat.BLOCK : format;
    }

    @Inject(method = "bind", at = @At("RETURN"))
    private void tessera$bound(CallbackInfo ci) {
        if (tessera$regional) {
            TerrainRegions.bound((VertexBuffer) (Object) this);
        }
    }
    //?}

    @Override
    public boolean tessera$known() {
        return tessera$vertices != 0;
    }

    @Override
    public int tessera$vertices() {
        return tessera$vertices;
    }

    @Override
    public int tessera$indices() {
        return tessera$indices;
    }

    @Override
    public void tessera$set(int vertices, int indices) {
        tessera$vertices = vertices;
        tessera$indices = indices;
    }
    //?}
}
