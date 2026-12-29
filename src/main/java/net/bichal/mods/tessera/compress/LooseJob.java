package net.bichal.mods.tessera.compress;

/** A {@link LooseTexture} on its way to being a compressed one. Render thread. */
interface LooseJob {

    /** Takes the next step if it is ready; true when there is nothing left to do. */
    boolean advance();

    /** Frees what it still has. Safe to call twice. */
    void release();
}
