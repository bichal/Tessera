package net.bichal.mods.tessera.compress.software;

import java.nio.ByteBuffer;

/**
 * Encodes BC1 in plain Java, for opaque textures where the native encoder is not available. Simple and fast: the two colours
 * of a block are the corners of the box its texels lie in, and each texel takes the nearest of the four.
 */
public final class SoftwareBc1Encoder {

    private static final int BYTES_PER_BLOCK = 8;

    private SoftwareBc1Encoder() {
    }

    public static ByteBuffer encode(ByteBuffer rgba8, int width, int height) {
        return BlockMath.encodeBlocks(rgba8, width, height, BYTES_PER_BLOCK, () -> new Encoder(new int[BlockMath.BLOCK_TEXELS * 4]));
    }

    private record Encoder(int[] texels) implements BlockMath.BlockEncoder {

        @Override
        public void write(ByteBuffer out, int at) {
            encodeBlock(texels, out, at);
        }
    }

    private static void encodeBlock(int[] block, ByteBuffer out, int at) {
        int minR = 255, minG = 255, minB = 255;
        int maxR = 0, maxG = 0, maxB = 0;
        for (int i = 0; i < BlockMath.BLOCK_TEXELS; i++) {
            int r = block[i * 4], g = block[i * 4 + 1], b = block[i * 4 + 2];
            minR = Math.min(minR, r);
            minG = Math.min(minG, g);
            minB = Math.min(minB, b);
            maxR = Math.max(maxR, r);
            maxG = Math.max(maxG, g);
            maxB = Math.max(maxB, b);
        }

        int c0_565 = BlockMath.pack565(maxR, maxG, maxB);
        int c1_565 = BlockMath.pack565(minR, minG, minB);
        // Four colours need c0 > c1; otherwise the block has three, and transparent black.
        if (c0_565 <= c1_565) {
            if (c0_565 == c1_565) {
                // One colour: move the other one out of the way.
                if (c0_565 == 0) {
                    c0_565 = 1;
                } else {
                    c1_565 = c0_565 - 1;
                }
            } else {
                int tmp = c0_565;
                c0_565 = c1_565;
                c1_565 = tmp;
            }
        }

        // Unpacked into locals: no per-block array allocation.
        int c0r = BlockMath.expandR(c0_565), c0g = BlockMath.expandG(c0_565), c0b = BlockMath.expandB(c0_565);
        int c1r = BlockMath.expandR(c1_565), c1g = BlockMath.expandG(c1_565), c1b = BlockMath.expandB(c1_565);
        // The colours between are those the decoder makes: of the 8-bit values, not of the 5 or 6 bits.
        int r2 = (2 * c0r + c1r) / 3, g2 = (2 * c0g + c1g) / 3, b2 = (2 * c0b + c1b) / 3;
        int r3 = (c0r + 2 * c1r) / 3, g3 = (c0g + 2 * c1g) / 3, b3 = (c0b + 2 * c1b) / 3;

        int indices = 0;
        for (int i = 0; i < BlockMath.BLOCK_TEXELS; i++) {
            int r = block[i * 4], g = block[i * 4 + 1], b = block[i * 4 + 2];
            int d0 = BlockMath.rgbDistanceSquared(r, g, b, c0r, c0g, c0b);
            int d1 = BlockMath.rgbDistanceSquared(r, g, b, c1r, c1g, c1b);
            int d2 = BlockMath.rgbDistanceSquared(r, g, b, r2, g2, b2);
            int d3 = BlockMath.rgbDistanceSquared(r, g, b, r3, g3, b3);
            int best = 0;
            int bestDist = d0;
            if (d1 < bestDist) {
                best = 1;
                bestDist = d1;
            }
            if (d2 < bestDist) {
                best = 2;
                bestDist = d2;
            }
            if (d3 < bestDist) {
                best = 3;
            }
            indices |= best << (i * 2);
        }

        out.putShort(at, (short) c0_565).putShort(at + 2, (short) c1_565).putInt(at + 4, indices);
    }
}
