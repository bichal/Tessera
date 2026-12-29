package net.bichal.mods.tessera.compress;

import net.bichal.mods.celeris.client.gl.SquarePool;
import net.bichal.mods.tessera.atlas.CompressedAtlas;
import net.bichal.mods.tessera.compat.ShaderMods;
import net.bichal.mods.tessera.compress.backend.AtlasKernel;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

import java.util.Collection;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * {@code mipStreaming}: VRAM for the detail that can be seen, and no other, as the texture streaming of game engines.
 *
 * <p>A block of a 512x pack only shows all of its texels from closer than two blocks. So the block atlas starts at a
 * lower mip level, where its sprites have 64 texels or a few more, and the levels before that wait in a file
 * ({@link SplitAtlas}). A pool ({@link StreamedAtlas}), a texture of a fixed size, has those of the sprites that are near. The shaders that filter the atlas
 * ({@link FilterShaders}) read a sprite's first levels from there, and fade to them once they have arrived.
 *
 * <p>Which ones that are, the GPU says: every few ticks the vertex shaders of blocks and items note the sprites of the
 * vertices that are close enough ({@link AnimationShaders#patchVertices}) in a buffer that is read back without
 * waiting for it. Nothing has to know about models, connected textures or other mods. It costs nothing in the fragment
 * shaders, where writing would keep the GPU from skipping what is hidden.
 *
 * <p>Animated sprites have no more than the atlas has: their frames change too often to be moved about.
 */
public final class AtlasStreaming {

    /** The pool's squares are this large at least; it is also the unit of their places in the shaders. */
    static final int UNIT = 16;
    private AtlasStreaming() {
    }

    // ---- whether ----

    /**
     * What the settings ask for. With {@code everythingOnGpu}, the CPU encodes an atlas that is streamed, as its detail is written to a
     * file; without the native library that would take minutes. Any thread.
     */
    static boolean wanted() {
        return Config.get(Config.MIP_STREAMING) && (!Config.get(Config.EVERYTHING_ON_GPU) || AtlasKernel.available()) && !Config.get(Config.DISABLE_NATIVE_COMPRESSION)
                && AtlasShaders.possibleHere() && ShaderMods.gameShadersDrawTheBlocks();
    }

    private static StreamedAtlas streamed;

    /** The mip level a compressed atlas's texture begins with: 0 unless it is streamed. Render thread. */
    static int firstLevel(int glId) {
        return streamed != null && streamed.glId == glId ? streamed.first : 0;
    }

    public static boolean active() {
        return streamed != null;
    }

    /** The game's object for the streamed texture (1.21.6+), which sets its own idea of the first level whenever it binds it. */
    public static int hiddenLevels(Object gpuTexture) {
        return streamed != null && streamed.gpuTexture == gpuTexture ? streamed.first : 0;
    }

    // ---- what to stream ----

    /** Split, and not streamed yet. */
    private static SplitAtlas waiting;

    /**
     * Splits an encoded atlas, or null when all of it is to be uploaded; see {@link SplitAtlas#of}. Not on the render thread.
     *
     * @param current false once another atlas has taken its place
     */
    static SplitAtlas prepare(CompressedAtlas atlas, Collection<TextureAtlasSprite> sprites, BooleanSupplier current) {
        SplitAtlas split = SplitAtlas.of(atlas, sprites);
        return split != null && waits(split, current) ? split : null;
    }

    /** False, and discarded, when it is an earlier reload's that took longer. */
    private static synchronized boolean waits(SplitAtlas next, BooleanSupplier current) {
        if (!current.getAsBoolean()) {
            next.detail().close();
            return false;
        }
        reloading();
        waiting = next;
        return true;
    }

    /** The block atlas is made anew: what waits is of the one before. */
    public static synchronized void reloading() {
        if (waiting != null) {
            waiting.detail().close();
            waiting = null;
        }
    }

    private static synchronized boolean taken(SplitAtlas split) {
        boolean still = waiting == split;
        waiting = still ? null : waiting;
        return still;
    }

    static long poolBytes() {
        return (long) Config.get(Config.STREAMING_POOL_MB) << 20;
    }

    // ---- streaming it ----

    /** Before the atlas's texture loses its first levels. False when it has to keep them. Render thread. */
    static boolean start(SplitAtlas split, int glId, Object gpuTexture) {
        release();
        if (!taken(split)) {
            return false;
        }
        try {
            streamed = new StreamedAtlas(split, glId, gpuTexture);
        } catch (RuntimeException | OutOfMemoryError e) {
            Health.report(Module.STREAMING, "it cannot start", e); // the atlas is uploaded whole
            split.detail().close();
            return false;
        }
        streamed.bind();
        return true;
    }

    /** Whether the shaders and the driver can. Render thread. */
    static boolean ready() {
        return AtlasShaders.streams() && TextureFiltering.active();
    }

    static void release() {
        if (streamed != null) {
            StreamedAtlas old = streamed;
            streamed = null;
            old.release();
        }
    }

    /** Once per client tick. */
    public static void tick() {
        if (streamed != null) {
            streamed.tick();
        }
    }

    /** What is wrong with where things go in the pool, or null: no two squares may share a texel, and all have to come back. */
    public static String check() {
        SquarePool pool = new SquarePool(64, 64, 8, 32);
        boolean[] taken = new boolean[64];
        int[] sizes = {8, 32, 16, 8, 16, 32};
        long[] squares = new long[sizes.length];
        for (int i = 0; i < sizes.length; i++) {
            squares[i] = pool.take(sizes[i]);
            for (int cell = 0; cell < sizes[i] / 8 * (sizes[i] / 8); cell++) {
                int at = (SquarePool.y(squares[i]) / 8 + cell / (sizes[i] / 8)) * 8 + SquarePool.x(squares[i]) / 8 + cell % (sizes[i] / 8);
                if (squares[i] < 0 || taken[at]) {
                    return "two textures would share a place in the pool";
                }
                taken[at] = true;
            }
        }
        for (int i = 0; i < sizes.length; i++) {
            pool.give(squares[i], sizes[i]);
        }
        for (int i = 0; i < 4; i++) {
            if (pool.take(32) < 0) {
                return "the pool loses room";
            }
        }
        return null;
    }

    /** For F3, or null. */
    public static String description() {
        StreamedAtlas now = streamed;
        return now == null ? null : String.format("%d textures in full, %.1f of %d MB", now.resident, now.residentBytes / 1048576.0,
                now.poolBytes >> 20);
    }

    /** The self-test's: has these sprites loaded now, waiting for the file, and says how many are. */
    public static int loadNow(Collection<TextureAtlasSprite> sprites) {
        return streamed == null ? 0 : streamed.loadNow(sprites);
    }

    /** The self-test's: runs {@code draw} while the vertex shaders note what is near, and says which sprites those were. */
    public static List<Integer> seenBy(Runnable draw) {
        return streamed.seenBy(draw);
    }

    /** The self-test's: the number {@link #seenBy} knows a sprite by, or 0. */
    public static int idOf(TextureAtlasSprite sprite) {
        return streamed.idOf(sprite);
    }
}
