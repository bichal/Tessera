package net.bichal.mods.tessera.atlas;

import net.bichal.mods.tessera.compress.CompressionPipeline.Encoder;
import net.bichal.mods.tessera.compress.CompressionPipeline.Target;
import net.bichal.mods.tessera.compress.backend.TesseraRuntime;
import net.bichal.mods.tessera.compress.gpu.GpuCompression;
import net.bichal.mods.tessera.config.Config;

/**
 * What a chain's blocks depend on besides the image and the format: the quality asked for, and whose they are. Those of
 * the pure-Java encoders must not be served forever once the native ones can be loaded, and those of the GPU
 * (experimental) are kept apart from the CPU's.
 */
public record Encoding(int quality, String encoder) {

    static final String NATIVE = "n", SOFTWARE = "s2";
    /** Bump when the compute shader's output changes. */
    private static final String COMPUTE = "g3";
    /** Bump when the output of the shaders of {@code everythingOnGpu} changes. */
    private static final String ALL_ON_GPU = "p2";

    /** With which an atlas in this format is encoded now. */
    static Encoding current(Target target) {
        return of(target == Target.BC7 && GpuCompression.activeEncoder() != null ? COMPUTE : TesseraRuntime.isNativeActive() ? NATIVE : SOFTWARE);
    }

    /** The native encoders', on the CPU. */
    public static Encoding byNative() {
        return of(NATIVE);
    }

    /** What {@code everythingOnGpu} encodes. */
    public static Encoding onGpu() {
        return of(ALL_ON_GPU);
    }

    private static Encoding of(String encoder) {
        return new Encoding(Config.get(Config.COMPRESSION_QUALITY), encoder);
    }

    /**
     * Whether blocks of {@code encoder} may be kept as these: the CPU takes some of the GPU's images, and its blocks are
     * no worse; but where the native encoder failed, the Java one's are not what is asked for the next time.
     */
    boolean takes(Encoder encoder) {
        return encoder != Encoder.SOFTWARE || this.encoder.equals(SOFTWARE);
    }
}
