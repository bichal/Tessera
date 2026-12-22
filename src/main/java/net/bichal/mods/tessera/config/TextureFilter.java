package net.bichal.mods.tessera.config;

/** {@code textureFiltering}: how the shaders read the block atlas (see {@code compress.FilterShaders}). */
public enum TextureFilter {
    /** As the game does it: the nearest texel. */
    GAME,
    /** Texels as sharp as the game's, with their edges smoothed over one pixel of the screen. */
    SMOOTH,
    /** Four samples per pixel in a rotated grid. */
    RGSS,
    /** Texels blended into their neighbours. */
    BILINEAR,
    /** The same with a wider and sharper curve (Catmull-Rom). */
    BICUBIC
}
