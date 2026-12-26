package net.bichal.mods.tessera.mesh;

/** Exposes package-private {@code BlockTintCache.CacheData} without access wideners. */
public interface TintChunkData {

    int[] tessera$getLayer(int y);

    boolean tessera$isInvalidated();
}
