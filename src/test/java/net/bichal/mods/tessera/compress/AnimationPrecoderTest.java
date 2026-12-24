package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.cache.AtlasCache;
import net.bichal.mods.tessera.compress.AnimationFrames.Blend;
import net.bichal.mods.tessera.compress.AnimationFrames.Images;
import net.bichal.mods.tessera.compress.AnimationReader.Frame;
import net.bichal.mods.tessera.compress.AnimationReader.Timeline;
import net.bichal.mods.tessera.compress.CompressionPipeline.Target;
import net.bichal.mods.tessera.compress.backend.AtlasKernel;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CancellationException;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** The animation precode: which frames it encodes, that their blocks are the right ones, and its bounds. */
class AnimationPrecoderTest {

    // ---- steps ----

    @Test
    void everyTickIsItsOwnStepWhileTheyFit() {
        for (int subFrame = 0; subFrame < 300; subFrame++) {
            assertEquals(subFrame, AnimationFrames.step(subFrame, 300, 300));
            assertEquals(subFrame, AnimationFrames.step(subFrame, 300, Integer.MAX_VALUE));
        }
    }

    @Test
    void limitedStepsAreEvenAndStable() {
        for (int time : new int[]{9, 17, 100, 300, 32767}) {
            for (int limit : new int[]{8, 16, 128}) {
                if (time <= limit) {
                    continue;
                }
                Set<Integer> steps = new HashSet<>();
                int previous = 0;
                for (int subFrame = 0; subFrame < time; subFrame++) {
                    int step = AnimationFrames.step(subFrame, time, limit);
                    assertTrue(step <= subFrame && step >= previous, "a step starts before its ticks, in order");
                    assertTrue(subFrame - step <= time / limit, "a step lasts too long");
                    assertEquals(step, AnimationFrames.step(step, time, limit), "a step is its own first tick");
                    steps.add(step);
                    previous = step;
                }
                assertEquals(limit, steps.size(), time + " ticks in " + limit);
            }
        }
    }

    @Test
    void keysTellFramesApart() {
        Set<Long> keys = new HashSet<>();
        Timeline timeline = new Timeline(new int[]{0, 1, 2, 5}, new int[]{40, 40, 40, 40}, 2, true);
        for (int index : timeline.indices()) {
            assertTrue(keys.add(AnimationFrames.key(AnimationFrames.still(index % 2, index / 2))));
        }
        assertTrue(keys.stream().allMatch(key -> key >= 0), "keyframes never have the top bit");
        for (int i = 0; i < 4; i++) {
            for (int subFrame = 0; subFrame < 40; subFrame++) {
                long key = AnimationFrames.key(AnimationFrames.blendAt(timeline, i, subFrame, Integer.MAX_VALUE));
                assertTrue(key < 0 && keys.add(key), "blend " + i + " + " + subFrame);
            }
        }
    }

    // ---- pixels ----

    @Test
    void nativeBlendsRoundAsTheJavaOnes() {
        assumeTrue(AtlasKernel.available(), "no tessera_bridge staged for this platform");
        // Every pair of channel values, in all four channels at once.
        ByteBuffer image = ByteBuffer.allocateDirect(512 * 256 * 4).order(ByteOrder.LITTLE_ENDIAN);
        int[] identity = new int[256];
        for (int a = 0; a < 256; a++) {
            identity[a] = a;
            for (int b = 0; b < 256; b++) {
                image.putInt((b * 512 + a) * 4, a * 0x01010101);
                image.putInt((b * 512 + 256 + a) * 4, b * 0x01010101);
            }
        }
        double[] weights = {0.0, 1 / 300.0, 0.1F, 0.25, 1 / 3.0, 0.5, 0.501F, 2 / 3.0, 0.999F, -1.0};
        int[] corners = new int[weights.length * 4];
        for (int i = 0; i < weights.length; i++) {
            corners[i * 4 + 2] = 256;
        }
        for (Blend blend : Blend.values()) {
            ByteBuffer out = ByteBuffer.allocateDirect(256 * 256 * 4 * weights.length).order(ByteOrder.LITTLE_ENDIAN);
            long[] hashes = new long[weights.length];
            long seed = AnimationFrames.contentSeed(256, 256, Target.BC7);
            assertTrue(AtlasKernel.buildFrames(image, 512, 256, identity, identity, corners, weights, blend.ordinal(),
                    seed, out, hashes));
            for (int i = 0; i < weights.length; i++) {
                for (int b = 0; b < 256; b++) {
                    for (int a = 0; a < 256; a++) {
                        int from = a * 0x01010101, to = b * 0x01010101;
                        int expected = weights[i] < 0 ? from : AnimationFrames.blend(blend, from, to, weights[i]);
                        int actual = out.getInt(((i * 256 + b) * 256 + a) * 4);
                        if (expected != actual) {
                            assertEquals(Integer.toHexString(expected), Integer.toHexString(actual),
                                    blend + " of " + a + " and " + b + " at " + weights[i]);
                        }
                    }
                }
                assertEquals(AnimationFrames.contentHash(out.slice(i * 256 * 256 * 4, 256 * 256 * 4)
                        .order(ByteOrder.LITTLE_ENDIAN), 256, 256, Target.BC7), hashes[i], "content hash");
            }
        }
    }

    @Test
    void framesOutsideTheImageAreRefused() {
        assumeTrue(AtlasKernel.available(), "no tessera_bridge staged for this platform");
        ByteBuffer image = ByteBuffer.allocateDirect(8 * 16 * 4), out = ByteBuffer.allocateDirect(8 * 8 * 4);
        int[] map = {0, 1, 2, 3, 4, 5, 6, 7};
        long[] hash = new long[1];
        assertTrue(AtlasKernel.buildFrames(image, 8, 16, map, map, new int[]{0, 8, 0, 0}, new double[]{0.5}, 0, 0, out, hash));
        for (int[] corner : new int[][]{{0, 9, 0, 0}, {1, 0, 0, 0}, {-1, 0, 0, 0}, {0, 0, 0, 9}, {0, Integer.MAX_VALUE, 0, 0}}) {
            assertTrue(!AtlasKernel.buildFrames(image, 8, 16, map, map, corner, new double[]{0.5}, 0, 0, out, hash),
                    Arrays.toString(corner));
        }
        assertTrue(!AtlasKernel.buildFrames(image, 8, 17, map, map, new int[4], new double[]{0.5}, 0, 0, out, hash), "image too small");
        assertTrue(!AtlasKernel.buildFrames(image, 8, 16, map, map, new int[8], new double[2], 0, 0, out, new long[2]), "output too small");
    }

    // ---- precode ----

    @Test
    void everyFrameHasTheBlocksItGetsOnItsOwn() {
        everyFrameHasTheBlocksItGetsOnItsOwn(Target.BC7);
        everyFrameHasTheBlocksItGetsOnItsOwn(Target.ASTC_4X4);
    }

    private static void everyFrameHasTheBlocksItGetsOnItsOwn(Target target) {
        List<AnimationPrecoder.Sprite> sprites = new ArrayList<>(List.of(
                sprite("plain", 16, 16, 5, false, 1),
                sprite("wide", 32, 16, 3, true, 2),
                sprite("blended", 16, 16, 4, true, 3)));
        if (AnimationFrames.BLEND == Blend.SHADER) { // sprites have padding from 1.21.11 on
            AnimationPrecoder.Sprite bare = sprite("padded", 16, 16, 4, true, 3);
            sprites.add(new AnimationPrecoder.Sprite("padded", 16, 16, 4, bare.columns(), bare.frameLevels(),
                    bare.stills(), bare.timeline(), bare.images()));
        }
        AnimationPrecoder.Result result = AnimationPrecoder.encode(sprites, target, 0, Integer.MAX_VALUE);
        assertEquals(5 + 3 + 4 * (sprites.size() - 2), result.stills());
        for (AnimationPrecoder.Sprite sprite : sprites) {
            Map<Long, ByteBuffer[]> frames = result.frames().get(sprite.owner());
            for (Frame frame : shown(sprite, Integer.MAX_VALUE)) {
                ByteBuffer[] chain = frames.get(AnimationFrames.key(frame));
                assertNotNull(chain, sprite.owner() + " " + frame);
                assertEquals(sprite.frameLevels() + 1, chain.length);
                for (int level = 0; level < chain.length; level++) {
                    if (level >= sprite.alignedLevels()) {
                        assertNull(chain[level], "a level that is not whole blocks");
                        continue;
                    }
                    assertArrayEquals(alone(sprite, frame, level, target), bytes(chain[level]),
                            target + " " + sprite.owner() + " " + frame + " level " + level);
                }
            }
        }
    }

    @Test
    void framesThatLookTheSameShareTheirBlocks() {
        AnimationPrecoder.Sprite one = sprite("one", 16, 16, 3, true, 9), two = sprite("two", 16, 16, 3, true, 9);
        var frames = AnimationPrecoder.encode(List.of(one, two), Target.BC7, 0, Integer.MAX_VALUE).frames();
        frames.get("one").forEach((key, chain) -> assertSame(chain[0], frames.get("two").get(key)[0]));
    }

    @Test
    void anAnimationLargerThanABatchIsWhole() {
        // 3 frames of 60 ticks at 128x128: 180 blends of 64 KB, more than one 8 MB batch.
        AnimationPrecoder.Sprite sprite = sprite("large", 128, 128, 3, true, 4, 60);
        AnimationPrecoder.Result result = AnimationPrecoder.encode(List.of(sprite), Target.BC1, 0, Integer.MAX_VALUE);
        List<Frame> shown = shown(sprite, Integer.MAX_VALUE);
        assertTrue(shown.size() * 128L * 128 * 4 > AnimationPrecoder.BATCH_BYTES, "the test needs a larger animation");
        for (int i = 0; i < shown.size(); i += 29) {
            Frame frame = shown.get(i);
            ByteBuffer[] chain = result.frames().get("large").get(AnimationFrames.key(frame));
            ByteBuffer rgba = build(sprite, frame, 0);
            ByteBuffer expected = CompressionPipeline.compressBlocking("test", rgba, 128, 128, Target.BC1, 0);
            assertArrayEquals(bytes(expected), bytes(chain[0]), "frame " + i);
        }
    }

    @Test
    void stepsAreLimitedOnlyWhenTheyWouldNotFit() {
        // Vanilla's largest: 22 frames of 300 ticks at 16x16.
        long budget = 32L << 20;
        assertEquals(Integer.MAX_VALUE, AnimationPrecoder.maxSteps(
                List.of(sprite("16x", 16, 16, 22, true, 5, 300)), Target.BC7, budget));
        List<AnimationPrecoder.Sprite> large = List.of(sprite("128x", 128, 128, 22, true, 5, 300));
        int previous = 0;
        for (long bytes : new long[]{8L << 20, budget, 64L << 20, 256L << 20}) {
            int limit = AnimationPrecoder.maxSteps(large, Target.BC7, bytes);
            assertTrue(limit > previous, "more memory gives finer steps");
            previous = limit;
            long used = 0;
            for (int level = 0; level < large.get(0).alignedLevels(); level++) {
                used += 22L * Math.min(300, limit) * (128 >> level >> 2) * (128 >> level >> 2) * 16;
            }
            assertTrue(used <= bytes, used + " bytes of " + bytes);
        }
        assertEquals(Integer.MAX_VALUE, previous);
        assertTrue(AnimationPrecoder.maxSteps(large, Target.BC1, budget) > AnimationPrecoder.maxSteps(large, Target.BC7, budget),
                "BC1 takes half the memory");
        // Every step drawn is one of those encoded.
        int limit = AnimationPrecoder.maxSteps(large, Target.BC7, budget);
        Set<Long> keys = new HashSet<>();
        shown(large.get(0), limit).forEach(frame -> keys.add(AnimationFrames.key(frame)));
        assertTrue(keys.size() <= 22 * (limit + 1), keys.size() + " frames");
    }

    @Test
    void repeatedTransitionsCountOnce() {
        AnimationPrecoder.Sprite sprite = sprite("back and forth", 128, 128, 2, true, 5, 300);
        int[] indices = new int[60], times = new int[60];
        for (int i = 0; i < indices.length; i++) {
            indices[i] = i % 2;
            times[i] = 300;
        }
        AnimationPrecoder.Sprite repeated = new AnimationPrecoder.Sprite("repeated", 128, 128, 0, sprite.columns(),
                sprite.frameLevels(), sprite.stills(), new Timeline(indices, times, sprite.columns(), true), sprite.images());
        assertEquals(AnimationPrecoder.maxSteps(List.of(sprite), Target.BC7, 16L << 20),
                AnimationPrecoder.maxSteps(List.of(repeated), Target.BC7, 16L << 20));
    }

    // ---- disk cache ----

    @TempDir
    Path dir;

    @Test
    void framesReadBackAsTheyWereEncoded() throws IOException {
        List<AnimationPrecoder.Sprite> sprites = List.of(sprite("one", 16, 16, 4, true, 3), sprite("two", 32, 16, 3, true, 4),
                sprite("copy of one", 16, 16, 4, true, 3));
        AtlasCache cache = new AtlasCache(dir);
        String key = AnimationPrecoder.cacheKey(sprites, 0, 5);
        assertNull(AnimationPrecoder.load(cache, key, sprites, Target.BC7, 0, 5), "nothing stored yet");
        AnimationPrecoder.Result encoded = AnimationPrecoder.encode(sprites, Target.BC7, 0, 5);
        AnimationPrecoder.store(cache, key, encoded, Target.BC7, 0);

        AnimationPrecoder.Result read = AnimationPrecoder.load(cache, key, sprites, Target.BC7, 0, 5);
        assertNotNull(read);
        assertEquals(encoded.stills(), read.stills());
        assertEquals(encoded.blends(), read.blends());
        assertEquals(encoded.frames().keySet(), read.frames().keySet());
        encoded.frames().forEach((owner, frames) -> {
            Map<Long, ByteBuffer[]> back = read.frames().get(owner);
            assertEquals(frames.keySet(), back.keySet());
            frames.forEach((frame, chain) -> {
                for (int level = 0; level < chain.length; level++) {
                    if (chain[level] == null) {
                        assertNull(back.get(frame)[level]);
                    } else {
                        assertArrayEquals(bytes(chain[level]), bytes(back.get(frame)[level]), owner + " level " + level);
                    }
                }
            });
        });
        read.frames().get("one").forEach((frame, chain) ->
                assertSame(chain[0], read.frames().get("copy of one").get(frame)[0], "shared blocks stay shared"));
    }

    @Test
    void aCancelledPrecodeStopsAtTheNextBatch() {
        List<AnimationPrecoder.Sprite> sprites = List.of(sprite("one", 16, 16, 4, true, 3));
        int[] asked = {0};
        assertThrows(CancellationException.class,
                () -> AnimationPrecoder.encode(sprites, Target.BC7, 0, 5, () -> asked[0]++ == 1));
        assertEquals(2, asked[0]);
    }

    @Test
    void anEntryThatDoesNotFitItsSpritesIsAMiss() throws IOException {
        List<AnimationPrecoder.Sprite> sprites = List.of(sprite("one", 16, 16, 4, true, 3));
        AtlasCache cache = new AtlasCache(dir);
        AnimationPrecoder.store(cache, "k", AnimationPrecoder.encode(sprites, Target.BC7, 0, 5), Target.BC7, 0);
        assertNotNull(AnimationPrecoder.load(cache, "k", sprites, Target.BC7, 0, 5));
        assertNull(AnimationPrecoder.load(cache, "k", sprites, Target.BC7, 0, 6), "other steps");
        assertNull(AnimationPrecoder.load(cache, "k", sprites, Target.BC7, 1, 5), "another quality");
        assertNull(AnimationPrecoder.load(cache, "k", List.of(sprite("one", 16, 16, 5, true, 3)), Target.BC7, 0, 5), "other frames");
        assertNull(AnimationPrecoder.load(cache, "k", List.of(sprite("one", 64, 64, 4, true, 3)), Target.BC7, 0, 5), "larger frames");
        // Places outside the blocks: a damaged table that still decompresses.
        int places = cache.readChain("k", Target.BC7.cacheFormat(), 0).orElseThrow().get(0).width();
        for (int place : new int[]{-1, 1 << 27, Integer.MAX_VALUE}) {
            ByteBuffer table = ByteBuffer.allocateDirect(places * 4).order(ByteOrder.LITTLE_ENDIAN);
            table.putInt((places - 1) * 4, place);
            cache.writeParts("bad", Target.BC7.cacheFormat(), 0, List.of(new AtlasCache.ChainPart(places, 1, List.of(table)),
                    new AtlasCache.ChainPart(1, 1, List.of(ByteBuffer.allocateDirect(4096)))));
            assertNull(AnimationPrecoder.load(cache, "bad", sprites, Target.BC7, 0, 5), "place " + place);
        }
    }

    @Test
    void theKeyFollowsWhatTheFramesAreMadeFrom() {
        AnimationPrecoder.Sprite sprite = sprite("one", 16, 16, 4, true, 3);
        Set<String> keys = new HashSet<>();
        assertTrue(keys.add(AnimationPrecoder.cacheKey(List.of(sprite), 4, 64)));
        assertEquals(keys.iterator().next(), AnimationPrecoder.cacheKey(List.of(sprite("another name", 16, 16, 4, true, 3)), 4, 64));
        assertTrue(keys.add(AnimationPrecoder.cacheKey(List.of(sprite), 5, 64)), "quality");
        assertTrue(keys.add(AnimationPrecoder.cacheKey(List.of(sprite), 4, 32)), "steps");
        assertTrue(keys.add(AnimationPrecoder.cacheKey(List.of(sprite, sprite), 4, 64)), "sprites");
        assertTrue(keys.add(AnimationPrecoder.cacheKey(List.of(sprite("one", 16, 16, 4, true, 4)), 4, 64)), "pixels");
        assertTrue(keys.add(AnimationPrecoder.cacheKey(List.of(sprite("one", 16, 16, 4, false, 3)), 4, 64)), "blending");
        assertTrue(keys.add(AnimationPrecoder.cacheKey(List.of(sprite("one", 16, 16, 4, true, 3, 8)), 4, 64)), "times");
    }

    // ---- cache ----

    @Test
    void cacheKeepsToItsBytes() {
        BlockCache cache = new BlockCache(100);
        for (int i = 0; i < 10; i++) {
            cache.put(i, ByteBuffer.allocate(20));
            assertTrue(cache.bytes() <= 100);
        }
        assertNull(cache.get(4));
        assertNotNull(cache.get(5)); // now the most recently used
        cache.put(10, ByteBuffer.allocate(20));
        assertNotNull(cache.get(5));
        assertNull(cache.get(6));
        cache.put(5, ByteBuffer.allocate(40)); // replaced: only the difference counts
        assertTrue(cache.bytes() <= 100);
        cache.put(11, ByteBuffer.allocate(500));
        assertNotNull(cache.get(11), "the entry just added stays");
        assertEquals(500, cache.bytes());
        cache.clear();
        assertEquals(0, cache.bytes());
    }

    // ---- helpers ----

    /** Every frame the game would draw of a sprite. */
    private static List<Frame> shown(AnimationPrecoder.Sprite sprite, int maxSteps) {
        List<Frame> frames = new ArrayList<>();
        for (int still : sprite.stills()) {
            frames.add(AnimationFrames.still(still % sprite.columns(), still / sprite.columns()));
        }
        Timeline timeline = sprite.timeline();
        if (timeline.interpolated()) {
            for (int i = 0; i < timeline.indices().length; i++) {
                for (int subFrame = 0; subFrame < timeline.times()[i]; subFrame++) {
                    if (AnimationFrames.drawsBlend(timeline, i, subFrame)) {
                        frames.add(AnimationFrames.blendAt(timeline, i, subFrame, maxSteps));
                    }
                }
            }
        }
        return frames;
    }

    /** A frame's pixels, one at a time through the code drawing uses. */
    private static ByteBuffer build(AnimationPrecoder.Sprite sprite, Frame frame, int level) {
        int w = sprite.regionWidth(level), h = sprite.regionHeight(level);
        ByteBuffer rgba = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.LITTLE_ENDIAN);
        var pixels = AnimationFrames.pixels(sprite.images(), sprite.width(), sprite.height(), sprite.padding(), frame);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                rgba.putInt((y * w + x) * 4, pixels.abgr(level, x, y));
            }
        }
        return rgba;
    }

    private static byte[] alone(AnimationPrecoder.Sprite sprite, Frame frame, int level, Target target) {
        return bytes(CompressionPipeline.compressBlocking("test", build(sprite, frame, level),
                sprite.regionWidth(level), sprite.regionHeight(level), target, 0));
    }

    private static AnimationPrecoder.Sprite sprite(String name, int width, int height, int frames, boolean blended, long seed) {
        return sprite(name, width, height, frames, blended, seed, 7);
    }

    /** A strip of {@code frames} frames, two per row, with three mip levels. */
    private static AnimationPrecoder.Sprite sprite(String name, int width, int height, int frames, boolean blended,
                                                   long seed, int time) {
        Random random = new Random(seed);
        int levels = 3, columns = 2, rows = (frames + 1) / 2;
        int[] offsets = new int[levels + 1], widths = new int[levels + 1], heights = new int[levels + 1];
        int bytes = 0;
        for (int level = 0; level <= levels; level++) {
            offsets[level] = bytes;
            widths[level] = width * columns >> level;
            heights[level] = height * rows >> level;
            bytes += widths[level] * heights[level] * 4;
        }
        ByteBuffer texels = ByteBuffer.allocateDirect(bytes).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < bytes; i += 4) {
            texels.putInt(i, random.nextInt(8) * 0x00201008 | (random.nextInt(6) == 0 ? 0 : 0xFF000000));
        }
        int[] indices = new int[frames], times = new int[frames];
        for (int i = 0; i < frames; i++) {
            indices[i] = i;
            times[i] = time;
        }
        return new AnimationPrecoder.Sprite(name, width, height, 0, columns, levels, indices,
                new Timeline(indices, times, columns, blended), new Images(texels, offsets, widths, heights));
    }

    private static byte[] bytes(ByteBuffer buffer) {
        byte[] bytes = new byte[buffer.remaining()];
        buffer.duplicate().get(bytes);
        return bytes;
    }
}
