package net.bichal.mods.tessera.compress.software;

import net.bichal.mods.tessera.util.ParallelWork;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.function.Supplier;

/** What the encoders in plain Java share: reading blocks of texels, and the arithmetic of 5 to 7 bit colours. */
final class BlockMath {

    static final int BLOCK_DIM = 4;
    static final int BLOCK_TEXELS = BLOCK_DIM * BLOCK_DIM;

    private BlockMath() {
    }

    /**
     * Reads a 4x4 block of an RGBA8 image; one over the image's edge repeats its last texels.
     *
     * @param out must be {@code BLOCK_TEXELS * 4} ints long; filled as
     *            {@code out[i*4 + c]} = channel {@code c} (0=R,1=G,2=B,3=A)
     *            of texel {@code i}, row-major within the block.
     */
    static void readBlock(ByteBuffer rgba8, int width, int height, int blockX, int blockY, int[] out) {
        for (int y = 0; y < BLOCK_DIM; y++) {
            int srcY = Math.min(blockY * BLOCK_DIM + y, height - 1);
            for (int x = 0; x < BLOCK_DIM; x++) {
                int srcX = Math.min(blockX * BLOCK_DIM + x, width - 1);
                int srcOffset = (srcY * width + srcX) * 4;
                int outOffset = (y * BLOCK_DIM + x) * 4;
                out[outOffset] = rgba8.get(srcOffset) & 0xFF;
                out[outOffset + 1] = rgba8.get(srcOffset + 1) & 0xFF;
                out[outOffset + 2] = rgba8.get(srcOffset + 2) & 0xFF;
                out[outOffset + 3] = rgba8.get(srcOffset + 3) & 0xFF;
            }
        }
    }

    static int blocksAcross(int dimension) {
        return (dimension + BLOCK_DIM - 1) / BLOCK_DIM;
    }

    /** Squared Euclidean distance between two RGB triples (no alpha). */
    static int rgbDistanceSquared(int r0, int g0, int b0, int r1, int g1, int b1) {
        int dr = r0 - r1;
        int dg = g0 - g1;
        int db = b0 - b1;
        return dr * dr + dg * dg + db * db;
    }

    static int quantizeTo(int value8, int bits) {
        int maxOut = (1 << bits) - 1;
        int maxIn = 255;
        return Math.round(value8 * (float) maxOut / maxIn);
    }

    /**
     * A component of {@code bits} bits (4 to 8) as 8, by repeating its upper ones, as every decoder of BC1 and BC7 does.
     */
    static int expandFrom(int valueBits, int bits) {
        return (valueBits << (8 - bits)) | (valueBits >>> (2 * bits - 8));
    }

    /** RGB565 of an 8-bit colour. */
    static int pack565(int r, int g, int b) {
        return (quantizeTo(r, 5) << 11) | (quantizeTo(g, 6) << 5) | quantizeTo(b, 5);
    }

    static int expandR(int packed565) {
        return expandFrom((packed565 >>> 11) & 0x1F, 5);
    }

    static int expandG(int packed565) {
        return expandFrom((packed565 >>> 5) & 0x3F, 6);
    }

    static int expandB(int packed565) {
        return expandFrom(packed565 & 0x1F, 5);
    }

    /** Encodes blocks one after the other, on one thread. */
    interface BlockEncoder {

        /** Where the texels of the next one go: {@link #readBlock}'s {@code out}. */
        int[] texels();

        /** Encodes them into {@code out} at {@code at}. */
        void write(ByteBuffer out, int at);
    }

    /** Blocks one worker takes at a time. */
    private static final int CHUNK = 256;

    /**
     * Encodes every 4x4 block of the image, on all cores.
     *
     * @param encoders makes one for each part of the image
     * @return direct and little-endian, ready for glCompressedTex(Sub)Image2D
     */
    static ByteBuffer encodeBlocks(ByteBuffer rgba8, int width, int height, int bytesPerBlock, Supplier<BlockEncoder> encoders) {
        int blocksX = blocksAcross(width), blocks = blocksX * blocksAcross(height);
        ByteBuffer out = ByteBuffer.allocateDirect(blocks * bytesPerBlock).order(ByteOrder.LITTLE_ENDIAN);
        ParallelWork.forEach((blocks + CHUNK - 1) / CHUNK, chunk -> {
            BlockEncoder encoder = encoders.get();
            int[] texels = encoder.texels();
            for (int i = chunk * CHUNK, end = Math.min(blocks, i + CHUNK); i < end; i++) {
                readBlock(rgba8, width, height, i % blocksX, i / blocksX, texels);
                encoder.write(out, i * bytesPerBlock);
            }
        });
        return out;
    }

}
