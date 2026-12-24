package net.bichal.mods.tessera.compress.backend;

import net.bichal.mods.tessera.compress.software.SoftwareAstcEncoder;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The pure-Java ASTC encoder against astc-encoder's own decoder (from the bundled native bridge, so
 * the bitstream is judged by an implementation Tessera did not write). Skipped where no bridge is staged.
 */
class SoftwareAstcEncoderTest {

    private static final int WIDTH = 67, HEIGHT = 37;

    @Test
    void smoothOpaqueImagesDecodeClose() {
        NativeBridge.assumeLoaded();
        ByteBuffer source = image((x, y, c) -> switch (c) {
            case 0 -> x * 255 / (WIDTH - 1);
            case 1 -> y * 255 / (HEIGHT - 1);
            case 2 -> (x + y) * 2 & 0xFF;
            default -> 255;
        });
        check(source, 40, "smooth");
    }

    @Test
    void texturedOpaqueImageStaysRecognisable() {
        NativeBridge.assumeLoaded();
        Random random = new Random(3);
        ByteBuffer source = image((x, y, c) -> c == 3 ? 255 : 90 + (x / 4 + y / 4 * 3) % 5 * 20 + random.nextInt(18) + c * 12);
        check(source, 28, "noisy tiles");
    }

    @Test
    void transparencyIsKept() {
        NativeBridge.assumeLoaded();
        ByteBuffer source = image((x, y, c) -> {
            boolean hole = (x / 8 + y / 8) % 3 == 0;
            return c == 3 ? (hole ? 0 : 255) : hole ? 0 : 40 + x * 2 + c * 30;
        });
        ByteBuffer decoded = decode(SoftwareAstcEncoder.encode(source, WIDTH, HEIGHT));
        int wrong = 0;
        for (int i = 0; i < WIDTH * HEIGHT; i++) {
            if (Math.abs((source.get(i * 4 + 3) & 0xFF) - (decoded.get(i * 4 + 3) & 0xFF)) > 40) {
                wrong++;
            }
        }
        System.out.printf("[consumption] Java ASTC 4x4 translucent: %d of %d texels with alpha off by more than 40%n",
                wrong, WIDTH * HEIGHT);
        assertTrue(wrong < WIDTH * HEIGHT / 100, wrong + " texels");
        check(source, 30, "translucent");
    }

    @Test
    void flatBlocksAreExact() {
        NativeBridge.assumeLoaded();
        ByteBuffer source = image((x, y, c) -> switch (c) {
            case 0 -> 12;
            case 1 -> 200;
            case 2 -> 77;
            default -> 255;
        });
        assertEquals(source, decode(SoftwareAstcEncoder.encode(source, WIDTH, HEIGHT)));
    }

    /** Red and green in shapes no single line of colours can hold: it takes two of them. */
    @Test
    void twoPaletteBlocksKeepBothPalettes() {
        NativeBridge.assumeLoaded();
        ByteBuffer source = image((x, y, c) -> {
            boolean left = (x & 3) < 2;
            int shade = (x + y & 1) * 60;
            return switch (c) {
                case 0 -> left ? 180 + shade : 20;
                case 1 -> left ? 30 : 150 + shade;
                case 2 -> 40;
                default -> 255;
            };
        });
        check(source, 38, "two palettes");
    }

    /** Red and green vary by the same amount, one up and the other down: at right angles to their variances. */
    @Test
    void oppositeColoursAreKeptApart() {
        NativeBridge.assumeLoaded();
        String[] rows = {"RRGG", "RGGG", "RRGG", "RGGG"};
        check(image((x, y, c) -> c == 3 || c == (rows[y & 3].charAt(x & 3) == 'R' ? 0 : 1) ? 255 : 0), 60, "red and green");
    }

    @Test
    void sizeIsSixteenBytesPerBlock() {
        ByteBuffer source = image((x, y, c) -> 100);
        assertEquals(((WIDTH + 3) / 4) * ((HEIGHT + 3) / 4) * 16, SoftwareAstcEncoder.encode(source, WIDTH, HEIGHT).remaining());
    }

    private static void check(ByteBuffer source, double minPsnr, String what) {
        ByteBuffer blocks = SoftwareAstcEncoder.encode(source, WIDTH, HEIGHT);
        assertNotNull(blocks);
        double psnr = psnr(source, decode(blocks));
        System.out.printf("[consumption] Java ASTC %s: %.1f dB (astc-encoder decode)%n", what, psnr);
        assertTrue(psnr >= minPsnr, what + ": " + psnr + " dB, expected " + minPsnr);
    }

    private static ByteBuffer decode(ByteBuffer blocks) {
        ByteBuffer decoded = JniCompressionBackend.decompressAstc(blocks, WIDTH, HEIGHT, 4, 4);
        assertNotNull(decoded, "astc-encoder rejected the blocks");
        return decoded;
    }

    private interface Texel {
        int at(int x, int y, int channel);
    }

    private static ByteBuffer image(Texel texel) {
        ByteBuffer buffer = ByteBuffer.allocateDirect(WIDTH * HEIGHT * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (int y = 0; y < HEIGHT; y++) {
            for (int x = 0; x < WIDTH; x++) {
                for (int c = 0; c < 4; c++) {
                    buffer.put((byte) Math.max(0, Math.min(255, texel.at(x, y, c))));
                }
            }
        }
        return buffer.flip();
    }

    private static double psnr(ByteBuffer a, ByteBuffer b) {
        double squared = 0;
        int n = WIDTH * HEIGHT * 4;
        for (int i = 0; i < n; i++) {
            double d = (a.get(i) & 0xFF) - (b.get(i) & 0xFF);
            squared += d * d;
        }
        double mse = squared / n;
        return mse == 0 ? 99 : 10 * Math.log10(255.0 * 255.0 / mse);
    }
}
