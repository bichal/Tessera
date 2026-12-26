package net.bichal.mods.tessera.world;

//? >=1.21.10 && <26.1 {
/*import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.SectionBuffers;
*///?}

/** From 1.21.6 to 26.1: a compiled section mesh whose layers may live in a shared {@link VertexRegion}. */
public interface RegionalMesh {

    //? >=1.21.10 && <26.4 {
    /*SectionRegions.Slice tessera$slice(int layer);

    int tessera$sliceMask();

    SectionRegions.Slice[] tessera$slices();

    boolean tessera$hasRawBuffers();

    void tessera$setSlice(int layer, SectionRegions.Slice slice);

    void tessera$clearSlice(int layer);
    *///?}

    //? >=1.21.10 && <26.1 {
    /*SectionBuffers tessera$rawBuffers(ChunkSectionLayer layer);

    void tessera$putBuffers(ChunkSectionLayer layer, SectionBuffers buffers);
    *///?}

    //? >=26.1 && <26.4 {
    /*boolean tessera$closed();
    *///?}
}
