package net.bichal.mods.tessera.compress.backend;

import java.nio.ByteBuffer;

/**
 * An encoder on the CPU, native or in plain Java. {@link TesseraRuntime} chooses, and nothing else touches the native one:
 * its class loads the library, which fails where there is none for the system.
 */
public interface CompressionBackend {

    /**
     * Compresses {@code width x height} RGBA8 pixels from {@code rgba8Direct}
     * (a direct buffer, positioned at 0) to BC7 blocks.
     *
     * @param bleed give fully transparent texels their block's visible colour before encoding, as
     *              {@link net.bichal.mods.tessera.compress.software.TransparentTexelBleed} does; may change
     *              {@code rgba8Direct}
     * @return the compressed blocks, or {@code null} if compression failed
     * or BC7 isn't supported by this backend.
     */
    ByteBuffer compressBc7(ByteBuffer rgba8Direct, int width, int height, int qualityPreset, boolean bleed);

    /** BC1 counterpart of {@link #compressBc7}. Same contract. */
    ByteBuffer compressBc1(ByteBuffer rgba8Direct, int width, int height, int qualityPreset, boolean bleed);

    /** {@link #compressBc7(ByteBuffer, int, int, int, boolean)} of an image as it is. */
    default ByteBuffer compressBc7(ByteBuffer rgba8Direct, int width, int height, int qualityPreset) {
        return compressBc7(rgba8Direct, width, height, qualityPreset, false);
    }

    /** {@link #compressBc1(ByteBuffer, int, int, int, boolean)} of an image as it is. */
    default ByteBuffer compressBc1(ByteBuffer rgba8Direct, int width, int height, int qualityPreset) {
        return compressBc1(rgba8Direct, width, height, qualityPreset, false);
    }

    /**
     * ASTC LDR counterpart of {@link #compressBc7}, for blocks of {@code blockWidth x blockHeight}
     * texels (16 bytes each). Same contract; {@code null} when this backend has no ASTC encoder, or
     * (software only, {@code guardQuality}) when it cannot reach an acceptable quality for the image.
     */
    ByteBuffer compressAstc(ByteBuffer rgba8Direct, int width, int height, int blockWidth, int blockHeight,
                            int qualityPreset, boolean guardQuality);

    boolean supportsBc7();

    boolean supportsBc1();

    boolean supportsAstc();

    /** Short name for logging ("native (JNI)", "software (pure Java)"). */
    String name();
}
