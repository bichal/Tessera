package net.bichal.mods.tessera.compress.backend;

import net.bichal.mods.celeris.util.NativeLibraries;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/**
 * Native encoders over JNI: bc7enc_rdo (BC7, BC1) and ARM's astc-encoder (ASTC). JNI works on every JDK without launch flags,
 * and nothing is copied: the native side reads and writes the direct buffers.
 *
 * <p>The library is loaded when this class is. If that fails, for want of one for the system or because it is of another
 * version, so does loading the class, and {@link TesseraRuntime} takes the encoders in plain Java.
 */
final class JniCompressionBackend implements CompressionBackend {

    /** Must match kTesseraJniAbiVersion in tessera_bridge.cpp. */
    static final int EXPECTED_ABI_VERSION = 5;
    private static final int BC7_BYTES_PER_BLOCK = 16;
    private static final int BC1_BYTES_PER_BLOCK = 8;

    static {
        System.load(NativeLibraries.extract(JniCompressionBackend.class, System.mapLibraryName("tessera_bridge")).toString());
        int abi = nativeAbiVersion();
        if (abi != EXPECTED_ABI_VERSION) {
            throw new UnsatisfiedLinkError("tessera_bridge ABI " + abi + ", expected " + EXPECTED_ABI_VERSION);
        }
    }

    private static native int nativeAbiVersion();

    private static native long nativeCompress(ByteBuffer src, int width, int height, int quality,
                                              boolean bc7, boolean bleed, ByteBuffer dst);

    /** See {@link AtlasKernel}, which calls these seven. */
    static native double nativePunchThrough(ByteBuffer rgba, int width, int height, ByteBuffer blocks);

    static native int nativeBuildFrames(ByteBuffer image, int stride, int imageHeight, int[] mapX, int[] mapY,
                                        int[] corners, double[] weights, int blend, long seed, ByteBuffer dst,
                                        long[] hashes);

    static native int nativeDigestSprites(long[] addresses, int[] places, long[] digest);

    static native int nativeAssembleSprites(long[] addresses, int[] places, ByteBuffer dst, int width, int height);

    static native int nativeBuildMipChain(ByteBuffer chain, int width, int height, int levels);

    static native int nativeFilterSprite(long[] levels, int[] layout, float[] weights, FloatBuffer linear, ByteBuffer encoded);

    static native int nativeBleed(ByteBuffer rgba, int width, int height);

    private static native int nativeDecompressBc7(ByteBuffer src, int width, int height, ByteBuffer dst);

    private static native long nativeCompressAstc(ByteBuffer src, int width, int height, int blockWidth,
                                                  int blockHeight, int quality, ByteBuffer dst);

    private static native int nativeDecompressAstc(ByteBuffer src, int width, int height, int blockWidth,
                                                   int blockHeight, ByteBuffer dst);

    /** Bytes of an ASTC image: 16 per block, partial blocks at the edges count whole. */
    private static long astcBytes(int width, int height, int blockWidth, int blockHeight) {
        if (width <= 0 || height <= 0 || blockWidth <= 0 || blockHeight <= 0) {
            return -1L;
        }
        long bx = ((long) width + blockWidth - 1L) / blockWidth;
        long by = ((long) height + blockHeight - 1L) / blockHeight;
        if (bx > Long.MAX_VALUE / 16L / by) {
            return Long.MAX_VALUE;
        }
        return bx * by * 16L;
    }

    /** The ABI version the loaded library reports; the static initializer already checks it. */
    static int abiVersion() {
        return nativeAbiVersion();
    }

    /**
     * Decodes BC7 blocks to RGBA8 with the bundled decoder. Used by the round-trip
     * checks ({@code NativeBridgeSelfTest}, and the GPU encoder check at startup), not to render.
     *
     * @return width * height RGBA8 texels, or {@code null} if the decoder rejects the input
     */
    static ByteBuffer decompressBc7(ByteBuffer bc7, int width, int height) {
        if (bc7 == null || !bc7.isDirect()) {
            throw new IllegalArgumentException("decompressBc7 requires a direct source buffer");
        }
        if (width <= 0 || height <= 0) {
            return null;
        }
        long outBytes = (long) width * height * 4L;
        if (outBytes > Integer.MAX_VALUE) {
            return null;
        }
        ByteBuffer dst = ByteBuffer.allocateDirect((int) outBytes).order(ByteOrder.LITTLE_ENDIAN);
        return nativeDecompressBc7(bc7.slice(), width, height, dst) == 0 ? dst : null;
    }

    /**
     * Decodes ASTC LDR blocks to RGBA8 with astc-encoder's decoder: an implementation independent of
     * Tessera's own encoders, used by the round-trip checks, not by the game.
     *
     * @return width * height RGBA8 texels, or {@code null} if the decoder rejects the input
     */
    static ByteBuffer decompressAstc(ByteBuffer astc, int width, int height, int blockWidth, int blockHeight) {
        if (astc == null || !astc.isDirect()) {
            throw new IllegalArgumentException("decompressAstc requires a direct source buffer");
        }
        if (width <= 0 || height <= 0 || blockWidth < 4 || blockHeight < 4 || blockWidth > 12 || blockHeight > 12) {
            return null;
        }
        long outBytes = (long) width * height * 4L;
        if (outBytes > Integer.MAX_VALUE) {
            return null;
        }
        ByteBuffer dst = ByteBuffer.allocateDirect((int) outBytes).order(ByteOrder.LITTLE_ENDIAN);
        return nativeDecompressAstc(astc.slice(), width, height, blockWidth, blockHeight, dst) == 0 ? dst : null;
    }

    @Override
    public ByteBuffer compressAstc(ByteBuffer rgba8Direct, int width, int height, int blockWidth, int blockHeight,
                                   int qualityPreset) {
        if (rgba8Direct == null || !rgba8Direct.isDirect()) {
            throw new IllegalArgumentException("JniCompressionBackend requires a direct source buffer");
        }
        long size = astcBytes(width, height, blockWidth, blockHeight);
        if (size <= 0 || size > Integer.MAX_VALUE) {
            return null;
        }
        ByteBuffer dst = ByteBuffer.allocateDirect((int) size).order(ByteOrder.LITTLE_ENDIAN);
        long written = nativeCompressAstc(rgba8Direct.slice(), width, height, blockWidth, blockHeight, qualityPreset, dst);
        if (written <= 0) {
            return null;
        }
        dst.limit((int) written);
        return dst;
    }

    @Override
    public ByteBuffer compressBc7(ByteBuffer rgba8Direct, int width, int height, int qualityPreset, boolean bleed) {
        return compress(rgba8Direct, width, height, qualityPreset, true, bleed);
    }

    @Override
    public ByteBuffer compressBc1(ByteBuffer rgba8Direct, int width, int height, int qualityPreset, boolean bleed) {
        return compress(rgba8Direct, width, height, qualityPreset, false, bleed);
    }

    private static ByteBuffer compress(ByteBuffer rgba8Direct, int width, int height, int quality, boolean bc7,
                                       boolean bleed) {
        if (rgba8Direct == null || !rgba8Direct.isDirect()) {
            throw new IllegalArgumentException("JniCompressionBackend requires a direct source buffer");
        }
        if (width <= 0 || height <= 0) {
            return null;
        }
        // Native code reads from the buffer's base address, so pass a slice
        // starting at the current position.
        ByteBuffer src = rgba8Direct.slice();
        long blocksX = ((long) width + 3L) >> 2;
        long blocksY = ((long) height + 3L) >> 2;
        long blockBytes = bc7 ? BC7_BYTES_PER_BLOCK : BC1_BYTES_PER_BLOCK;
        if (blocksX > Integer.MAX_VALUE / blockBytes / blocksY) {
            return null;
        }
        long size = blocksX * blocksY * blockBytes;
        ByteBuffer dst = ByteBuffer.allocateDirect((int) size).order(ByteOrder.LITTLE_ENDIAN);
        long written = nativeCompress(src, width, height, quality, bc7, bleed, dst);
        if (written <= 0) {
            return null; // -1: encoder failure; < -1: undersized dst (should be unreachable)
        }
        dst.limit((int) written);
        return dst;
    }

    @Override
    public String name() {
        return "native (JNI)";
    }
}
