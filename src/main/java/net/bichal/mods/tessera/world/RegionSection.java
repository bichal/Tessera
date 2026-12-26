package net.bichal.mods.tessera.world;

//? <1.21.10 {
import com.mojang.blaze3d.vertex.VertexBuffer;
import net.minecraft.client.renderer.RenderType;
//?}
//? >=26.1 && <26.4 {
/*import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import java.nio.ByteBuffer;
*///?}
//? <26.4
import net.minecraft.core.BlockPos;

/** A section of the world as its region sees it, whichever class of the game it is. */
public interface RegionSection {

    //? <26.4 {
    /** Its place in the view, which stays when the section goes to stand for another part of the world. */
    int tessera$index();

    /** Another renderer, or the view before a change of distance, can have the same indices. */
    default int tessera$indexIn(Object[] sections) {
        int index = tessera$index();
        return index >= 0 && index < sections.length && sections[index] == this ? index : -1;
    }

    /** Changes as the view moves, on the render thread. */
    BlockPos tessera$origin();
    //?}

    //? <1.21.10 {
    VertexBuffer tessera$buffer(RenderType layer);

    /** The source of a resort's quad centres, which can change without a move. */
    Object tessera$compiledMesh();

    /** Whether what was last compiled of it has nothing in a layer. */
    boolean tessera$isEmpty(RenderType layer);
    //?}

    //? >=1.21.10 && <26.4 {
    /*long tessera$node();
    *///?}
    //? >=1.21.11 && <26.4 {
    /*long tessera$uploadedTime();

    long tessera$fadeDuration();
    *///?}
    //? =1.21.11 {
    /*void tessera$markUploaded();
    *///?}
    //? >=26.1 && <26.4 {
    /*void tessera$discard(CompiledSectionMesh mesh);

    void tessera$checkSectionMesh(CompiledSectionMesh mesh);

    boolean tessera$uploadVanilla(ChunkSectionLayer layer, CompiledSectionMesh mesh, ByteBuffer vertexBuffer, ByteBuffer indexBuffer);
    *///?}
}
