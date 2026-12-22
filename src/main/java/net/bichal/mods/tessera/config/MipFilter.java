package net.bichal.mods.tessera.config;

/** {@code mipmapFilter}: how a sprite's smaller versions are made from it (see {@code atlas.SpriteMips}). */
public enum MipFilter {
    /** As the version of Minecraft does it. */
    GAME,
    /** The mean of each 2x2 texels. */
    BOX,
    /** Soft, with next to no halos. */
    MITCHELL,
    /** What engines offer as their sharp one: keeps detail, with faint halos. */
    KAISER,
    /** The sharpest. */
    LANCZOS
}
