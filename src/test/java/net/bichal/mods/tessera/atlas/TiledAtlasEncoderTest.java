package net.bichal.mods.tessera.atlas;

import net.bichal.mods.tessera.atlas.MipChainBuilder.MipLevel;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertNotEquals;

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

    @Test
    void stripKeysIncludeMipPixelsAndShapeWithoutConsumingBuffers() {
        ByteBuffer base = ByteBuffer.allocate(64);
        ByteBuffer mip = ByteBuffer.allocate(16);
        var levels = List.of(new MipLevel(4, 4, base), new MipLevel(2, 2, mip));
        String original = TiledAtlasEncoder.stripKey(levels);
        assertEquals(0, base.position());
        assertEquals(0, mip.position());
        mip.put(15, (byte) 1);
        assertNotEquals(original, TiledAtlasEncoder.stripKey(levels));
        mip.put(15, (byte) 0);
        assertEquals(original, TiledAtlasEncoder.stripKey(levels));
        assertNotEquals(original, TiledAtlasEncoder.stripKey(List.of(new MipLevel(8, 2, base), levels.get(1))));
        base.put(0, (byte) 1);
        assertNotEquals(original, TiledAtlasEncoder.stripKey(levels));
    }
}
