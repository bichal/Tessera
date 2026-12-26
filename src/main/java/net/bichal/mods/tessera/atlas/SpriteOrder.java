package net.bichal.mods.tessera.atlas;

import com.mojang.blaze3d.platform.NativeImage;
import net.bichal.mods.tessera.compat.GameSprites;
import net.minecraft.client.renderer.texture.SpriteContents;
import org.lwjgl.system.MemoryUtil;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code arrangeAtlases}: which sprite goes where, among places of the same size.
 *
 * <p>On the smallest mip level a 16x16 sprite is one texel, and a compressed 4x4 block holds sixteen of them; on the
 * one before, four. The game places sprites of one size by name, so a block ends up with sixteen colours that have
 * nothing to do with each other, and no block format can hold those: from afar, bricks turned blue and planks green.
 * Here sprites that look alike share their blocks, on every level. Those whose colour changes as they are animated share
 * theirs with each other: a block has few colours to blend between, so with each new frame all sixteen would change a little,
 * and far away grass flickered. Nothing else changes: the atlas keeps its size, and each sprite still has a place of its own.
 */
public final class SpriteOrder {

    /** Red, green, blue and alpha, 0 to 255. */
    static final int FEATURES = 4;
    /** Texels looked at along each side of a sprite. */
    private static final int SAMPLES = 16;

    private SpriteOrder() {
    }

    /**
     * For each sprite, the index of the one whose place it takes.
     *
     * @param width    of each sprite with its padding, as {@code height}; only those of the same size change places
     * @param x        left edge of each one's place, {@code y} its top one
     * @param features {@link #FEATURES} per sprite: how they look
     * @param changing which of them have another colour with each frame
     */
    static int[] arrange(int[] width, int[] height, int[] x, int[] y, float[] features, boolean[] changing) {
        int[] takes = new int[width.length];
        Map<Long, List<Integer>> bySize = new HashMap<>();
        for (int i = 0; i < width.length; i++) {
            takes[i] = i;
            bySize.computeIfAbsent((long) width[i] << 32 | height[i], size -> new ArrayList<>()).add(i);
        }
        for (List<Integer> same : bySize.values()) {
            int[] places = places(same, width, height, x, y);
            Integer[] sprites = same.toArray(new Integer[0]);
            int moving = changingFirst(sprites, features, changing);
            arrange(sprites, 0, moving, features);
            arrange(sprites, moving, sprites.length, features);
            for (int i = 0; i < places.length; i++) {
                takes[sprites[i]] = places[i];
            }
        }
        return takes;
    }

    /**
     * The places in an order in which each {@link #BLOCK} that follow each other are one block, and any 4 of it a square. Blocks
     * with a gap, or with a sprite of another size in them, come last: they would shift all that follow.
     */
    private static int[] places(List<Integer> same, int[] width, int[] height, int[] x, int[] y) {
        Map<Long, Integer> taken = new HashMap<>();
        long[] order = new long[width.length];
        for (int i : same) {
            order[i] = interleave(x[i] / width[i]) | interleave(y[i] / height[i]) << 1;
            taken.merge(order[i] / BLOCK, 1, Integer::sum);
        }
        return same.stream().sorted(Comparator.<Integer>comparingInt(i -> taken.get(order[i] / BLOCK) == BLOCK ? 0 : 1)
                .thenComparingLong(i -> order[i]).thenComparingInt(i -> i)).mapToInt(i -> i).toArray();
    }

    /**
     * Moves the sprites whose colour changes to the front, and after them the ones with the most holes, until their last block is full:
     * leaves and flowers show the least of what they share it with.
     *
     * @return how many that is
     */
    private static int changingFirst(Integer[] sprites, float[] features, boolean[] changing) {
        int count = 0;
        for (int i : sprites) {
            count += changing[i] ? 1 : 0;
        }
        if (count == 0 || count == sprites.length) {
            return 0;
        }
        Arrays.sort(sprites, Comparator.<Integer>comparingInt(i -> changing[i] ? 0 : 1)
                .thenComparingDouble(i -> features[i * FEATURES + 3]).thenComparingInt(i -> i));
        return Math.min((count + BLOCK - 1) / BLOCK * BLOCK, sprites.length);
    }

    private static void arrange(Integer[] sprites, int from, int to, float[] features) {
        split(sprites, from, to, features);
        Integer[] part = Arrays.copyOfRange(sprites, from, to);
        refine(part, features);
        System.arraycopy(part, 0, sprites, from, part.length);
    }

    /** Halves the sprites along what they differ in most, again and again: neighbours in the result look alike. */
    private static void split(Integer[] sprites, int from, int to, float[] features) {
        if (to - from < 2) {
            return;
        }
        int widest = 0;
        double most = -1;
        for (int f = 0; f < FEATURES; f++) {
            double sum = 0, squares = 0;
            for (int i = from; i < to; i++) {
                double value = features[sprites[i] * FEATURES + f];
                sum += value;
                squares += value * value;
            }
            double variance = squares - sum * sum / (to - from);
            if (variance > most) {
                most = variance;
                widest = f;
            }
        }
        int by = widest;
        Arrays.sort(sprites, from, to, Comparator.<Integer>comparingDouble(i -> features[i * FEATURES + by]).thenComparingInt(i -> i));
        // A power of two on the left, so that the parts are the squares of the places.
        int middle = from + Integer.highestOneBit(to - from - 1);
        split(sprites, from, middle, features);
        split(sprites, middle, to, features);
    }

    /** The sprites that share a block on the smallest level. */
    private static final int BLOCK = 16;
    /** Blocks each one trades with: those whose colour is closest. */
    private static final int PARTNERS = 8;
    private static final int PASSES = 4;

    /** Swaps sprites between blocks of similar colour as long as that brings both closer to their means. */
    private static void refine(Integer[] sprites, float[] features) {
        int blocks = sprites.length / BLOCK; // the last, partial one stays as it is
        double[] sums = new double[blocks * FEATURES];
        for (int i = 0; i < blocks * BLOCK; i++) {
            for (int f = 0; f < FEATURES; f++) {
                sums[i / BLOCK * FEATURES + f] += features[sprites[i] * FEATURES + f];
            }
        }
        boolean changed = blocks > 1;
        for (int pass = 0; pass < PASSES && changed; pass++) {
            changed = false;
            for (int a = 0; a < blocks; a++) {
                for (int b : closest(a, sums, blocks)) {
                    while (swapBest(sprites, features, sums, a, b)) {
                        changed = true;
                    }
                }
            }
        }
        for (int block = 0; block < blocks; block++) { // the quarters of each block, for the level before
            split(sprites, block * BLOCK, (block + 1) * BLOCK, features);
        }
    }

    private static int[] closest(int block, double[] sums, int blocks) {
        int[] best = new int[Math.min(PARTNERS, blocks - 1)];
        double[] distances = new double[best.length];
        Arrays.fill(distances, Double.MAX_VALUE);
        for (int other = 0; other < blocks; other++) {
            double distance = 0;
            for (int f = 0; f < FEATURES; f++) {
                double d = sums[other * FEATURES + f] - sums[block * FEATURES + f];
                distance += d * d;
            }
            if (other == block || distance >= distances[best.length - 1]) {
                continue;
            }
            int at = best.length - 1;
            for (; at > 0 && distances[at - 1] > distance; at--) {
                distances[at] = distances[at - 1];
                best[at] = best[at - 1];
            }
            distances[at] = distance;
            best[at] = other;
        }
        return best;
    }

    /**
     * The swap between two blocks that helps most, if any does. The squared distances from the means add up to the
     * sum of all squares, which no swap changes, less the squares of each block's sum: those have to grow.
     */
    private static boolean swapBest(Integer[] sprites, float[] features, double[] sums, int a, int b) {
        double best = 1.0; // less than that is not worth it, and could go round in circles
        int first = -1, second = -1;
        for (int i = a * BLOCK; i < (a + 1) * BLOCK; i++) {
            for (int j = b * BLOCK; j < (b + 1) * BLOCK; j++) {
                double gain = 0;
                for (int f = 0; f < FEATURES; f++) {
                    double d = features[sprites[j] * FEATURES + f] - features[sprites[i] * FEATURES + f];
                    gain += 2 * d * (sums[a * FEATURES + f] - sums[b * FEATURES + f] + d);
                }
                if (gain > best) {
                    best = gain;
                    first = i;
                    second = j;
                }
            }
        }
        if (first < 0) {
            return false;
        }
        for (int f = 0; f < FEATURES; f++) {
            float d = features[sprites[second] * FEATURES + f] - features[sprites[first] * FEATURES + f];
            sums[a * FEATURES + f] += d;
            sums[b * FEATURES + f] -= d;
        }
        Integer moved = sprites[first];
        sprites[first] = sprites[second];
        sprites[second] = moved;
        return true;
    }

    /** The bits of a number with a 0 after each. */
    private static long interleave(long bits) {
        bits = (bits | bits << 16) & 0x0000FFFF0000FFFFL;
        bits = (bits | bits << 8) & 0x00FF00FF00FF00FFL;
        bits = (bits | bits << 4) & 0x0F0F0F0F0F0F0F0FL;
        bits = (bits | bits << 2) & 0x3333333333333333L;
        return (bits | bits << 1) & 0x5555555555555555L;
    }

    /** A sprite as the stitcher placed it: the corner of its padding. */
    public record Placed(SpriteContents contents, int x, int y, int padding) {
    }

    /** {@link #arrange} for an atlas. Any thread. */
    public static int[] checked(List<Placed> sprites) {
        int[] order = arrange(sprites);
        boolean[] taken = new boolean[sprites.size()];
        for (int i = 0; i < order.length; i++) {
            Placed sprite = sprites.get(i), place = sprites.get(order[i]);
            if (taken[order[i]] || sprite.contents().width() != place.contents().width() || sprite.contents().height() != place.contents().height()
                    || sprite.padding() != place.padding()) {
                throw new IllegalStateException("a sprite got the place of one of another size, or another's place");
            }
            taken[order[i]] = true;
        }
        return order;
    }

    public static int[] arrange(List<Placed> sprites) {
        int count = sprites.size();
        int[] width = new int[count], height = new int[count], x = new int[count], y = new int[count];
        float[] features = new float[count * FEATURES];
        boolean[] changing = new boolean[count];
        for (int i = 0; i < count; i++) {
            Placed sprite = sprites.get(i);
            width[i] = sprite.contents().width() + 2 * sprite.padding();
            height[i] = sprite.contents().height() + 2 * sprite.padding();
            x[i] = sprite.x();
            y[i] = sprite.y();
            look(sprite.contents(), 0, features, i * FEATURES);
            changing[i] = GameSprites.isAnimated(sprite.contents()) && changes(sprite.contents(), features, i * FEATURES);
        }
        return arrange(width, height, x, y, features, changing);
    }

    /** Of 255, in one channel: what a frame has to differ by from the first one. Water ripples, but its colour is the same. */
    private static final int CHANGE = 4;

    private static boolean changes(SpriteContents contents, float[] first, int at) {
        float[] frame = new float[FEATURES];
        for (int index : GameSprites.uniqueFrames(contents)) {
            look(contents, index, frame, 0);
            for (int f = 0; f < FEATURES; f++) {
                if (Math.abs(frame[f] - first[at + f]) >= CHANGE) {
                    return true;
                }
            }
        }
        return false;
    }

    /** The mean colour of a frame of a sprite, invisible texels left out, and its mean alpha. */
    private static void look(SpriteContents contents, int frame, float[] features, int at) {
        NativeImage image = contents.byMipLevel[0];
        long texels = GameSprites.texels(image);
        int across = Math.max(1, image.getWidth() / contents.width());
        int left = frame % across * contents.width(), top = frame / across * contents.height();
        if (top + contents.height() > image.getHeight()) {
            return;
        }
        int columns = Math.min(SAMPLES, contents.width()), rows = Math.min(SAMPLES, contents.height());
        long red = 0, green = 0, blue = 0, alpha = 0;
        for (int row = 0; row < rows; row++) {
            for (int column = 0; column < columns; column++) {
                int x = left + column * contents.width() / columns, y = top + row * contents.height() / rows;
                int abgr = texels != 0L ? MemoryUtil.memGetInt(texels + ((long) y * image.getWidth() + x) * 4) : GameSprites.abgr(image, x, y);
                int a = abgr >>> 24;
                red += (long) (abgr & 0xFF) * a;
                green += (long) (abgr >>> 8 & 0xFF) * a;
                blue += (long) (abgr >>> 16 & 0xFF) * a;
                alpha += a;
            }
        }
        if (alpha > 0) {
            features[at] = (float) red / alpha;
            features[at + 1] = (float) green / alpha;
            features[at + 2] = (float) blue / alpha;
        }
        features[at + 3] = (float) alpha / (rows * columns);
    }
}
