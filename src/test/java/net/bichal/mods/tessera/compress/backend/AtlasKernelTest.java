package net.bichal.mods.tessera.compress.backend;

import net.bichal.mods.tessera.atlas.AtlasFormats;
import net.bichal.mods.tessera.atlas.MipChainBuilder;
import net.bichal.mods.tessera.atlas.SpriteFamilyAnalyzer;
import net.bichal.mods.tessera.compress.software.TransparentTexelBleed;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** The native atlas kernel against the Java code it stands in for: both must give the same texels. */
class AtlasKernelTest {

    /** Whole blocks, partial ones, one-texel sides, and sizes large enough to be split over threads. */
    private static final int[][] SIZES = {{64, 32}, {67, 37}, {1, 9}, {16, 1}, {1, 1}, {3, 2}, {1024, 1030}};

    @BeforeEach
    void needsTheBridge() {
        if (!AtlasKernel.available() && Boolean.getBoolean("tessera.requireNative")) {
            fail("no tessera_bridge for this platform, and tessera.requireNative is set");
        }
        assumeTrue(AtlasKernel.available(), "no tessera_bridge staged for this platform; run the native build first");
    }

    @Test
    void mipChainMatchesJava() {
        for (int[] size : SIZES) {
            byte[] base = pixels(size[0], size[1], 1);
            for (int maxLevel : new int[]{1, 4, 12}) {
                var expected = SpriteFamilyAnalyzer.buildMipChain(base, size[0], size[1], maxLevel);
                ByteBuffer chain = ByteBuffer.allocateDirect((int) MipChainBuilder.chainBytes(size[0], size[1], maxLevel));
                chain.put(0, base);
                List<MipChainBuilder.MipLevel> levels = MipChainBuilder.build(chain, size[0], size[1], maxLevel);
                assertEquals(expected.size(), levels.size());
                for (int level = 0; level < levels.size(); level++) {
                    assertTrue(levels.get(level).rgba8().isDirect(), "built in Java, not in place");
                    assertEquals(expected.get(level).width(), levels.get(level).width());
                    assertEquals(expected.get(level).height(), levels.get(level).height());
                    assertArrayEquals(expected.get(level).pixels(), bytes(levels.get(level).rgba8()),
                            size[0] + "x" + size[1] + " level " + level);
                }
            }
        }
    }

    @Test
    void aBaseWithoutRoomForTheChainIsBuiltInJava() {
        byte[] base = pixels(16, 16, 2);
        List<MipChainBuilder.MipLevel> levels = MipChainBuilder.build(direct(base), 16, 16, 2);
        assertEquals(3, levels.size());
        assertArrayEquals(SpriteFamilyAnalyzer.buildMipChain(base, 16, 16, 2).get(2).pixels(), bytes(levels.get(2).rgba8()));
    }

    @Test
    void bleedMatchesJava() {
        for (int[] size : SIZES) {
            byte[] image = pixels(size[0], size[1], 3);
            ByteBuffer expected = direct(image), actual = direct(image);
            TransparentTexelBleed.apply(expected, size[0], size[1]);
            assertTrue(AtlasKernel.bleed(actual, size[0], size[1]));
            assertArrayEquals(bytes(expected), bytes(actual), size[0] + "x" + size[1]);
        }
    }

    @Test
    void encodersBleedAsTheyReadWithoutTouchingTheImage() {
        CompressionBackend backend = TesseraRuntime.backend();
        for (int[] size : SIZES) {
            byte[] image = pixels(size[0], size[1], 4);
            ByteBuffer bled = direct(image), raw = direct(image);
            TransparentTexelBleed.apply(bled, size[0], size[1]);
            assertArrayEquals(bytes(backend.compressBc7(bled, size[0], size[1], 0)),
                    bytes(backend.compressBc7(raw, size[0], size[1], 0, true)), "BC7 " + size[0] + "x" + size[1]);
            assertArrayEquals(bytes(backend.compressBc1(bled, size[0], size[1], 0)),
                    bytes(backend.compressBc1(raw, size[0], size[1], 0, true)), "BC1 " + size[0] + "x" + size[1]);
            assertArrayEquals(image, bytes(raw), "the source image changed");
        }
    }

    /** Copies of a block are not encoded again: each must still get the bytes it gets on its own. */
    @Test
    void repeatedBlocksEncodeAsTheyDoAlone() {
        CompressionBackend backend = TesseraRuntime.backend();
        int kinds = 37, blocksX = 64, blocksY = 48; // enough blocks for several threads, few distinct ones
        byte[] texels = pixels(4, 4 * kinds, 5);
        ByteBuffer image = ByteBuffer.allocateDirect(blocksX * blocksY * 64).order(ByteOrder.LITTLE_ENDIAN);
        for (int by = 0; by < blocksY; by++) {
            for (int bx = 0; bx < blocksX; bx++) {
                for (int row = 0; row < 4; row++) {
                    image.put(((by * 4 + row) * blocksX + bx) * 16, texels, kind(bx, by, kinds) * 64 + row * 16, 16);
                }
            }
        }
        for (int quality : new int[]{0, 4}) {
            byte[] bc7 = bytes(backend.compressBc7(image, blocksX * 4, blocksY * 4, quality));
            byte[] bc1 = bytes(backend.compressBc1(image, blocksX * 4, blocksY * 4, quality));
            for (int kind = 0; kind < kinds; kind++) {
                ByteBuffer alone = ByteBuffer.allocateDirect(64).order(ByteOrder.LITTLE_ENDIAN);
                alone.put(0, texels, kind * 64, 64);
                byte[] bc7Alone = bytes(backend.compressBc7(alone, 4, 4, quality));
                byte[] bc1Alone = bytes(backend.compressBc1(alone, 4, 4, quality));
                for (int by = 0; by < blocksY; by++) {
                    for (int bx = 0; bx < blocksX; bx++) {
                        if (kind(bx, by, kinds) == kind) {
                            int block = by * blocksX + bx;
                            assertArrayEquals(bc7Alone, java.util.Arrays.copyOfRange(bc7, block * 16, block * 16 + 16));
                            assertArrayEquals(bc1Alone, java.util.Arrays.copyOfRange(bc1, block * 8, block * 8 + 8));
                        }
                    }
                }
            }
        }
    }

    private static int kind(int bx, int by, int kinds) {
        return (bx * 7 + by * 13 + bx * by) % kinds;
    }

    @Test
    void punchThroughMatchesJava() {
        Random random = new Random(9);
        for (int[] size : SIZES) {
            for (int kind = 0; kind < 4; kind++) {
                byte[] image = pixels(size[0], size[1], 10 + kind);
                for (int i = 0; i < image.length; i += 4) {
                    if (kind > 0) { // smooth, with darker and darker texels: 3-colour blocks with black
                        int x = i / 4 % size[0], y = i / 4 / size[0], dark = kind == 3 && random.nextInt(4) == 0 ? 0 : 1;
                        image[i] = (byte) (dark * (40 + x * 5 & 0xFF));
                        image[i + 1] = (byte) (dark * (200 - y * kind & 0xFF));
                        image[i + 2] = (byte) (dark * ((x ^ y) % 90));
                    }
                    image[i + 3] = (byte) (random.nextInt(8) < kind * 2 || i / 4 % 97 < 40 ? 255 : 0);
                }
                ByteBuffer rgba = direct(image);
                ByteBuffer opaque = TesseraRuntime.backend().compressBc1(rgba, size[0], size[1], 4, true);
                var expected = net.bichal.mods.tessera.compress.software.Bc1PunchThrough.encode(rgba, size[0], size[1], opaque);
                double psnr = AtlasKernel.punchThrough(rgba, size[0], size[1], opaque);
                assertArrayEquals(bytes(expected.blocks()), bytes(opaque), size[0] + "x" + size[1] + " kind " + kind);
                assertEquals(expected.visiblePsnr(), psnr, 1e-9);
            }
        }
    }

    @Test
    void assemblesSpritesWithTheirPadding() {
        int width = 64, height = 48, stride = 11;
        ByteBuffer strip = direct(pixels(stride, 30, 6));
        AtlasKernel.Sprites sprites = new AtlasKernel.Sprites(3);
        sprites.set(0, MemoryUtil.memAddress(strip), stride, 4, 8, 7, 5, 2);
        sprites.set(1, MemoryUtil.memAddress(strip) + 3 * stride * 4L, stride, 40, 0, 11, 9, 0);
        sprites.set(2, MemoryUtil.memAddress(strip), stride, 60, 40, 7, 5, 0); // does not fit: left out
        ByteBuffer atlas = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.LITTLE_ENDIAN);
        assertTrue(AtlasKernel.assemble(sprites, atlas, width, height));

        ByteBuffer expected = ByteBuffer.allocate(width * height * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (int y = 0; y < 5 + 4; y++) {
            for (int x = 0; x < 7 + 4; x++) {
                int sx = Math.clamp(x - 2, 0, 6), sy = Math.clamp(y - 2, 0, 4);
                expected.putInt(((8 + y) * width + 4 + x) * 4, strip.getInt((sy * stride + sx) * 4));
            }
        }
        for (int y = 0; y < 9; y++) {
            for (int x = 0; x < 11; x++) {
                expected.putInt((y * width + 40 + x) * 4, strip.getInt(((3 + y) * stride + x) * 4));
            }
        }
        assertArrayEquals(expected.array(), bytes(atlas));
    }

    @Test
    void digestFollowsTexelsPlacesAndOrderOnly() {
        int stride = 13;
        ByteBuffer strip = direct(pixels(stride, 20, 7));
        String base = digest(strip, stride, 0, 0, 1).hex();
        assertEquals(base, digest(strip, stride, 0, 0, 1).hex());

        // Texels outside the sprite do not count, wherever its rows are.
        ByteBuffer packed = ByteBuffer.allocateDirect(10 * 20 * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (int y = 0; y < 20; y++) {
            packed.put(y * 40, strip, y * stride * 4, 40);
        }
        assertEquals(base, digest(packed, 10, 0, 0, 1).hex());

        assertNotEquals(base, digest(strip, stride, 1, 0, 1).hex(), "x");
        assertNotEquals(base, digest(strip, stride, 0, 1, 1).hex(), "y");
        assertNotEquals(base, digest(strip, stride, 0, 0, 0).hex(), "padding");
        java.util.Set<String> seen = new java.util.HashSet<>(List.of(base));
        for (int bit = 0; bit < 10 * 20 * 32; bit++) {
            int at = bit / 32, texel = (at / 10 * stride + at % 10) * 4;
            strip.putInt(texel, strip.getInt(texel) ^ 1 << bit % 32);
            assertTrue(seen.add(digest(strip, stride, 0, 0, 1).hex()), "bit " + bit + " does not change the digest");
            strip.putInt(texel, strip.getInt(texel) ^ 1 << bit % 32);
        }

        AtlasKernel.Sprites ab = new AtlasKernel.Sprites(2), ba = new AtlasKernel.Sprites(2);
        long address = MemoryUtil.memAddress(strip);
        ab.set(0, address, stride, 0, 0, 4, 4, 0);
        ab.set(1, address, stride, 8, 0, 4, 4, 0);
        ba.set(0, address, stride, 8, 0, 4, 4, 0);
        ba.set(1, address, stride, 0, 0, 4, 4, 0);
        assertNotEquals(AtlasKernel.digest(ab).hex(), AtlasKernel.digest(ba).hex(), "order");
    }

    @Test
    void digestSaysWhatTheAlphaHolds() {
        for (int[] alphas : new int[][]{{255, 255}, {255, 0}, {0, 0}, {255, 254}, {0, 1}, {128, 128}}) {
            ByteBuffer texels = ByteBuffer.allocateDirect(5 * 5 * 4).order(ByteOrder.LITTLE_ENDIAN);
            AtlasFormats.Alpha expected = AtlasFormats.Alpha.OPAQUE;
            for (int i = 0; i < 25; i++) {
                int alpha = alphas[i % 2];
                texels.putInt(i * 4, alpha << 24 | 0x123456);
                expected = alpha != 0 && alpha != 255 ? AtlasFormats.Alpha.BLENDED
                        : alpha == 0 && expected == AtlasFormats.Alpha.OPAQUE ? AtlasFormats.Alpha.BINARY : expected;
            }
            AtlasKernel.Sprites sprites = new AtlasKernel.Sprites(1);
            sprites.set(0, MemoryUtil.memAddress(texels), 5, 0, 0, 5, 5, 0);
            assertEquals(expected, AtlasFormats.Alpha.values()[AtlasKernel.digest(sprites).alpha()],
                    java.util.Arrays.toString(alphas));
        }
    }

    @Test
    void refusesWhatItCannotRead() {
        ByteBuffer texels = direct(pixels(4, 4, 8));
        long address = MemoryUtil.memAddress(texels);
        int[][] bad = {{4, 0, 4, 0}, {4, 4, 0, 0}, {3, 4, 4, 0}, {4, 4, 4, -1}}; // stride, width, height, padding
        for (int[] b : bad) {
            AtlasKernel.Sprites sprites = new AtlasKernel.Sprites(1);
            sprites.set(0, address, b[0], 0, 0, b[1], b[2], b[3]);
            assertNull(AtlasKernel.digest(sprites), java.util.Arrays.toString(b));
        }
        assertNull(AtlasKernel.digest(new AtlasKernel.Sprites(1)), "a closed image");
        assertNull(AtlasKernel.digest(new AtlasKernel.Sprites(0)), "no sprites");

        AtlasKernel.Sprites sprites = new AtlasKernel.Sprites(1);
        sprites.set(0, address, 4, 0, 0, 4, 4, 0);
        assertFalse(AtlasKernel.assemble(sprites, ByteBuffer.allocateDirect(63), 4, 4), "atlas too small");
        assertFalse(AtlasKernel.assemble(sprites, ByteBuffer.allocate(64), 4, 4), "heap buffer");
        assertFalse(AtlasKernel.buildMipChain(texels, 4, 4, 2), "no room for level 1");
        assertFalse(AtlasKernel.bleed(texels, 4, 5), "image larger than its buffer");
        assertEquals(-1.0, AtlasKernel.punchThrough(texels, 4, 4, ByteBuffer.allocateDirect(7)), "too few blocks");
    }

    private static AtlasKernel.Digest digest(ByteBuffer texels, int stride, int x, int y, int padding) {
        AtlasKernel.Sprites sprites = new AtlasKernel.Sprites(1);
        sprites.set(0, MemoryUtil.memAddress(texels), stride, x, y, 10, 20, padding);
        AtlasKernel.Digest digest = AtlasKernel.digest(sprites);
        assertNotNull(digest);
        return digest;
    }

    /** Texture-like texels: few colours, a third of them fully transparent with leftover colour. */
    private static byte[] pixels(int width, int height, long seed) {
        Random random = new Random(seed);
        byte[] pixels = new byte[width * height * 4];
        for (int i = 0; i < pixels.length; i += 4) {
            pixels[i] = (byte) (random.nextInt(6) * 40);
            pixels[i + 1] = (byte) random.nextInt(256);
            pixels[i + 2] = (byte) (200 - random.nextInt(3));
            pixels[i + 3] = (byte) (random.nextInt(3) == 0 ? 0 : random.nextInt(8) == 0 ? 90 : 255);
        }
        return pixels;
    }

    private static ByteBuffer direct(byte[] bytes) {
        return ByteBuffer.allocateDirect(bytes.length).order(ByteOrder.LITTLE_ENDIAN).put(bytes).flip();
    }

    private static byte[] bytes(ByteBuffer buffer) {
        byte[] bytes = new byte[buffer.remaining()];
        buffer.duplicate().get(bytes);
        return bytes;
    }
}
