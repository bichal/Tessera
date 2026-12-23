package net.bichal.mods.tessera.world;

//? >=1.21.10 {
/*import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
*///?}

/** From 1.21.6: the meshes of the sections, apart from the mixins, which 1.21.5 has to load as well, and has none of this. */
public final class SectionMeshes {

    private SectionMeshes() {
    }

    //? >=1.21.10 {
    /*public static SectionMesh none() {
        return CompiledSectionMesh.EMPTY;
    }

    public static boolean empty(RenderSection section) {
        return !section.getSectionMesh().hasRenderableLayers();
    }
    *///?}
}
