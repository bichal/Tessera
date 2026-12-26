package net.bichal.mods.tessera.world;

/** Counts the ticks of the client, also those in which the world stands still. What is looked up once per tick is kept with its number. */
public final class ClientTicks {

    /** Render thread. */
    public static int now;
    /** The same for frames. */
    public static int frame;

    private ClientTicks() {
    }

    public static void next() {
        now++;
    }
}
