package net.bichal.mods.tessera.atlas;

import net.bichal.mods.tessera.cache.AtlasCache;
import net.bichal.mods.tessera.compress.CompressionPipeline;
import net.bichal.mods.tessera.compress.CompressionPipeline.Target;
import net.bichal.mods.tessera.compress.backend.AtlasKernel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class ReusedBlocksTest {

    private static final int SIZE = 512, SPRITE = 32, LEVELS = 5, QUALITY = 3;
    private static final String LIKE = AtlasCache.CHAIN_KEY + "test";

    @TempDir
    Path dir;

    @BeforeEach
    void needsTheBridge() {
        assumeTrue(AtlasKernel.available(), "no tessera_bridge staged for this platform; run the native build first");
    }

    /** An atlas of sprites, by the seed that makes each one's texels, and where nothing is for 0. */
    private static List<MipChainBuilder.MipLevel> atlas(List<Integer> sprites) {
        ByteBuffer chain = ByteBuffer.allocateDirect((int) MipChainBuilder.chainBytes(SIZE, SIZE, LEVELS - 1)).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < sprites.size(); i++) {
            Random random = new Random(sprites.get(i));
            int x0 = i % (SIZE / SPRITE) * SPRITE, y0 = i / (SIZE / SPRITE) * SPRITE, base = random.nextInt();
            for (int texel = 0; texel < SPRITE * SPRITE && sprites.get(i) != 0; texel++) {
                int color = base ^ random.nextInt() & 0x1F1F1F;
                chain.putInt(((y0 + texel / SPRITE) * SIZE + x0 + texel % SPRITE) * 4, random.nextInt(9) == 0 ? color & 0xFFFFFF : color | 0xFF000000);
            }
        }
        return MipChainBuilder.build(chain, SIZE, SIZE, LEVELS - 1);
    }

    private static ReusedBlocks reuse(int count) {
        AtlasKernel.Sprites places = new AtlasKernel.Sprites(count);
        for (int i = 0; i < count; i++) {
            places.set(i, 0L, SPRITE, i % (SIZE / SPRITE) * SPRITE, i / (SIZE / SPRITE) * SPRITE, SPRITE, SPRITE, 0);
        }
        return ReusedBlocks.of(places);
    }

    private static ByteBuffer encode(MipChainBuilder.MipLevel level, Target target) {
        return CompressionPipeline.compressBlocking("test", level.rgba8(), level.width(), level.height(), target, QUALITY, 0);
    }

    private void store(AtlasCache cache, String name, List<MipChainBuilder.MipLevel> levels, Target target, ReusedBlocks reuse) throws IOException {
        List<AtlasCache.ChainLevel> chain = new ArrayList<>();
        for (MipChainBuilder.MipLevel level : levels) {
            chain.add(new AtlasCache.ChainLevel(level.width(), level.height(), encode(level, target)));
        }
        cache.writeChain(name + LIKE, target.cacheFormat(), QUALITY, chain, reuse.list());
    }

    @Test
    void givesTheSameBlocksAsEncodingItAll() throws IOException {
        for (Target target : new Target[]{Target.BC7, Target.BC1}) {
            AtlasCache cache = new AtlasCache(dir);
            List<Integer> sprites = new ArrayList<>();
            for (int i = 1; i <= 200; i++) {
                sprites.add(i);
            }
            ReusedBlocks first = reuse(sprites.size());
            List<MipChainBuilder.MipLevel> before = atlas(sprites);
            first.find(cache, target, LIKE, before);
            assertNull(first.level(0, before.get(0), level -> encode(level, target)), "nothing to take from yet");
            store(cache, "first", before, target, first);

            // Another pack: the sprites elsewhere, and some of them changed.
            Collections.shuffle(sprites, new Random(1));
            for (int i = 0; i < 20; i++) {
                sprites.set(i * 7, 1000 + i);
            }
            sprites.add(2000);
            List<MipChainBuilder.MipLevel> after = atlas(sprites);
            ReusedBlocks second = reuse(sprites.size());
            second.find(cache, target, LIKE, after);
            long[] encoded = new long[1];
            for (int level = 0; level < LEVELS; level++) {
                int at = level;
                ByteBuffer blocks = second.level(level, after.get(level), rest -> {
                    encoded[0] += (long) rest.width() * rest.height();
                    return encode(rest, target);
                });
                if (level > 3) {
                    assertNull(blocks, "two texels of a sprite are no whole block");
                } else {
                    assertEquals(encode(after.get(at), target), blocks, target + " level " + level);
                }
            }
            // 21 sprites are new, and 55 places empty.
            assertTrue(encoded[0] < SIZE * SIZE * 4 / 3 * 0.35, "encoded " + encoded[0]);
        }
    }

    @Test
    void takesSpritesFromSeveralAtlases() throws IOException {
        AtlasCache cache = new AtlasCache(dir);
        List<Integer> one = new ArrayList<>(), other = new ArrayList<>();
        for (int i = 1; i <= 100; i++) {
            one.add(i);
            other.add(500 + i);
        }
        for (List<Integer> sprites : List.of(one, other)) {
            List<MipChainBuilder.MipLevel> levels = atlas(sprites);
            ReusedBlocks reuse = reuse(sprites.size());
            reuse.find(cache, Target.BC7, LIKE, levels);
            store(cache, "atlas" + sprites.get(0), levels, Target.BC7, reuse);
        }
        List<Integer> both = new ArrayList<>(one);
        both.addAll(other);
        List<MipChainBuilder.MipLevel> levels = atlas(both);
        ReusedBlocks reuse = reuse(both.size());
        reuse.find(cache, Target.BC7, LIKE, levels);
        ByteBuffer blocks = reuse.level(0, levels.get(0), rest -> {
            assertTrue(rest.width() * rest.height() <= (SIZE * SIZE - 200 * SPRITE * SPRITE) * 1.2, "only the empty places are left, and the end of the last row");
            return encode(rest, Target.BC7);
        });
        assertEquals(encode(levels.get(0), Target.BC7), blocks);
    }

    @Test
    void anotherWayOfEncodingIsAnotherAtlas() throws IOException {
        AtlasCache cache = new AtlasCache(dir);
        List<MipChainBuilder.MipLevel> levels = atlas(List.of(1, 2, 3, 4));
        ReusedBlocks reuse = reuse(4);
        reuse.find(cache, Target.BC7, LIKE, levels);
        store(cache, "a", levels, Target.BC7, reuse);
        reuse.find(cache, Target.BC7, AtlasCache.CHAIN_KEY + "q8", levels);
        assertNull(reuse.level(0, levels.get(0), level -> encode(level, Target.BC7)));
        reuse.find(cache, Target.BC1, LIKE, levels);
        assertNull(reuse.level(0, levels.get(0), level -> encode(level, Target.BC1)));
    }
}
