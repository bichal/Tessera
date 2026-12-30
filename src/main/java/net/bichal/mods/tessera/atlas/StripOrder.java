package net.bichal.mods.tessera.atlas;

import net.bichal.mods.tessera.compat.GameSprites;
import net.bichal.mods.tessera.compress.CompressionPipeline.Target;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Comparator;

/**
 * Cache whole BC blocks in a stable order. SpriteOrder still chooses every UV and every neighbour.
 * Equal-sized sprites can exchange places without affecting the encoded bytes only while they own
 * complete blocks. Shared levels are assembled and cached separately in the actual atlas layout.
 */
final class StripOrder {
    record Slot(String name, int x, int y, int width, int height) {
        private int offset(int level, int stride, int blockBytes) {
            return ((y >> (level + 2)) * stride + (x >> (level + 2))) * blockBytes;
        }
    }

    private final Slot[] slots;
    private final int[] owner;
    private final int[] source;
    final int last;

    static StripOrder of(TextureAtlasSprite[] sprites, Target target, int maxLevel, int retainFrom,
                         boolean ownMips) {
        if (maxLevel == 0 || target != Target.BC7 && target != Target.BC1) {
            return null;
        }
        Slot[] slots = new Slot[sprites.length];
        for (int i = 0; i < sprites.length; i++) {
            var sprite = sprites[i];
            var contents = sprite.contents();
            if (GameSprites.padding(sprite) != 0) {
                return null;
            }
            slots[i] = new Slot(contents.name().toString(), sprite.getX(), sprite.getY(),
                    contents.width(), contents.height());
        }
        StripOrder order = new StripOrder(slots, Math.min(maxLevel, retainFrom - 1));
        // Generated mips inherit the base order. Never downsample across rearranged boundaries.
        return order.last < 0 || !ownMips && order.last < maxLevel ? null : order;
    }

    StripOrder(Slot[] slots, int limit) {
        this.slots = slots;
        int aligned = limit;
        for (Slot slot : slots) {
            int grid = slot.x | slot.y | slot.width | slot.height;
            aligned = Math.min(aligned, Integer.numberOfTrailingZeros(grid) - 2);
        }
        last = aligned;
        owner = new int[slots.length];
        source = new int[slots.length];
        Integer[] positions = new Integer[slots.length];
        Arrays.setAll(positions, i -> i);
        Integer[] names = positions.clone();
        Comparator<Integer> size = Comparator.<Integer>comparingInt(i -> slots[i].width)
                .thenComparingInt(i -> slots[i].height);
        Arrays.sort(positions, size.thenComparingInt(i -> slots[i].y).thenComparingInt(i -> slots[i].x));
        Arrays.sort(names, size.thenComparing(i -> slots[i].name));
        for (int i = 0; i < names.length; i++) {
            owner[positions[i]] = names[i];
            source[names[i]] = positions[i];
        }
    }

    int owner(int slot) {
        return owner[slot];
    }

    /** Restore the actual permutation in place after all strips arrive. Scratch is one sprite row. */
    void restore(ByteBuffer blocks, int width, int level, int blockBytes) {
        int stride = ((width >> level) + 3) / 4;
        boolean[] done = new boolean[slots.length];
        byte[] row = new byte[0];
        for (int start = 0; start < slots.length; start++) {
            if (done[start] || source[start] == start) {
                continue;
            }
            int length = (slots[start].width >> (level + 2)) * blockBytes;
            int rows = slots[start].height >> (level + 2);
            if (row.length < length) {
                row = new byte[length];
            }
            for (int y = 0; y < rows; y++) {
                int delta = y * stride * blockBytes;
                int dest = slots[start].offset(level, stride, blockBytes) + delta;
                blocks.get(dest, row, 0, length);
                int current = start;
                while (source[current] != start) {
                    done[current] = true;
                    current = source[current];
                    int from = slots[current].offset(level, stride, blockBytes) + delta;
                    blocks.put(dest, blocks, from, length);
                    dest = from;
                }
                done[current] = true;
                blocks.put(dest, row, 0, length);
            }
        }
    }
}
