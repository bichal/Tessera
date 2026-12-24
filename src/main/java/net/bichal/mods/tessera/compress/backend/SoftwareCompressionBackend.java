package net.bichal.mods.tessera.compress.backend;

import net.bichal.mods.tessera.compress.software.SoftwareAstcEncoder;
import net.bichal.mods.tessera.compress.software.SoftwareBc1Encoder;
import net.bichal.mods.tessera.compress.software.SoftwareBc7Encoder;
import net.bichal.mods.tessera.compress.software.TransparentTexelBleed;

import java.nio.ByteBuffer;

/**
 * The encoders in plain Java, which work everywhere: used where the native library does not load, and with
 * {@code -Dtessera.compatMode=true}. They have one quality; {@code qualityPreset} makes no difference.
 */
final class SoftwareCompressionBackend implements CompressionBackend {

    @Override
    public ByteBuffer compressBc7(ByteBuffer rgba8Direct, int width, int height, int qualityPreset, boolean bleed) {
        if (bleed) {
            TransparentTexelBleed.apply(rgba8Direct, width, height);
        }
        return SoftwareBc7Encoder.encode(rgba8Direct, width, height);
    }

    @Override
    public ByteBuffer compressBc1(ByteBuffer rgba8Direct, int width, int height, int qualityPreset, boolean bleed) {
        if (bleed) {
            TransparentTexelBleed.apply(rgba8Direct, width, height);
        }
        return SoftwareBc1Encoder.encode(rgba8Direct, width, height);
    }

    @Override
    public ByteBuffer compressAstc(ByteBuffer rgba8Direct, int width, int height, int blockWidth, int blockHeight,
                                   int qualityPreset, boolean guardQuality) {
        return SoftwareAstcEncoder.encode(rgba8Direct, width, height, blockWidth, blockHeight, guardQuality);
    }

    @Override
    public boolean supportsAstc() {
        return true;
    }

    @Override
    public boolean supportsBc7() {
        return true;
    }

    @Override
    public boolean supportsBc1() {
        return true;
    }

    @Override
    public String name() {
        return "software (pure Java)";
    }
}
