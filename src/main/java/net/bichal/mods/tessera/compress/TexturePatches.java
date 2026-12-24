package net.bichal.mods.tessera.compress;

import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.stream.IntStream;

/**
 * {@code variedTextures}: how a texture that repeats can look different from block to block without a seam. Turning it, as the game does with
 * dirt or sand, cuts through everything that lies on a block's edge. Here the texture stays as it is, which fits together, and patches of
 * it, in the middle of each block and over each corner, show it shifted instead. Where a patch ends is worked out as when an engine's tools
 * make a texture tile: along the way through its texels where the two differ least, a minimum cut of the graph they make.
 *
 * <p>The texture is looked at in a grid of up to {@value #CELLS}x{@value #CELLS} cells. The middles' diamonds and the corners' cover it
 * between them, so that a cell belongs to one of either.
 */
final class TexturePatches {

    /** Most cells a side. */
    static final int CELLS = 32;
    /** Shifts to choose from, for a middle and for a corner. */
    static final int WAYS = 4;
    /** Floats: a bit per cell and shift, 16 to a float, and then the shifts of the middle and those of the corner, x + 64 y. */
    static final int FLOATS = CELLS * CELLS * WAYS / 16 + 2 * WAYS;

    /** Shifts whose patch is cut out, of those that look best along the edge of the diamond. */
    private static final int TRIED = 10;
    /** Texture that does not go on over its own edge, by how much more changes there than along its other rows. */
    private static final double SEAM = 1.5;
    /** Worst cut, by how much the two may differ along it compared with how much one texel does from the next. */
    private static final double CUT = 1.25;

    private final int n;
    private final float[][] colour;
    private final int[] sources = new int[CELLS * CELLS];
    private int sourceCount;

    private TexturePatches(int n, float[][] colour) {
        this.n = n;
        this.colour = colour;
    }

    /**
     * @param texels RGBA, as the game keeps them
     * @return what the shaders need, or null for a texture that is not square, does not repeat, or has nothing that could be shifted
     *         without being seen
     */
    static float[] cut(IntBuffer texels, int width, int height) {
        int n = Math.min(width, CELLS);
        if (width != height || width < 8 || width % n != 0) {
            return null;
        }
        TexturePatches patches = new TexturePatches(n, cells(texels, width, n));
        double each = patches.grain();
        if (each < 0.5 || !patches.repeats()) {
            return null;
        }
        float[] out = new float[FLOATS];
        for (int corner = 0; corner < 2; corner++) {
            List<Patch> best = patches.best(corner == 1, each);
            if (best.isEmpty()) {
                return null;
            }
            for (int way = 0; way < WAYS; way++) {
                Patch patch = best.get(way % best.size());
                for (int i = 0; i < n * n; i++) {
                    if (patch.covered[i]) {
                        out[i * WAYS / 16] += 1 << i * WAYS % 16 + way;
                    }
                }
                out[CELLS * CELLS * WAYS / 16 + corner * WAYS + way] = patch.x + 64 * patch.y;
            }
        }
        return out;
    }

    private static float[][] cells(IntBuffer texels, int size, int n) {
        int each = size / n;
        float[][] colour = new float[n * n][3];
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int rgba = texels.get(y * size + x);
                float[] sum = colour[y / each * n + x / each];
                for (int c = 0; c < 3; c++) {
                    sum[c] += (rgba >>> 8 * c & 255) / (float) (each * each);
                }
            }
        }
        return colour;
    }

    private double apart(int a, int b) {
        float[] p = colour[a], q = colour[b];
        return Math.sqrt((p[0] - q[0]) * (p[0] - q[0]) + (p[1] - q[1]) * (p[1] - q[1]) + (p[2] - q[2]) * (p[2] - q[2]));
    }

    private int at(int x, int y) {
        return Math.floorMod(y, n) * n + Math.floorMod(x, n);
    }

    /** How much a cell differs from the next one, for half of them: lines drawn on the texture do not count for that. */
    private double grain() {
        double[] steps = new double[2 * n * n];
        for (int i = 0; i < n * n; i++) {
            steps[2 * i] = apart(i, at(i % n + 1, i / n));
            steps[2 * i + 1] = apart(i, at(i % n, i / n + 1));
        }
        Arrays.sort(steps);
        return steps[n * n];
    }

    /** Whether no more changes over the texture's edge than from one of its rows to another. */
    private boolean repeats() {
        double[] across = new double[n], down = new double[n];
        for (int i = 0; i < n * n; i++) {
            across[i % n] += apart(i, at(i % n + 1, i / n));
            down[i / n] += apart(i, at(i % n, i / n + 1));
        }
        return across[n - 1] <= SEAM * Arrays.stream(across, 0, n - 1).max().orElse(0)
                && down[n - 1] <= SEAM * Arrays.stream(down, 0, n - 1).max().orElse(0);
    }

    /** A shift, and the cells that show the texture shifted by it. */
    private record Patch(int x, int y, boolean[] covered, double seen) {
    }

    /** From the middle of the diamond, in cells, the way a rook goes: up to {@code n / 2 - 1} for a middle, and one more for a corner. */
    private double reach(int i, boolean corner) {
        double x = i % n + 0.5, y = i / n + 0.5;
        return corner ? Math.min(x, n - x) + Math.min(y, n - y) : Math.abs(x - n / 2.0) + Math.abs(y - n / 2.0);
    }

    private boolean within(int i, boolean corner) {
        return Math.abs(i % n + 0.5 - n / 2.0) + Math.abs(i / n + 0.5 - n / 2.0) < n / 2.0 != corner;
    }

    private int around(int a, int b) {
        int apart = Math.floorMod(a - b, n);
        return Math.min(apart, n - apart);
    }

    private List<Patch> best(boolean corner, double each) {
        List<int[]> shifts = new ArrayList<>();
        List<Double> looks = new ArrayList<>();
        // Around the diamond; every second one is enough of a fine grid.
        int[] edge = IntStream.range(0, n * n)
                .filter(i -> within(i, corner) && reach(i, corner) > n * 0.31 && (n < 24 || (i % n + i / n) % 2 == 0)).toArray();
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                if (around(x, 0) + around(y, 0) < n / 4) {
                    continue;
                }
                double sum = 0;
                for (int i : edge) {
                    sum += Math.min(apart(i, at(i % n + x, i / n + y)), 3 * each);
                }
                shifts.add(new int[]{x, y});
                looks.add(sum);
            }
        }
        Integer[] order = new Integer[shifts.size()];
        Arrays.setAll(order, i -> i);
        Arrays.sort(order, Comparator.comparingDouble(looks::get));
        List<int[]> tried = new ArrayList<>();
        for (int i = 0; i < order.length && tried.size() < TRIED; i++) {
            int[] shift = shifts.get(order[i]);
            if (tried.stream().allMatch(t -> around(t[0], shift[0]) + around(t[1], shift[1]) >= Math.max(2, n / 8))) {
                tried.add(shift);
            }
        }
        List<Patch> patches = new ArrayList<>();
        for (int[] shift : tried) {
            Patch patch = patch(shift[0], shift[1], corner, each);
            if (patch.seen <= CUT) {
                patches.add(patch);
            }
        }
        patches.sort(Comparator.comparingDouble(Patch::seen));
        return patches.subList(0, Math.min(WAYS, patches.size()));
    }

    private static final int[] STEP_X = {1, 0, -1, 0}, STEP_Y = {0, 1, 0, -1};

    /** The minimum cut between the middle of the diamond, which is shifted, and what is around it, which is not. */
    private Patch patch(int x, int y, boolean corner, double each) {
        int cells = n * n;
        double[] differ = new double[cells];
        for (int i = 0; i < cells; i++) {
            differ[i] = apart(i, at(i % n + x, i / n + y));
        }
        int[][] left = new int[4][cells];
        int[] out = new int[cells];
        sourceCount = 0;
        for (int i = 0; i < cells; i++) {
            if (!within(i, corner)) {
                continue;
            }
            if (reach(i, corner) <= n * 0.31) {
                sources[sourceCount++] = i;
            }
            for (int d = 0; d < 4; d++) {
                int next = at(i % n + STEP_X[d], i / n + STEP_Y[d]), cost = (int) (16 * (differ[i] + differ[next])) + 1;
                if (within(next, corner)) {
                    left[d][i] = cost;
                } else {
                    out[i] += cost;
                }
            }
        }
        int[] level = new int[cells], queue = new int[cells], turn = new int[cells];
        while (levels(left, out, level, queue)) {
            Arrays.fill(turn, 0);
            for (int s = 0; s < sourceCount; s++) {
                while (push(sources[s], Integer.MAX_VALUE, left, out, level, turn) > 0) {
                    // until no way is left
                }
            }
        }
        // What can still be reached from the middle is on its side of the cut.
        boolean[] covered = new boolean[cells];
        double seen = 0;
        int edges = 0;
        for (int i = 0; i < cells; i++) {
            covered[i] = level[i] > 0;
        }
        for (int i = 0; i < cells; i++) {
            for (int d = 0; d < 2; d++) {
                int next = at(i % n + STEP_X[d], i / n + STEP_Y[d]);
                if (covered[i] != covered[next]) {
                    seen += differ[i] + differ[next];
                    edges++;
                }
            }
        }
        return new Patch(x, y, covered, edges == 0 ? 0 : seen / (2 * edges * each));
    }

    /** Numbers the cells by how many steps they are from the middle, 1 for those in it and 0 for none. */
    private boolean levels(int[][] left, int[] out, int[] level, int[] queue) {
        Arrays.fill(level, 0);
        int end = 0;
        for (int s = 0; s < sourceCount; s++) {
            level[sources[s]] = 1;
            queue[end++] = sources[s];
        }
        boolean through = false;
        for (int start = 0; start < end; start++) {
            int i = queue[start];
            through |= out[i] > 0;
            for (int d = 0; d < 4; d++) {
                int next = left[d][i] > 0 ? at(i % n + STEP_X[d], i / n + STEP_Y[d]) : i;
                if (level[next] == 0) {
                    level[next] = level[i] + 1;
                    queue[end++] = next;
                }
            }
        }
        return through;
    }

    private int push(int i, int most, int[][] left, int[] out, int[] level, int[] turn) {
        for (; turn[i] < 5; turn[i]++) {
            int d = turn[i];
            if (d == 4) {
                if (out[i] > 0) {
                    int amount = Math.min(most, out[i]);
                    out[i] -= amount;
                    return amount;
                }
                continue;
            }
            int next = left[d][i] > 0 ? at(i % n + STEP_X[d], i / n + STEP_Y[d]) : i;
            if (level[next] == level[i] + 1) {
                int amount = push(next, Math.min(most, left[d][i]), left, out, level, turn);
                if (amount > 0) {
                    left[d][i] -= amount;
                    left[d + 2 & 3][next] += amount;
                    return amount;
                }
            }
        }
        return 0;
    }
}
