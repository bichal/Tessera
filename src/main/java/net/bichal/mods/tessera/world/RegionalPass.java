package net.bichal.mods.tessera.world;

/** From 1.21.6 to 26.1: attaches the frame's regional draw plan to {@code ChunkSectionsToRender}. */
public interface RegionalPass {

    //? >=1.21.10 && <26.4 {
    /*SectionRegions.Plan tessera$plan();

    void tessera$setPlan(SectionRegions.Plan plan);

    interface Renderer {
        net.minecraft.client.renderer.chunk.ChunkSectionsToRender tessera$vanilla(org.joml.Matrix4fc matrix, double x, double y, double z);
    }

    /^* Marker on {@code GlCommandEncoder} verifying {@code RegionDrawCallsMixin} applied. ^/
    interface Encoder {
    }
    *///?}
}
