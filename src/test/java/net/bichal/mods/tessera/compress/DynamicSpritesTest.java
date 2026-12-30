package net.bichal.mods.tessera.compress;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DynamicSpritesTest {
    @Test
    void independentUpdatesNeedWholeBlocksAtEveryMip() {
        assertTrue(DynamicSprites.ownsBlocks(64, 128, 128, 64, 4));
        assertTrue(DynamicSprites.ownsBlocks(48, 80, 16, 16, 2));
        assertFalse(DynamicSprites.ownsBlocks(48, 80, 16, 16, 3));
        assertFalse(DynamicSprites.ownsBlocks(32, 64, 128, 128, 4));
        assertFalse(DynamicSprites.ownsBlocks(64, 64, 128, 32, 4));
    }
}
