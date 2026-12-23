package net.bichal.mods.tessera.atlas;

/** A sprite whose image can still be exchanged for one of another size: before its atlas is laid out. */
public interface ResizableSprite {

    /** Halves it that many times; false when it cannot be, and it stays as it is. */
    boolean tessera$shrink(int times);

    /** Makes every texel {@code factor x factor} of the same; false when it cannot be. */
    boolean tessera$enlarge(int factor);
}
