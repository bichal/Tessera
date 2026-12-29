package net.bichal.mods.tessera.compress.backend;

import net.bichal.mods.tessera.compress.software.Bc7Decoder;
import net.bichal.mods.tessera.compress.software.ExactTransparency;
import net.bichal.mods.tessera.compress.software.SoftwareBc7Encoder;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The pure-Java BC7 decoder against the native one (bc7enc's), and the exact-transparency fix-up:
 * transparent texels decode as 0 and the blocks it writes decode the same in both decoders.
 */
class Bc7DecoderTest {

    @Test
    void randomBlocksOfEveryModeDecodeLikeTheNativeDecoder() {
        NativeBridge.assumeLoaded();
        Random random = new Random(7);
        int count = 4096;
        ByteBuffer blocks = ByteBuffer.allocateDirect(count * 16).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < count; i++) {
            long lo = random.nextLong();
            int mode = i % 8;
            lo = (lo & ~((1L << (mode + 1)) - 1)) | (1L << mode); // mode bits: `mode` zeros, then a one
            blocks.putLong(lo).putLong(random.nextLong());
        }
        blocks.flip();
        assertSameAsNative(blocks, count * 4, 4);
    }

    @Test
    void nativelyEncodedImagesDecodeLikeTheNativeDecoder() {
        NativeBridge.assumeLoaded();
        int width = 64, height = 48;
        ByteBuffer image = noisyCutout(width, height, 3);
        for (int preset = 0; preset <= 4; preset += 2) {
            ByteBuffer blocks = new JniCompressionBackend().compressBc7(image, width, height, preset);
            assertNotNull(blocks);
            assertSameAsNative(blocks, width, height);
        }
    }

    @Test
    void transparentTexelsComeBackAsExactlyZero() {
        int width = 64, height = 64;
        ByteBuffer image = noisyCutout(width, height, 11);
        ExactTransparency.clearHidden(image, width, height);
        ByteBuffer blocks = TesseraRuntime.isNativeActive()
                ? TesseraRuntime.backend().compressBc7(image, width, height, 2)
                : SoftwareBc7Encoder.encode(image, width, height);
        ByteBuffer writable = ByteBuffer.allocateDirect(blocks.remaining()).order(ByteOrder.LITTLE_ENDIAN);
        writable.put(blocks.duplicate()).flip();

        double before = psnr(image, Bc7Decoder.decode(writable, width, height));
        ExactTransparency.fixBc7(writable, image, width, height);
        assertEquals(0, ExactTransparency.maxHiddenColour(writable, image, width, height));
        ByteBuffer decoded = Bc7Decoder.decode(writable, width, height);
        for (int i = 0; i < width * height; i++) {
            if (image.get(i * 4 + 3) == 0) {
                assertEquals(0, decoded.getInt(i * 4), "texel " + i);
            }
        }
        // Noise in every block is the worst case for a line from black: the loss stays small.
        double after = psnr(image, decoded);
        assertTrue(after > before - (TesseraRuntime.isNativeActive() ? 2 : 3), "visible texels " + before + " dB before the fix-up, " + after + " after");
        if (TesseraRuntime.isNativeActive()) {
            assertSameAsNative(writable, width, height);
        }
    }

    /** Red and green vary by the same amount, one up and the other down. */
    @Test
    void oppositeColoursAreKeptApart() {
        String[] rows = {"RRGG", "RGGG", "RRGG", "RGGG"};
        ByteBuffer image = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < 16; i++) {
            image.putInt(i * 4, rows[i / 4].charAt(i % 4) == 'R' ? 0xFF0000FF : 0xFF00FF00);
        }
        double psnr = psnr(image, Bc7Decoder.decode(SoftwareBc7Encoder.encode(image, 4, 4), 4, 4));
        assertTrue(psnr > 45, psnr + " dB");
    }

    /** With the shared low bit of mode 6 at 0, an opaque texel comes back with alpha 254 and shows what is behind it. */
    @Test
    void opaqueBlocksStayOpaque() {
        Random random = new Random(5);
        int width = 64, height = 64;
        ByteBuffer plain = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.LITTLE_ENDIAN);
        ByteBuffer noisy = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.LITTLE_ENDIAN);
        int[] colours = new int[width / 4 * (height / 4)];
        for (int i = 0; i < colours.length; i++) {
            // Black, white and every grey between them that is even in all channels, then anything.
            colours[i] = 0xFF000000 | (i < 128 ? i * 2 * 0x010101 : random.nextInt() & 0xFFFFFF);
        }
        for (int i = 0; i < width * height; i++) {
            plain.putInt(i * 4, colours[i / width / 4 * (width / 4) + i % width / 4]);
            noisy.putInt(i * 4, 0xFF000000 | random.nextInt() & 0xFFFFFF);
        }
        for (ByteBuffer image : new ByteBuffer[]{plain, noisy}) {
            ByteBuffer decoded = Bc7Decoder.decode(SoftwareBc7Encoder.encode(image, width, height), width, height);
            for (int i = 0; i < width * height; i++) {
                assertEquals(255, decoded.get(i * 4 + 3) & 0xFF, "texel " + i + ", colour " + Integer.toHexString(image.getInt(i * 4)));
            }
        }
        assertTrue(psnr(plain, Bc7Decoder.decode(SoftwareBc7Encoder.encode(plain, width, height), width, height)) > 48);
    }

    private static void assertSameAsNative(ByteBuffer blocks, int width, int height) {
        ByteBuffer expected = JniCompressionBackend.decompressBc7(blocks, width, height);
        assertNotNull(expected);
        ByteBuffer actual = Bc7Decoder.decode(blocks, width, height);
        for (int i = 0; i < width * height; i++) {
            int block = (i / width / 4) * ((width + 3) / 4) + (i % width) / 4;
            assertEquals(Integer.toHexString(expected.getInt(i * 4)), Integer.toHexString(actual.getInt(i * 4)),
                    "texel " + i + " (block " + block + ", mode "
                            + Long.numberOfTrailingZeros(blocks.getLong(blocks.position() + block * 16)) + ")");
        }
    }

    /** Few-colour tiles with transparent holes and some translucent texels, like GUI sprites. */
    private static ByteBuffer noisyCutout(int width, int height, long seed) {
        Random random = new Random(seed);
        int[] palette = new int[6];
        for (int i = 0; i < palette.length; i++) {
            palette[i] = random.nextInt() & 0xFFFFFF;
        }
        ByteBuffer buf = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < width * height; i++) {
            int roll = random.nextInt(10);
            int rgb = random.nextInt() & 0xFFFFFF;
            int alpha = roll < 4 ? 0 : roll < 5 ? 128 : 255;
            buf.putInt(i * 4, (roll < 8 ? palette[(i / 3) % palette.length] : rgb) | alpha << 24);
        }
        return buf;
    }

    private static double psnr(ByteBuffer source, ByteBuffer decoded) {
        double sum = 0;
        int n = 0;
        for (int i = 0; i < source.capacity() / 4; i++) {
            if (source.get(i * 4 + 3) == 0) {
                continue;
            }
            for (int c = 0; c < 4; c++) {
                double d = (source.get(i * 4 + c) & 0xFF) - (decoded.get(i * 4 + c) & 0xFF);
                sum += d * d;
                n++;
            }
        }
        double mse = sum / n;
        return mse == 0 ? 99 : 10 * Math.log10(255 * 255 / mse);
    }
}
