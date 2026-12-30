package net.bichal.mods.tessera.atlas;

import net.bichal.mods.tessera.atlas.MipChainBuilder.MipLevel;
import net.bichal.mods.tessera.atlas.StripOrder.Slot;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StripOrderTest {
    @Test
    void oneColourChangeOnlyInvalidatesOneIndependentStrip() {
        float[] colours = new float[4096 * 4];
        Random random = new Random(5);
        for (int i = 0; i < colours.length; i++) {
            colours[i] = i % 4 == 3 ? 255 : random.nextInt(256);
        }
        String[][] before = keys(colours);
        for (int channel = 0; channel < 3; channel++) {
            colours[channel] = 255 - colours[channel];
        }
        String[][] after = keys(colours);
        assertTrue(changed(before[0], after[0]) > 1);
        assertEquals(1, changed(before[1], after[1]));
    }

    private static long changed(String[] before, String[] after) {
        return IntStream.range(0, before.length).filter(i -> !before[i].equals(after[i])).count();
    }

    private static String[][] keys(float[] colours) {
        int count = colours.length / 4;
        int[] size = new int[count], x = new int[count], y = new int[count];
        Arrays.fill(size, 16);
        Arrays.setAll(x, i -> i % 32 * 16);
        Arrays.setAll(y, i -> i / 32 * 16);
        int[] places = SpriteOrder.arrange(size, size, x, y, colours, new boolean[count]);
        Slot[] slots = new Slot[count];
        Arrays.setAll(slots, i -> new Slot("sprite/" + i, x[places[i]], y[places[i]], 16, 16));
        StripOrder order = new StripOrder(slots, 4);
        assertEquals(2, order.last);
        // One representative pixel per sprite in both the arranged and cache layouts.
        String[][] keys = new String[2][8];
        for (int layout = 0; layout < 2; layout++) {
            ByteBuffer pixels = ByteBuffer.allocate(count * 4);
            for (int i = 0; i < count; i++) {
                int owner = layout == 0 ? i : order.owner(i);
                for (int channel = 0; channel < 4; channel++) {
                    pixels.put(places[i] * 4 + channel, (byte) colours[owner * 4 + channel]);
                }
            }
            int length = pixels.capacity() / 8;
            for (int i = 0; i < 8; i++) {
                var strip = new MipLevel(32, 16, pixels.slice(i * length, length));
                keys[layout][i] = TiledAtlasEncoder.stripKey(List.of(strip));
            }
        }
        return keys;
    }

    @Test
    void restoresCyclesAcrossRowsWithoutTouchingOtherSizesOrGaps() {
        Slot[] slots = {new Slot("c", 0, 0, 16, 16), new Slot("a", 16, 0, 16, 16),
                new Slot("b", 0, 16, 16, 16), new Slot("d", 16, 16, 32, 16)};
        StripOrder order = new StripOrder(slots, 4);
        for (int bytes : new int[]{8, 16}) {
            for (int level = 0; level <= order.last; level++) {
                int side = 4 >> level;
                int stride = 3 * side * bytes;
                ByteBuffer blocks = ByteBuffer.allocateDirect(stride * side * 2);
                ByteBuffer expected = ByteBuffer.allocate(blocks.capacity());
                for (int i = 0; i < slots.length; i++) {
                    Slot slot = slots[i];
                    int start = (slot.y() >> (level + 2)) * stride + (slot.x() >> (level + 2)) * bytes;
                    for (int row = 0; row < side; row++) {
                        for (int j = 0; j < (slot.width() >> (level + 2)) * bytes; j++) {
                            int at = start + row * stride + j;
                            blocks.put(at, (byte) (order.owner(i) * 71 + row + j));
                            expected.put(at, (byte) (i * 71 + row + j));
                        }
                    }
                }
                order.restore(blocks, 48, level, bytes);
                assertEquals(expected, blocks);
            }
        }
    }

    @Test
    void respectsRetainedLevelsAndUnalignedOrigins() {
        assertEquals(0, new StripOrder(new Slot[]{new Slot("a", 0, 0, 32, 32)}, 0).last);
        assertTrue(new StripOrder(new Slot[]{new Slot("a", 2, 0, 16, 16)}, 4).last < 0);
    }
}
