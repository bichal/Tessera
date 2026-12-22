package net.bichal.mods.tessera.compress;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Which mip levels of an atlas its animated sprites can be written to as whole 4x4 blocks. */
class CompressedAnimationUploaderTest {

    @Test
    void spritesOfWholeBlocksReachTheLevelWhereTheyAreOneBlock() {
        assertEquals(2, CompressedAnimationUploader.alignedMipLevels(4, new int[]{32, 48, 16, 16}));
        assertEquals(4, CompressedAnimationUploader.alignedMipLevels(4, new int[]{128, 64, 64, 64}));
        assertEquals(0, CompressedAnimationUploader.alignedMipLevels(0, new int[]{16, 0, 16, 16}));
        assertEquals(4, CompressedAnimationUploader.alignedMipLevels(4, new int[0]));
    }

    @Test
    void theLeastAlignedSpriteCounts() {
        assertEquals(1, CompressedAnimationUploader.alignedMipLevels(4, new int[]{128, 64, 64, 64, 200, 0, 32, 32}));
    }

    @Test
    void anAtlasThatIsNotOfWholeBlocksCannotBeCompressed() {
        // 1.21.11 without mipmaps: 16x16 sprites with one texel around them.
        assertEquals(-1, CompressedAnimationUploader.alignedMipLevels(0, new int[]{0, 0, 18, 18}));
        assertEquals(-1, CompressedAnimationUploader.alignedMipLevels(4, new int[]{0, 0, 16, 16, 18, 0, 16, 16}));
    }
}
