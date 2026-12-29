package net.bichal.mods.tessera.mesh;

//? <26.4 {
import net.bichal.mods.celeris.platform.Mods;
import net.bichal.mods.tessera.mixin.BiomeManagerAccessor;
//?}
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
//? <26.4 {
import net.minecraft.util.LinearCongruentialGenerator;
import net.minecraft.util.Mth;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.chunk.LevelChunk;
//?} else {
/*import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;*/
//?}
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.biome.Biome;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Computes a full 16x16 layer of blended biome tints in one pass using a separable integer sliding window
 * (and, up to 26.1, cached quart-resolution noise biomes). Always asks the resolver for every sampled
 * {@code (x, z)} column so mixins on {@link Biome} colour methods work unchanged. Produces the exact same
 * 32-bit colour as {@link ClientLevel#calculateBlockTint(BlockPos, ColorResolver)}, bit for bit.
 */
public final class BiomeBlender {

    /** Vanilla's slider stops at 7; allow up to 15 in case another mod extends it. */
    static final int MAX_RADIUS = 15;
    private static final int MAX_SIDE = 16 + 2 * MAX_RADIUS;
    //? <26.4
    private static final int MAX_QSPAN = 14;

    private static final VarHandle COLOR = MethodHandles.arrayElementVarHandle(int[].class);
    private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(Scratch::new);

    private BiomeBlender() {
    }

    //? <26.4 {
    /** Whether {@link BiomeManagerAccessor} was applied, see OptionalMixins. In a class of its own: unit tests have no game to ask. */
    private static final class Quarts {
        static final boolean READABLE = Mods.compareVersions(Mods.gameVersion(), "26.3") < 0;
    }
    //?}

    /**
     * Chunk and Y layer a thread last used of a {@link net.minecraft.client.color.block.BlockTintCache}. It knows the cache by
     * number: through the cache itself a thread would keep the world it belongs to.
     */
    public static final class LayerCursor {
        private int cache;
        public int chunkX = Integer.MIN_VALUE, chunkZ = Integer.MIN_VALUE, y = Integer.MIN_VALUE;
        public TintChunkData data;
        public int[] layer;
    }

    /** More than the resolvers of a world, each of which has a cache; two that share a cursor only miss more often. */
    private static final int CURSORS = 8;
    private static final AtomicInteger CACHES = new AtomicInteger();
    private static final ThreadLocal<LayerCursor[]> CURSOR = ThreadLocal.withInitial(() -> {
        LayerCursor[] cursors = new LayerCursor[CURSORS];
        Arrays.setAll(cursors, i -> new LayerCursor());
        return cursors;
    });

    /** A number for a new cache, never 0. */
    public static int nextCache() {
        return CACHES.incrementAndGet();
    }

    /** This thread's cursor in that cache. Those of the world before give way to it, and so do not stay for good. */
    public static LayerCursor cursor(int cache) {
        LayerCursor cursor = CURSOR.get()[cache & CURSORS - 1];
        if (cursor.cache != cache) {
            cursor.cache = cache;
            cursor.data = null;
            cursor.layer = null;
        }
        return cursor;
    }

    /** Fills the 16x16 {@code layer} for {@code pos}'s chunk and Y and returns the tint for {@code pos}. */
    public static int fillAndGet(ClientLevel level, ColorResolver resolver, BlockPos pos, int[] layer) {
        Scratch scratch = SCRATCH.get();
        try {
            int color = compute(level, resolver, pos, scratch.result);
            return publish(layer, scratch.result, (pos.getZ() & 15) << 4 | (pos.getX() & 15), color);
        } finally {
            Arrays.fill(scratch.chunks, null);
            //? <26.4 {
            Arrays.fill(scratch.quarts, null);
            Arrays.fill(scratch.cellUniform, null);
            //?}
        }
    }

    public static int cached(int[] layer, int index) {
        return (int) COLOR.getAcquire(layer, index);
    }

    /** Finish the calculation before sharing any colours. A later worker must not overwrite a hit. */
    static int publish(int[] layer, int[] result, int index, int color) {
        synchronized (layer) {
            if (layer[index] == -1) {
                for (int i = 0; i < layer.length; i++) {
                    if (layer[i] == -1) COLOR.setRelease(layer, i, result[i]);
                }
            }
            return layer[index] == -1 ? color : layer[index];
        }
    }

    private static int compute(ClientLevel level, ColorResolver resolver, BlockPos pos, int[] layer) {
        int radius = Minecraft.getInstance().options.biomeBlendRadius().get();
        int x = pos.getX(), y = pos.getY(), z = pos.getZ();
        int idx = (z & 15) << 4 | (x & 15);
        if (radius <= 0 || radius > MAX_RADIUS) {
            int color = radius == 0
                    ? resolver.getColor(level.getBiome(pos).value(), (double) x, (double) z)
                    : level.calculateBlockTint(pos, resolver);
            Arrays.fill(layer, -1);
            layer[idx] = color;
            return color;
        }

        Scratch s = SCRATCH.get();
        int baseX = x & ~15, baseZ = z & ~15;
        //? <26.4 {
        BiomeManager manager = level.getBiomeManager();
        if (Quarts.READABLE && manager.getClass() == BiomeManager.class) {
            BiomeManagerAccessor acc = (BiomeManagerAccessor) manager;
            blendFromQuarts(level, acc.tessera$noiseBiomeSource(), acc.tessera$biomeZoomSeed(),
                    resolver, baseX, y, baseZ, radius, layer, s);
            return layer[idx];
        }
        // 26.3, or a BiomeManager of another mod: still blend the whole 16x16 layer with a sliding window.
        int minX = baseX - radius, minZ = baseZ - radius, side = 16 + 2 * radius, w = 2 * radius + 1;
        BlockPos.MutableBlockPos cursor = s.cursor;
        for (int rz = 0; rz < side; rz++) {
            int wz = minZ + rz;
            for (int rx = 0; rx < side; rx++) {
                int wx = minX + rx;
                cursor.set(wx, y, wz);
                s.rawRow[rx] = resolver.getColor(level.getBiome(cursor).value(), (double) wx, (double) wz);
            }
            horizontalWindow(s.rawRow, w, rz << 4, s.hR, s.hG, s.hB);
        }
        verticalWindow(w, s.hR, s.hG, s.hB, s.colR, s.colG, s.colB, layer);
        return layer[idx];
        //?} else {
        /*blendDirectChunks(level, resolver, baseX, y, baseZ, radius, layer, s);
        return layer[idx];*/
        //?}
    }

    //? >=26.4 {
    /*private static void blendDirectChunks(ClientLevel level, ColorResolver resolver,
                                          int baseX, int y, int baseZ, int radius, int[] out, Scratch s) {
        int minX = baseX - radius, minZ = baseZ - radius, side = 16 + 2 * radius, w = 2 * radius + 1;
        int minCx = minX >> 4, maxCx = (baseX + 15 + radius) >> 4;
        int minCz = minZ >> 4, maxCz = (baseZ + 15 + radius) >> 4;
        int cLenX = maxCx - minCx + 1;
        ChunkAccess[] chunks = s.chunks;
        for (int cz = minCz; cz <= maxCz; cz++) {
            int row = (cz - minCz) * cLenX;
            for (int cx = minCx; cx <= maxCx; cx++) {
                chunks[row + (cx - minCx)] = level.getChunk(cx, cz, ChunkStatus.BIOMES, false);
            }
        }
        int[] rawRow = s.rawRow;
        for (int rz = 0; rz < side; rz++) {
            int wz = minZ + rz, cRow = ((wz >> 4) - minCz) * cLenX;
            for (int rx = 0; rx < side; rx++) {
                int wx = minX + rx;
                ChunkAccess chunk = chunks[cRow + ((wx >> 4) - minCx)];
                Biome biome = (chunk != null ? chunk.getBiome(wx, y, wz) : level.getUncachedBiome(wx, y, wz)).value();
                rawRow[rx] = resolver.getColor(biome, (double) wx, (double) wz);
            }
            horizontalWindow(rawRow, w, rz << 4, s.hR, s.hG, s.hB);
        }
        verticalWindow(w, s.hR, s.hG, s.hB, s.colR, s.colG, s.colB, out);
    }*/
    //?}

    //? <26.4 {
    /** Pure algorithmic entry point for unit tests without a {@link Minecraft} or {@link ClientLevel}. */
    public static void blendLayerForTest(BiomeManager.NoiseBiomeSource noiseSource, long biomeZoomSeed,
                                         ColorResolver resolver, int baseX, int y, int baseZ, int radius, int[] out) {
        Scratch s = SCRATCH.get();
        if (radius == 0) {
            BiomeManager manager = new BiomeManager(noiseSource, biomeZoomSeed);
            BlockPos.MutableBlockPos pos = s.cursor;
            for (int lz = 0; lz < 16; lz++) {
                for (int lx = 0; lx < 16; lx++) {
                    pos.set(baseX + lx, y, baseZ + lz);
                    out[lz << 4 | lx] = resolver.getColor(manager.getBiome(pos).value(), (double) (baseX + lx), (double) (baseZ + lz));
                }
            }
            return;
        }
        blendFromQuarts(null, noiseSource, biomeZoomSeed, resolver, baseX, y, baseZ, radius, out, s);
    }

    private static void blendFromQuarts(ClientLevel level, BiomeManager.NoiseBiomeSource noiseSource, long seed,
                                        ColorResolver resolver, int baseX, int y, int baseZ, int radius, int[] out, Scratch s) {
        int minX = baseX - radius, minZ = baseZ - radius, side = 16 + 2 * radius, w = 2 * radius + 1;
        int minQx = (minX - 2) >> 2, maxQx = ((baseX + 15 + radius - 2) >> 2) + 1;
        int minQz = (minZ - 2) >> 2, maxQz = ((baseZ + 15 + radius - 2) >> 2) + 1;
        int qy0 = (y - 2) >> 2, qLenX = maxQx - minQx + 1, qLenZ = maxQz - minQz + 1, qStrideY = qLenX * qLenZ;
        Biome[] quarts = s.quarts;
        Biome uniform = loadQuarts(level, noiseSource, quarts, minQx, maxQx, qy0, minQz, maxQz, s);
        int[] rawRow = s.rawRow;

        if (uniform != null) {
            for (int rz = 0; rz < side; rz++) {
                double wz = (double) (minZ + rz);
                for (int rx = 0; rx < side; rx++) {
                    rawRow[rx] = resolver.getColor(uniform, (double) (minX + rx), wz);
                }
                horizontalWindow(rawRow, w, rz << 4, s.hR, s.hG, s.hB);
            }
            verticalWindow(w, s.hR, s.hG, s.hB, s.colR, s.colG, s.colB, out);
            return;
        }

        // Precompute per-2x2x2 quart cell uniformity so cells away from a biome seam skip Voronoi.
        int cellsX = qLenX - 1, cellsZ = qLenZ - 1;
        Biome[] cellUniform = s.cellUniform;
        for (int cz = 0; cz < cellsZ; cz++) {
            int r0 = cz * qLenX, r1 = qStrideY + r0, cRow = cz * cellsX;
            for (int cx = 0; cx < cellsX; cx++) {
                Biome b0 = quarts[r0 + cx];
                cellUniform[cRow + cx] = (quarts[r0 + cx + 1] == b0 && quarts[r0 + qLenX + cx] == b0
                        && quarts[r0 + qLenX + cx + 1] == b0 && quarts[r1 + cx] == b0
                        && quarts[r1 + cx + 1] == b0 && quarts[r1 + qLenX + cx] == b0
                        && quarts[r1 + qLenX + cx + 1] == b0) ? b0 : null;
            }
        }

        double d1 = (double) ((y - 2) & 3) / 4.0;
        for (int rz = 0; rz < side; rz++) {
            int wz = minZ + rz, kz = wz - 2, qz = kz >> 2, cz = qz - minQz;
            double d2 = (double) (kz & 3) / 4.0, dwz = (double) wz;
            int cellRow = cz * cellsX;
            for (int rx = 0; rx < side; rx++) {
                int wx = minX + rx, ix = wx - 2, qx = ix >> 2, cx = qx - minQx;
                Biome b = cellUniform[cellRow + cx];
                if (b == null) {
                    int winner = voronoiWinner(seed, qx, qy0, qz, (double) (ix & 3) / 4.0, d1, d2);
                    int wy = (winner & 2) == 0 ? 0 : qStrideY;
                    b = quarts[wy + ((winner & 1) == 0 ? cz : cz + 1) * qLenX + ((winner & 4) == 0 ? cx : cx + 1)];
                }
                rawRow[rx] = resolver.getColor(b, (double) wx, dwz);
            }
            horizontalWindow(rawRow, w, rz << 4, s.hR, s.hG, s.hB);
        }
        verticalWindow(w, s.hR, s.hG, s.hB, s.colR, s.colG, s.colB, out);
    }

    /** Loads the two qy layers of noise biomes; returns the common biome if all entries match, else null. */
    private static Biome loadQuarts(ClientLevel level, BiomeManager.NoiseBiomeSource noiseSource, Biome[] dst,
                                    int minQx, int maxQx, int qy0, int minQz, int maxQz, Scratch s) {
        boolean fromChunks = level != null && noiseSource == level;
        int minCx = minQx >> 2, maxCx = maxQx >> 2, minCz = minQz >> 2, maxCz = maxQz >> 2;
        int cLenX = maxCx - minCx + 1;
        LevelChunk[] chunks = s.chunks;
        if (fromChunks) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                int row = (cz - minCz) * cLenX;
                for (int cx = minCx; cx <= maxCx; cx++) {
                    chunks[row + (cx - minCx)] = level.getChunkSource().getChunkNow(cx, cz);
                }
            }
        }
        int qLenX = maxQx - minQx + 1, strideY = qLenX * (maxQz - minQz + 1);
        Biome first = null;
        boolean same = true;
        for (int dy = 0; dy < 2; dy++) {
            int qy = qy0 + dy, yBase = dy * strideY;
            for (int qz = minQz; qz <= maxQz; qz++) {
                int zBase = yBase + (qz - minQz) * qLenX, cRow = ((qz >> 2) - minCz) * cLenX;
                for (int qx = minQx; qx <= maxQx; qx++) {
                    Biome biome;
                    if (fromChunks) {
                        LevelChunk chunk = chunks[cRow + ((qx >> 2) - minCx)];
                        biome = (chunk != null ? chunk.getNoiseBiome(qx, qy, qz) : level.getUncachedNoiseBiome(qx, qy, qz)).value();
                    } else {
                        biome = noiseSource.getNoiseBiome(qx, qy, qz).value();
                    }
                    dst[zBase + (qx - minQx)] = biome;
                    if (first == null) {
                        first = biome;
                    } else if (biome != first) {
                        same = false;
                    }
                }
            }
        }
        return same ? first : null;
    }

    /** Exact replica of {@link BiomeManager#getBiome(BlockPos)}'s 8-corner Voronoi selection. */
    private static int voronoiWinner(long seed, int qx, int qy, int qz, double d0, double d1, double d2) {
        int best = 0;
        double bestDist = Double.POSITIVE_INFINITY;
        for (int corner = 0; corner < 8; corner++) {
            boolean bx = (corner & 4) == 0, by = (corner & 2) == 0, bz = (corner & 1) == 0;
            int cx = bx ? qx : qx + 1, cy = by ? qy : qy + 1, cz = bz ? qz : qz + 1;
            long st = LinearCongruentialGenerator.next(seed, cx);
            st = LinearCongruentialGenerator.next(st, cy);
            st = LinearCongruentialGenerator.next(st, cz);
            st = LinearCongruentialGenerator.next(st, cx);
            st = LinearCongruentialGenerator.next(st, cy);
            st = LinearCongruentialGenerator.next(st, cz);
            double f0 = getFiddle(st);
            double f1 = getFiddle(st = LinearCongruentialGenerator.next(st, seed));
            double f2 = getFiddle(LinearCongruentialGenerator.next(st, seed));
            double dist = Mth.square((bz ? d2 : d2 - 1.0) + f2)
                    + Mth.square((by ? d1 : d1 - 1.0) + f1)
                    + Mth.square((bx ? d0 : d0 - 1.0) + f0);
            if (bestDist > dist) {
                best = corner;
                bestDist = dist;
            }
        }
        return best;
    }

    private static double getFiddle(long s) {
        return ((double) ((s >> 24) & 1023L) / 1024.0 - 0.5) * 0.9;
    }
    //?}

    private static void horizontalWindow(int[] rawRow, int w, int base, int[] hR, int[] hG, int[] hB) {
        int sr = 0, sg = 0, sb = 0;
        for (int rx = 0; rx < w; rx++) {
            int c = rawRow[rx];
            sr += (c & 0xFF0000) >> 16;
            sg += (c & 0xFF00) >> 8;
            sb += c & 0xFF;
        }
        hR[base] = sr; hG[base] = sg; hB[base] = sb;
        for (int lx = 1; lx < 16; lx++) {
            int add = rawRow[lx + w - 1], sub = rawRow[lx - 1];
            hR[base + lx] = sr += ((add & 0xFF0000) >> 16) - ((sub & 0xFF0000) >> 16);
            hG[base + lx] = sg += ((add & 0xFF00) >> 8) - ((sub & 0xFF00) >> 8);
            hB[base + lx] = sb += (add & 0xFF) - (sub & 0xFF);
        }
    }

    private static void verticalWindow(int w, int[] hR, int[] hG, int[] hB,
                                       int[] colR, int[] colG, int[] colB, int[] out) {
        int area = w * w;
        //? >=26.1
        /*int alpha = 0xFF000000;*/
        //? <26.1
        int alpha = 0;
        Arrays.fill(colR, 0); Arrays.fill(colG, 0); Arrays.fill(colB, 0);
        for (int rz = 0; rz < w; rz++) {
            int base = rz << 4;
            for (int lx = 0; lx < 16; lx++) {
                colR[lx] += hR[base + lx];
                colG[lx] += hG[base + lx];
                colB[lx] += hB[base + lx];
            }
        }
        for (int lx = 0; lx < 16; lx++) {
            out[lx] = alpha | (colR[lx] / area & 0xFF) << 16 | (colG[lx] / area & 0xFF) << 8 | colB[lx] / area & 0xFF;
        }
        for (int lz = 1; lz < 16; lz++) {
            int addBase = (lz + w - 1) << 4, subBase = (lz - 1) << 4, outBase = lz << 4;
            for (int lx = 0; lx < 16; lx++) {
                int sr = colR[lx] += hR[addBase + lx] - hR[subBase + lx];
                int sg = colG[lx] += hG[addBase + lx] - hG[subBase + lx];
                int sb = colB[lx] += hB[addBase + lx] - hB[subBase + lx];
                out[outBase + lx] = alpha | (sr / area & 0xFF) << 16 | (sg / area & 0xFF) << 8 | sb / area & 0xFF;
            }
        }
    }

    /** Per-thread reusable buffers so biome blending allocates nothing per layer. */
    static final class Scratch {
        //? <26.4 {
        final Biome[] quarts = new Biome[MAX_QSPAN * MAX_QSPAN * 2];
        final Biome[] cellUniform = new Biome[MAX_QSPAN * MAX_QSPAN];
        final LevelChunk[] chunks = new LevelChunk[25];
        final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        //?} else {
        /*final ChunkAccess[] chunks = new ChunkAccess[9];*/
        //?}
        final int[] result = new int[256];
        final int[] rawRow = new int[MAX_SIDE];
        final int[] hR = new int[MAX_SIDE * 16], hG = new int[MAX_SIDE * 16], hB = new int[MAX_SIDE * 16];
        final int[] colR = new int[16], colG = new int[16], colB = new int[16];
    }
}
