package net.bichal.mods.tessera.compress;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** How large the textures are that the frames of an uncompressed atlas are kept in. */
class UncompressedAnimationBankTest {

    @Test
    void aPageIsAsLargeAsItsFramesNeed() {
        assertEquals(128, UncompressedAnimationBank.pageSize(0, 16, 2048));
        assertEquals(128, UncompressedAnimationBank.pageSize(8 * 16 * 16, 16, 2048));
        assertEquals(1024, UncompressedAnimationBank.pageSize(600_000, 16, 2048), "with the mip levels and gaps");
        assertEquals(2048, UncompressedAnimationBank.pageSize(1L << 40, 16, 2048), "the rest goes on more pages");
    }

    @Test
    void theLargestSpriteFits() {
        assertEquals(512, UncompressedAnimationBank.pageSize(300 * 8, 300, 2048));
    }

    @Test
    void neverLargerThanTheGpuTakes() {
        assertEquals(1024, UncompressedAnimationBank.pageSize(1L << 40, 16, 1024));
        assertEquals(64, UncompressedAnimationBank.pageSize(1L << 40, 16, 64));
    }
}
