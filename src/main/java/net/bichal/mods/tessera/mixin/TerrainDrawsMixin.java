//? >=26.4 {
/*package net.bichal.mods.tessera.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.bichal.mods.tessera.world.TerrainDraws;
import net.bichal.mods.tessera.world.WorldDrawing;
import net.minecraft.client.renderer.DynamicGpuData.ChunkSectionInfo;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.state.OptionsRenderState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import java.util.Map;

@Mixin(LevelRenderer.class)
public abstract class TerrainDrawsMixin {

    @Shadow @Final private ObjectArrayList<SectionRenderDispatcher.RenderSection> visibleSections;
    @Shadow @Final private OptionsRenderState optionsRenderState;
    @Shadow private SectionRenderDispatcher sectionRenderDispatcher;
    @Unique private TerrainDraws tessera$draws;

    @Inject(method = "resetLevelRenderData", at = @At("HEAD"))
    private void tessera$forgetDraws(CallbackInfo ci) {
        tessera$draws = null;
    }

    @WrapOperation(method = {"prepareChunkRenders", "prepareChunkRendersIndirect"}, require = 2,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/LevelRenderer;extractSectionDrawGroups(ZLjava/util/List;Ljava/util/Map;)I"))
    private int tessera$groups(LevelRenderer renderer, boolean ordered, List<ChunkSectionInfo> infos,
                               Map<ChunkSectionLayer, List<?>> groups, Operation<Integer> original) {
        WorldDrawing.begin();
        if (!WorldDrawing.on() || sectionRenderDispatcher == null) {
            tessera$draws = null;
            return original.call(renderer, ordered, infos, groups);
        }
        if (tessera$draws == null) {
            tessera$draws = new TerrainDraws();
        }
        return tessera$draws.extract(renderer, sectionRenderDispatcher, visibleSections, ordered,
                optionsRenderState.chunkSectionFadeInTime, infos, groups, original);
    }
}
*///?}
