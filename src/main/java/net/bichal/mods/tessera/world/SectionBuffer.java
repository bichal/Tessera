package net.bichal.mods.tessera.world;

/** Up to 1.21.4: the names of the buffers a section is drawn from, which the game's class keeps in another way in each version. */
public interface SectionBuffer {

    //? >=1.21 && <1.21.10 {
    /** The vertices are in the region until the first outside bind. */
    boolean tessera$regional();

    void tessera$regional(boolean regional);
    //?}

    /** Whether they are known: not before the first draw after an upload. */
    boolean tessera$known();

    int tessera$vertices();

    int tessera$indices();

    void tessera$set(int vertices, int indices);
}
