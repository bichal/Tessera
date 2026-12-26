package net.bichal.mods.tessera.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
//? >=1.21.10 && <26.4 {
/*import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.bichal.mods.tessera.world.RegionalPass;
import net.bichal.mods.tessera.world.SectionRegions;
import net.bichal.mods.tessera.world.WorldDrawing;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
//? >=26.1
/^import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;^/
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
import org.joml.Matrix4fc;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
*///?}

/** {@code fasterWorld}: regional terrain view lifecycle and frame preparation on 1.21.6–26.1. Loaded only via {@code OptionalMixins}. */
//? >=1.21.10 && <26.4 {
/*@Mixin(value = LevelRenderer.class, priority = 1500)
*///?} else {
@Pseudo
@Mixin(targets = "net.minecraft.client.renderer.LevelRenderer")
//?}
public abstract class RegionLevelRendererMixin /*? if >=1.21.10 && <26.4 {*/ /*implements RegionalPass.Renderer *//*?}*/ {

    //? >=1.21.10 && <26.4 {
    /*@Shadow
    @Final
    private ObjectArrayList<RenderSection> visibleSections;

    @Shadow
    private ViewArea viewArea;

    //? >=26.1 {
    /^@Shadow
    private SectionRenderDispatcher sectionRenderDispatcher;^/
    //?}

    //? <26.1 {
    @Shadow
    private ChunkSectionsToRender prepareChunkRenders(Matrix4fc matrix, double x, double y, double z) {
        throw new AssertionError();
    }
    //?}

    @org.spongepowered.asm.mixin.Unique
    private boolean tessera$preparingVanilla;

    @Override
    public ChunkSectionsToRender tessera$vanilla(Matrix4fc matrix, double x, double y, double z) {
        tessera$preparingVanilla = true;
        try {
            //? >=26.1 {
            /^return ((LevelRenderer) (Object) this).prepareChunkRenders(matrix);^/
            //?} else {
            return prepareChunkRenders(matrix, x, y, z);
            //?}
        } finally {
            tessera$preparingVanilla = false;
        }
    }

    @Inject(method = "renderLevel", at = @At("HEAD"), require = 0)
    private void tessera$regionFrame(CallbackInfo ci) {
        WorldDrawing.begin();
        SectionRegions.beforeFrame((LevelRenderer) (Object) this);
    }

    @Inject(method = "onResourceManagerReload", at = @At("RETURN"), require = 0)
    private void tessera$regionShaders(CallbackInfo ci) {
        SectionRegions.reloaded();
    }

    @Inject(method = {"allChanged", "setLevel", "close"}, at = @At("HEAD"), require = 0)
    private void tessera$regionClose(CallbackInfo ci) {
        SectionRegions.close((LevelRenderer) (Object) this);
    }

    @Inject(method = "allChanged", at = @At("RETURN"), require = 0)
    private void tessera$regionView(CallbackInfo ci) {
        SectionRegions.newView((LevelRenderer) (Object) this, viewArea);
    }

    @Inject(method = "applyFrustum", at = @At("RETURN"), require = 0)
    private void tessera$regionFrustum(CallbackInfo ci) {
        SectionRegions.frustum();
    }

    @Inject(method = "addRecentlyCompiledSection", at = @At("HEAD"), require = 0)
    private void tessera$regionBuilt(RenderSection section, CallbackInfo ci) {
        SectionRegions.published(section);
    }

    //? >=26.1 {
    /^@Inject(method = "prepareChunkRenders", at = @At("HEAD"), cancellable = true, require = 0)
    private void tessera$regionPrepare(Matrix4fc modelViewMatrix, CallbackInfoReturnable<ChunkSectionsToRender> cir) {
        if (tessera$preparingVanilla) return;
        WorldDrawing.begin();
        ChunkSectionsToRender regional = SectionRegions.prepare((LevelRenderer) (Object) this, sectionRenderDispatcher, visibleSections, modelViewMatrix);
        if (regional != null) {
            cir.setReturnValue(regional);
        }
    }^/
    //?} else {
    @Inject(method = "prepareChunkRenders", at = @At("HEAD"), cancellable = true, require = 0)
    private void tessera$regionPrepare(Matrix4fc frustumMatrix, double x, double y, double z,
                                       CallbackInfoReturnable<ChunkSectionsToRender> cir) {
        if (tessera$preparingVanilla) return;
        WorldDrawing.begin();
        ChunkSectionsToRender regional = SectionRegions.prepare((LevelRenderer) (Object) this, visibleSections, frustumMatrix, x, y, z);
        if (regional != null) {
            cir.setReturnValue(regional);
        }
    }
    //?}
    *///?}
}
