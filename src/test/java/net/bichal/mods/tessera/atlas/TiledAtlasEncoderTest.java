package net.bichal.mods.tessera.atlas;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TiledAtlasEncoderTest {
    @Test
    void checksBaseBytesBeforeNarrowing() {
        assertFalse(TiledAtlasEncoder.required(16384, 16384));
        assertTrue(TiledAtlasEncoder.required(32768, 16384));
        assertTrue(TiledAtlasEncoder.required(32768, 32768));
    }

    @Test
    void stripsCoverEveryBlockRowIncludingPartialLastStrip() {
        for (int block : new int[]{4, 6}) {
            int rows = TiledAtlasEncoder.stripHeight(32768, block, 4);
            assertTrue(rows > 0 && rows < 32768);
            assertTrue(MipChainBuilder.chainBytes(32768, rows, 4) <= Integer.MAX_VALUE);
            for (int level = 0; level <= 4; level++) {
                assertEquals(0, (rows >> level) % block);
                int total = 0;
                for (int y = 0; y < 32768; y += rows) {
                    int count = Math.min(rows, 32768 - y) >> level;
                    total += (count + block - 1) / block;
                }
                assertEquals(((32768 >> level) + block - 1) / block, total);
            }
        }
    }
}
