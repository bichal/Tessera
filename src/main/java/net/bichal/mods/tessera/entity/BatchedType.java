//? <1.21.10 {
package net.bichal.mods.tessera.entity;

/** On every render type of the game: what {@link EntityBatches} may do with it, and the batch it has open. */
public interface BatchedType {

    /** Looked at once per type: what its state says about the order it has to be drawn in. */
    EntityBatches.Order tessera$order();

    EntityBatches.Batch tessera$batch();

    void tessera$batch(EntityBatches.Batch batch);
}
//?}
