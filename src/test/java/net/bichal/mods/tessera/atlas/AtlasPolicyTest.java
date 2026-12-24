package net.bichal.mods.tessera.atlas;

import net.bichal.mods.tessera.compress.CompressionPipeline.Target;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AtlasPolicyTest {

    @Test
    void guiAtlasStaysUncompressedUnlessTheSettingIsOn() {
        assertFalse(AtlasPolicy.isCompressible("minecraft:textures/atlas/gui.png", false));
        assertTrue(AtlasPolicy.isCompressible("minecraft:textures/atlas/gui.png", true));
        assertTrue(AtlasPolicy.isGuiAtlas("minecraft:textures/atlas/gui.png"));
        assertFalse(AtlasPolicy.isGuiAtlas("minecraft:textures/atlas/blocks.png"));
    }

    @Test
    void worldAtlasesAreCompressed() {
        assertTrue(AtlasPolicy.isCompressible("minecraft:textures/atlas/blocks.png", false));
        assertTrue(AtlasPolicy.isCompressible("minecraft:textures/atlas/particles.png", false));
        assertTrue(AtlasPolicy.isCompressible("minecraft:textures/atlas/chests.png", false));
    }

    @Test
    void framesNeedBlocksOfFourTexelsAndSmoothAlpha() {
        assertTrue(Target.BC1.takesFrames());
        assertTrue(Target.BC7.takesFrames());
        assertTrue(Target.ASTC_4X4.takesFrames());
        assertFalse(Target.ASTC_6X6.takesFrames());
        assertFalse(Target.BC1_ALPHA.takesFrames());
    }

    @Test
    void rgbaChainBytesCountsEveryLevel() {
        assertEquals(16L * 16 * 4, AtlasPolicy.rgbaChainBytes(16, 16, 0));
        assertEquals((16L * 16 + 8 * 8 + 4 * 4) * 4, AtlasPolicy.rgbaChainBytes(16, 16, 2));
        // Levels stop at 1x1 even when more are asked for.
        assertEquals((2L * 1 + 1) * 4, AtlasPolicy.rgbaChainBytes(2, 1, 5));
    }
}
