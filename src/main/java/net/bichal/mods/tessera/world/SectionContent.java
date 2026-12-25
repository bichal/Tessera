package net.bichal.mods.tessera.world;

/** What a section of the world tells of what it has to draw. Most of those in view are air or solid rock, and have nothing. */
public interface SectionContent {

    //? <1.20.2 {
    /*/^* The game keeps the sections in view in a class of its own. ^/
    net.minecraft.client.renderer.chunk.ChunkRenderDispatcher.CompiledChunk tessera$compiled();

    RegionSection tessera$section();
    *///?}

    /** From 1.21.6: whether it is known to have nothing to draw, without loading its mesh. */
    default boolean tessera$empty() {
        return false;
    }
}
