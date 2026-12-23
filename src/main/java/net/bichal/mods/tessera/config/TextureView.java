package net.bichal.mods.tessera.config;

/** {@code textureView}: what the shaders colour the block atlas by, instead of only drawing it. */
public enum TextureView {
    OFF,
    /** The mip level a pixel is read from. */
    MIPMAPS,
    /** How many samples anisotropic filtering takes for it. */
    SAMPLES,
    /** Whether the detail it asks for is there, where the atlas is streamed. */
    STREAMING
}
