package net.bichal.mods.tessera.atlas;

import net.bichal.mods.tessera.cache.AtlasCache.ChainLevel;
import net.bichal.mods.tessera.compress.CompressionPipeline.Encoder;
import net.bichal.mods.tessera.compress.CompressionPipeline.Target;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CompressedAtlasTest {

    private static final int WIDTH = 64, HEIGHT = 16, MAX_LEVEL = 5;

    private static CompressedLevel level(int level, int bytesMore) {
        int width = Math.max(1, WIDTH >> level), height = Math.max(1, HEIGHT >> level);
        return new CompressedLevel(level, width, height, ByteBuffer.allocate((int) Target.BC7.levelBytes(width, height) + bytesMore));
    }

    private static CompressedAtlas atlas(int... levels) {
        List<CompressedLevel> all = new ArrayList<>();
        for (int level : levels) {
            all.add(level(level, 0));
        }
        return new CompressedAtlas("test", Target.BC7, all, MAX_LEVEL, Map.of(), Encoding.byNative());
    }

    @Test
    void isCompleteWithEveryLevelFromItsFirst() {
        assertTrue(atlas(0, 1, 2, 3, 4, 5).isComplete());
        assertTrue(atlas(2, 3, 4, 5).isComplete(), "a streamed one");
        assertFalse(atlas().isComplete());
        assertFalse(atlas(0, 1, 2).isComplete());
        assertFalse(atlas(0, 1, 3, 4, 5).isComplete());
        assertFalse(atlas(0, 1, 3, 2, 4, 5).isComplete());
        List<CompressedLevel> wrong = new ArrayList<>(atlas(0, 1, 2, 3, 4, 5).levels());
        wrong.set(3, level(3, 16));
        assertFalse(atlas().withLevels(wrong).isComplete(), "the driver would read past the end, or refuse it");
    }

    @Test
    void whatAStreamedAtlasLacksCountsAsSaved() {
        AtlasUpload.Footprint whole = AtlasUpload.footprint(atlas(0, 1, 2, 3, 4, 5)), streamed = AtlasUpload.footprint(atlas(2, 3, 4, 5));
        assertEquals(4 * (64 * 16 + 32 * 8 + 16 * 4 + 8 * 2 + 4 + 2), whole.uncompressed());
        assertEquals(whole.uncompressed(), streamed.uncompressed());
        assertEquals(64 * 16 + 32 * 8, whole.resident() - streamed.resident());
        assertEquals(whole.uncompressed() - whole.resident(), whole.saved());
    }

    private static List<ChainLevel> stored(int count) {
        List<ChainLevel> levels = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            CompressedLevel level = level(i, 0);
            levels.add(new ChainLevel(level.width(), level.height(), level.compressedBlocks()));
        }
        return levels;
    }

    @Test
    void aStoredChainHasToBeOfTheImage() {
        assertTrue(AtlasChains.areMipLevels(stored(6), WIDTH, HEIGHT, Target.BC7));
        assertFalse(AtlasChains.areMipLevels(stored(6), HEIGHT, WIDTH, Target.BC7));
        assertFalse(AtlasChains.areMipLevels(stored(6), WIDTH, HEIGHT, Target.BC1));
        assertFalse(AtlasChains.areMipLevels(List.of(), WIDTH, HEIGHT, Target.BC7));
        List<ChainLevel> wrong = stored(6);
        wrong.remove(1);
        assertFalse(AtlasChains.areMipLevels(wrong, WIDTH, HEIGHT, Target.BC7));
    }

    @Test
    void onlySpritesInsideTheirAtlasAreCopied() {
        assertTrue(fits(32, 8, 32, 8, 2));
        assertFalse(fits(36, 8, 32, 8, 2));
        assertFalse(fits(32, 12, 32, 8, 2));
        assertFalse(fits(-4, 0, 32, 8, 2));
        assertFalse(fits(0, 0, 0, 8, 2));
        assertFalse(fits(32, 8, Integer.MAX_VALUE, 8, 2), "more than an int holds");
        assertFalse(fits(0, 0, 32, 8, 7), "more levels than there are");
        assertFalse(fits(0, 0, 32, 8, 0));
    }

    private static boolean fits(int x, int y, int width, int height, int levels) {
        return ReusedBlocks.fits(stored(6), List.of(new ReusedBlocks.Part(1, 2, x, y, width, height, levels)), Target.BC7);
    }

    @Test
    void blocksOfTheJavaEncoderAreNotKeptAsOthers() {
        Encoding cpu = new Encoding(3, Encoding.NATIVE), java = new Encoding(3, Encoding.SOFTWARE);
        assertTrue(cpu.takes(Encoder.NATIVE));
        assertFalse(cpu.takes(Encoder.SOFTWARE));
        assertTrue(java.takes(Encoder.SOFTWARE));
        assertTrue(Encoding.onGpu().takes(Encoder.NATIVE), "the GPU leaves some images to it");
    }

    @Test
    void firstBetaBlocksOnlyServeUnchangedEncoders() {
        Encoding cpu = new Encoding(4, Encoding.NATIVE);
        assertEquals("-chain-q4nv6", AtlasChains.encodedLike("blocks", cpu, Target.BC7));
        assertNotEquals("-chain-q4nv6", AtlasChains.encodedLike("blocks", cpu, Target.ASTC_4X4));
        assertNotEquals("-chain-q4sv6", AtlasChains.encodedLike("blocks", new Encoding(4, Encoding.SOFTWARE), Target.BC7));
    }

    @Test
    void theBlocksOfTheGuiAreNotForOtherAtlases() {
        Encoding encoding = new Encoding(3, Encoding.NATIVE);
        String gui = AtlasChains.encodedLike("minecraft:textures/atlas/gui.png", encoding, Target.BC7);
        String blocks = AtlasChains.encodedLike("minecraft:textures/atlas/blocks.png", encoding, Target.BC7);
        assertNotEquals(gui, blocks);
        assertFalse(gui.contains(blocks) || blocks.contains(gui), "entries are found by what their name contains");
    }
}
