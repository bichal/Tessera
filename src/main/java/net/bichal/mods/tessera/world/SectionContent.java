package net.bichal.mods.tessera.world;

/** From 1.21.6: what a section of the world tells without loading its mesh. Most of those in view are air or solid rock, and have none. */
public interface SectionContent {

    /** Whether it is known to have nothing to draw. */
    default boolean tessera$empty() {
        return false;
    }
}
