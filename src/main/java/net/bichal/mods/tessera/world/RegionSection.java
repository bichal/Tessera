package net.bichal.mods.tessera.world;

//? <1.21.10 {
import com.mojang.blaze3d.vertex.VertexBuffer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
//?}

/** Up to 1.21.4: a section of the world as its region sees it, whichever class of the game it is. */
public interface RegionSection {

    //? <1.21.10 {
    /** Its place in the view, which stays when the section goes to stand for another part of the world. */
    int tessera$index();

    /** Changes as the view moves, on the render thread. */
    BlockPos tessera$origin();

    VertexBuffer tessera$buffer(RenderType layer);

    /** Whether what was last compiled of it has nothing in a layer. */
    boolean tessera$isEmpty(RenderType layer);
    //?}
}
