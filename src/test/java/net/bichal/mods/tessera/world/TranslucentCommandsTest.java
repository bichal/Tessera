package net.bichal.mods.tessera.world;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11C;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class TranslucentCommandsTest {

    /**
     * Proves empirically over random camera positions (including negative coordinates, exact grid boundaries, and points outside
     * the grid) that ordering axis-aligned grid regions by descending L1 grid distance draws every occluded region strictly before
     * any region that occludes it, and that equal-distance regions are never hit by the same ray. Also verifies two-level order:
     * region by region far to near, and within each region section by section far to near.
     */
    @Test
    void regionByRegionFarToNearIsCorrectBackToFrontOrderForGridBoxes() {
        Random random = new Random(20261226L);
        int regionSize = 128;
        // Build a 5x3x5 grid of regions around the origin, plus test with shifted camera positions.
        List<int[]> regions = new ArrayList<>();
        for (int rx = -2; rx <= 2; rx++) {
            for (int ry = -1; ry <= 1; ry++) {
                for (int rz = -2; rz <= 2; rz++) {
                    regions.add(new int[]{rx * regionSize, ry * regionSize, rz * regionSize});
                }
            }
        }
        double[][] specialCameras = {
                {0.0, 0.0, 0.0},
                {-128.0, 64.0, 128.0},
                {127.9999, -0.0001, -128.0001},
                {0.5, 400.0, 0.5},      // far above the grid
                {-300.0, -200.0, 300.0} // outside the grid on all three axes
        };
        int totalCameras = specialCameras.length + 200;
        for (int c = 0; c < totalCameras; c++) {
            double cx, cy, cz;
            if (c < specialCameras.length) {
                cx = specialCameras[c][0];
                cy = specialCameras[c][1];
                cz = specialCameras[c][2];
            } else {
                cx = (random.nextDouble() * 8.0 - 4.0) * regionSize;
                cy = (random.nextDouble() * 6.0 - 3.0) * regionSize;
                cz = (random.nextDouble() * 8.0 - 4.0) * regionSize;
            }
            TranslucentCommands<int[], Object> commands = new TranslucentCommands<>();
            // Add in arbitrary order to ensure ordering does not rely on input order.
            for (int[] r : regions) {
                commands.addRegional(r[0], r[1], r[2], r, 0, 0L, 6, GL11C.GL_UNSIGNED_SHORT);
            }
            commands.order(cx, cy, cz);
            Map<Long, Integer> drawIndex = new HashMap<>();
            Map<Long, Integer> l1Distance = new HashMap<>();
            int cellX = TranslucentCommands.cell(cx), cellY = TranslucentCommands.cell(cy), cellZ = TranslucentCommands.cell(cz);
            for (int i = 0; i < commands.bucketCount(); i++) {
                var b = commands.bucket(i);
                long key = TranslucentCommands.key(b.rx, b.ry, b.rz);
                drawIndex.put(key, i);
                l1Distance.put(key, TranslucentCommands.distance(b.rx, b.ry, b.rz, cellX, cellY, cellZ));
            }

            // Cast random rays from the camera through the grid.
            for (int ray = 0; ray < 250; ray++) {
                double dx = random.nextGaussian();
                double dy = random.nextGaussian();
                double dz = random.nextGaussian();
                if (dx * dx + dy * dy + dz * dz < 1e-12) {
                    continue;
                }
                List<Hit> hits = new ArrayList<>();
                for (int[] r : regions) {
                    double tEnter = rayBoxEnter(cx, cy, cz, dx, dy, dz, r[0], r[1], r[2], regionSize);
                    if (tEnter >= 0) {
                        long key = TranslucentCommands.key(r[0], r[1], r[2]);
                        hits.add(new Hit(tEnter, drawIndex.get(key), l1Distance.get(key)));
                    }
                }
                hits.sort(Comparator.comparingDouble(h -> h.tEnter));
                for (int i = 0; i + 1 < hits.size(); i++) {
                    Hit nearer = hits.get(i);
                    Hit farther = hits.get(i + 1);
                    // Farther region must have strictly greater L1 distance and be drawn strictly earlier.
                    assertTrue(farther.l1 > nearer.l1,
                            "Expected farther L1 > nearer L1 at cam=(" + cx + "," + cy + "," + cz + ")");
                    assertTrue(farther.drawIndex < nearer.drawIndex,
                            "Farther region must be drawn before nearer region at cam=(" + cx + "," + cy + "," + cz + ")");
                }
            }
        }
    }

    /** Two-level grid test: region by region far to near, and within each region 16x16x16 sections far to near. */
    @Test
    void twoLevelRegionThenSectionOrderIsStrictlyBackToFront() {
        Random random = new Random(99887766L);
        int regionSize = 128, sectionSize = 16;
        // 2x2x2 regions = 16x16x16 sections; sample 120 random sections across all 8 regions per camera.
        for (int c = 0; c < 80; c++) {
            double cx = (random.nextDouble() * 3.0 - 1.5) * regionSize;
            double cy = (random.nextDouble() * 3.0 - 1.5) * regionSize;
            double cz = (random.nextDouble() * 3.0 - 1.5) * regionSize;
            int secCamX = (int) Math.floor(cx) >> 4;
            int secCamY = (int) Math.floor(cy) >> 4;
            int secCamZ = (int) Math.floor(cz) >> 4;

            List<int[]> sections = new ArrayList<>();
            for (int sx = -4; sx < 4; sx++) {
                for (int sy = -2; sy < 2; sy++) {
                    for (int sz = -4; sz < 4; sz++) {
                        // Straddle the region boundary at 0 across [-64, 64) in x/z and [-32, 32) in y.
                        sections.add(new int[]{sx * sectionSize, sy * sectionSize, sz * sectionSize});
                    }
                }
            }
            // Vanilla unobstructed BFS order: descending Manhattan section distance (farthest first).
            sections.sort((a, b) -> Integer.compare(
                    Math.abs((b[0] >> 4) - secCamX) + Math.abs((b[1] >> 4) - secCamY) + Math.abs((b[2] >> 4) - secCamZ),
                    Math.abs((a[0] >> 4) - secCamX) + Math.abs((a[1] >> 4) - secCamY) + Math.abs((a[2] >> 4) - secCamZ)));

            TranslucentCommands<Integer, Object> commands = new TranslucentCommands<>();
            for (int idx = 0; idx < sections.size(); idx++) {
                int[] s = sections.get(idx);
                int rx = s[0] & ~VertexRegion.MASK;
                int ry = s[1] & ~VertexRegion.MASK;
                int rz = s[2] & ~VertexRegion.MASK;
                commands.addRegional(rx, ry, rz, 0, idx, idx * 12L, 6, GL11C.GL_UNSIGNED_SHORT);
            }
            commands.order(cx, cy, cz);

            int[] drawOrder = new int[sections.size()];
            int pos = 0;
            for (int bi = 0; bi < commands.bucketCount(); bi++) {
                var b = commands.bucket(bi);
                for (int si = 0; si < b.stepCount(); si++) {
                    var step = b.step(si);
                    for (int k = 0; k < step.bases.remaining(); k++) {
                        drawOrder[step.bases.get(k)] = pos++;
                    }
                }
            }
            assertEquals(sections.size(), pos);

            for (int ray = 0; ray < 200; ray++) {
                double dx = random.nextGaussian(), dy = random.nextGaussian(), dz = random.nextGaussian();
                if (dx * dx + dy * dy + dz * dz < 1e-12) {
                    continue;
                }
                List<Hit> hits = new ArrayList<>();
                for (int i = 0; i < sections.size(); i++) {
                    int[] s = sections.get(i);
                    double tEnter = rayBoxEnter(cx, cy, cz, dx, dy, dz, s[0], s[1], s[2], sectionSize);
                    if (tEnter >= 0) {
                        hits.add(new Hit(tEnter, drawOrder[i], 0));
                    }
                }
                hits.sort(Comparator.comparingDouble(h -> h.tEnter));
                for (int i = 0; i + 1 < hits.size(); i++) {
                    assertTrue(hits.get(i + 1).drawIndex < hits.get(i).drawIndex,
                            "Two-level draw order drew nearer section before farther section");
                }
            }
        }
    }

    /** Returns entry parameter t >= 0 if ray (ox,oy,oz) + t*(dx,dy,dz) passes through the interior of [bx,bx+s]^3, else -1. */
    private static double rayBoxEnter(double ox, double oy, double oz, double dx, double dy, double dz,
                                      int bx, int by, int bz, int s) {
        double tMin = 0.0, tMax = Double.POSITIVE_INFINITY;
        double[] o = {ox, oy, oz}, d = {dx, dy, dz}, b = {bx, by, bz};
        for (int a = 0; a < 3; a++) {
            double lo = b[a], hi = b[a] + s;
            if (Math.abs(d[a]) < 1e-12) {
                if (o[a] <= lo || o[a] >= hi) {
                    return -1.0;
                }
            } else {
                double t1 = (lo - o[a]) / d[a];
                double t2 = (hi - o[a]) / d[a];
                if (t1 > t2) {
                    double tmp = t1;
                    t1 = t2;
                    t2 = tmp;
                }
                tMin = Math.max(tMin, t1);
                tMax = Math.min(tMax, t2);
                if (tMax <= tMin + 1e-7) {
                    return -1.0;
                }
            }
        }
        return tMax > tMin + 1e-7 ? tMin : -1.0;
    }

    private record Hit(double tEnter, int drawIndex, int l1) {
    }

    @Test
    void preservesOrderAcrossIndexTypeSwitchesFallbacksGrowthAndClear() {
        Object regionA = new Object(), regionB = new Object();
        Object fallback1 = new Object(), fallback2 = new Object();
        TranslucentCommands<Object, Object> commands = new TranslucentCommands<>();
        // Region A at (0, 0, 0) and Region B at (-256, 0, 0). Camera at (10, 10, 10) -> B is farther (d=2) than A (d=0).
        for (int i = 0; i < 40; i++) {
            commands.addRegional(0, 0, 0, regionA, i * 4, i * 12L, 6, GL11C.GL_UNSIGNED_SHORT);
        }
        commands.addRegional(0, 0, 0, regionA, 400, 4800L, 60000, GL11C.GL_UNSIGNED_INT);
        commands.addFallback(0, 0, 0, fallback1);
        commands.addRegional(0, 0, 0, regionA, 800, 9600L, 12, GL11C.GL_UNSIGNED_SHORT);
        commands.addRegional(-256, 0, 0, regionB, 16, 24L, 18, GL11C.GL_UNSIGNED_SHORT);
        commands.addFallback(-256, 0, 0, fallback2);

        assertTrue(commands.hasRegional());
        assertTrue(commands.hasFallbacks());
        commands.order(10.0, 10.0, 10.0);

        assertEquals(2, commands.bucketCount());
        // Farther region B comes first.
        var b0 = commands.bucket(0);
        assertSame(regionB, b0.region);
        assertEquals(2, b0.stepCount());
        assertNull(b0.step(0).fallback);
        assertEquals(1, b0.step(0).counts.remaining());
        assertEquals(18, b0.step(0).counts.get(0));
        assertEquals(24L, b0.step(0).offsets.get(0));
        assertEquals(16, b0.step(0).bases.get(0));
        assertSame(fallback2, b0.step(1).fallback);

        // Nearer region A comes second, with 4 steps preserving exact order across indexType and fallback switches.
        var b1 = commands.bucket(1);
        assertSame(regionA, b1.region);
        assertEquals(4, b1.stepCount());
        assertEquals(GL11C.GL_UNSIGNED_SHORT, b1.step(0).indexType);
        assertEquals(40, b1.step(0).counts.remaining());
        for (int i = 0; i < 40; i++) {
            assertEquals(6, b1.step(0).counts.get(i));
            assertEquals(i * 12L, b1.step(0).offsets.get(i));
            assertEquals(i * 4, b1.step(0).bases.get(i));
        }
        assertEquals(GL11C.GL_UNSIGNED_INT, b1.step(1).indexType);
        assertEquals(60000, b1.step(1).counts.get(0));
        assertSame(fallback1, b1.step(2).fallback);
        assertEquals(GL11C.GL_UNSIGNED_SHORT, b1.step(3).indexType);
        assertEquals(12, b1.step(3).counts.get(0));
        assertEquals(9600L, b1.step(3).offsets.get(0));

        // Moving camera to (-250, 10, 10) reverses the region order without rebuilding commands.
        commands.order(-250.0, 10.0, 10.0);
        assertSame(regionA, commands.bucket(0).region);
        assertSame(regionB, commands.bucket(1).region);

        // Clear reuses buffers and resets flags.
        var reusedOffsets = commands.bucket(0).step(0).offsets;
        commands.clear();
        assertEquals(0, commands.bucketCount());
        assertFalse(commands.hasRegional());
        assertFalse(commands.hasFallbacks());
        commands.addRegional(0, 0, 0, regionA, 45, 8, 96L, 6, GL11C.GL_UNSIGNED_SHORT);
        commands.addFallback(0, 0, 0, fallback1);
        commands.addRegional(0, 0, 0, regionA, 45, 12, 120L, 12, GL11C.GL_UNSIGNED_SHORT);
        assertEquals(1, commands.bucketCount());
        assertEquals(3, commands.bucket(0).stepCount());
        assertSame(reusedOffsets, commands.bucket(0).step(0).offsets);
        assertEquals(1, reusedOffsets.remaining());
        assertEquals(96L, reusedOffsets.get(0));
        assertSame(fallback1, commands.bucket(0).step(1).fallback);
        assertEquals(120L, commands.bucket(0).step(2).offsets.get(0));
    }

    @Test
    void splitsAndMergesTaggedStepsInOrder() {
        TranslucentCommands<String, String> commands = new TranslucentCommands<>();
        commands.addRegional(0, 0, 0, "R0", 0, 0, 0L, 6, GL11C.GL_UNSIGNED_SHORT, -1);
        commands.addRegional(0, 0, 0, "R0", 0, 4, 12L, 6, GL11C.GL_UNSIGNED_SHORT, -1);
        commands.addRegional(0, 0, 0, "R0", 0, 8, 24L, 6, GL11C.GL_UNSIGNED_SHORT, 0);
        commands.addRegional(0, 0, 0, "R0", 0, 12, 36L, 6, GL11C.GL_UNSIGNED_SHORT, 0);
        commands.addRegional(0, 0, 0, "R0", 0, 16, 48L, 6, GL11C.GL_UNSIGNED_SHORT, 1);
        commands.addFallback(0, 0, 0, "fb");
        commands.addRegional(0, 0, 0, "R0", 0, 20, 60L, 6, GL11C.GL_UNSIGNED_SHORT, 1);

        var b = commands.bucket(0);
        assertEquals(5, b.stepCount());
        assertEquals(-1, b.step(0).tag);
        assertEquals(2, b.step(0).counts.remaining());
        assertEquals(0, b.step(1).tag);
        assertEquals(2, b.step(1).counts.remaining());
        assertEquals(1, b.step(2).tag);
        assertEquals(1, b.step(2).counts.remaining());
        assertEquals("fb", b.step(3).fallback);
        assertEquals(-1, b.step(3).tag);
        assertEquals(1, b.step(4).tag);
        assertEquals(60L, b.step(4).offsets.get(0));
    }
}
