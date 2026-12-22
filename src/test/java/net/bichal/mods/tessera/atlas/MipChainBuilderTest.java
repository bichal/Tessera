package net.bichal.mods.tessera.atlas;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MipChainBuilderTest {

    /** Levels already in the buffer, as the game made them, are handed out as they are, not averaged again. */
    @Test
    void levelsInPlaceAreLeftAlone() {
        int[][] sizes = {{16, 8}, {8, 4}, {4, 2}, {2, 1}, {1, 1}};
        ByteBuffer chain = ByteBuffer.allocateDirect((int) MipChainBuilder.chainBytes(16, 8, 4));
        int at = 0;
        for (int level = 0; level < sizes.length; level++) {
            for (int i = 0; i < sizes[level][0] * sizes[level][1] * 4; i++) {
                chain.put(at++, (byte) (level + 1));
            }
        }
        assertEquals(chain.capacity(), at);
        chain.position(5); // wherever whoever filled it left it
        List<MipChainBuilder.MipLevel> levels = MipChainBuilder.levelsOf(chain, 16, 8, sizes.length);
        assertEquals(sizes.length, levels.size());
        for (int level = 0; level < sizes.length; level++) {
            MipChainBuilder.MipLevel got = levels.get(level);
            assertEquals(sizes[level][0], got.width());
            assertEquals(sizes[level][1], got.height());
            assertEquals(got.width() * got.height() * 4, got.rgba8().remaining());
            for (int i = 0; i < got.rgba8().remaining(); i++) {
                assertEquals(level + 1, got.rgba8().get(i));
            }
        }
    }
}
