package net.bichal.mods.tessera.compress.backend;

import net.bichal.mods.tessera.compress.software.Bc7Decoder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Decides once, for the whole JVM lifetime, which {@link CompressionBackend} Tessera runs on:
 *
 * <ol>
 *   <li>with {@code -Dtessera.compatMode=true}, {@link SoftwareCompressionBackend}: the native library
 *       is not even unpacked;</li>
 *   <li>otherwise {@link JniCompressionBackend}, if its library loads and links. It works on every JDK
 *       without launch flags and copies nothing;</li>
 *   <li>if anything goes wrong there (no library for this system, one of another version),
 *       {@link SoftwareCompressionBackend}, and the reason is logged.</li>
 * </ol>
 *
 * <p>Other mods use {@code net.bichal.mods.tessera.api.TesseraFeatures} instead.
 */
public final class TesseraRuntime {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/Runtime");
    private static final String COMPAT_MODE_PROPERTY = "tessera.compatMode";

    private static volatile CompressionBackend backend;

    private TesseraRuntime() {
    }

    public static boolean isCompatModeForced() {
        return Boolean.getBoolean(COMPAT_MODE_PROPERTY);
    }

    /** Whether the native encoders are the ones in use, and not the pure-Java ones. */
    public static boolean isNativeActive() {
        return !(backend() instanceof SoftwareCompressionBackend);
    }

    /**
     * Decodes BC7 blocks for checks, not rendering: with the native decoder, or the one in Java without it.
     * {@code null} when they are rejected.
     */
    public static ByteBuffer decodeBc7(ByteBuffer blocks, int width, int height) {
        if (!isNativeActive()) {
            return Bc7Decoder.decode(blocks, width, height);
        }
        ByteBuffer direct = blocks;
        if (!blocks.isDirect()) {
            direct = ByteBuffer.allocateDirect(blocks.remaining()).order(ByteOrder.LITTLE_ENDIAN);
            direct.put(blocks.duplicate()).flip();
        }
        return JniCompressionBackend.decompressBc7(direct, width, height);
    }

    /** {@link #decodeBc7} for ASTC blocks of {@code blockWidth x blockHeight} texels, in a direct buffer. */
    public static ByteBuffer decodeAstc(ByteBuffer blocks, int width, int height,
                                                 int blockWidth, int blockHeight) {
        return isNativeActive() ? JniCompressionBackend.decompressAstc(blocks, width, height, blockWidth, blockHeight) : null;
    }

    /** Stateless pure-Java encoder; used as a per-job retry when the native backend fails. */
    public static CompressionBackend softwareBackend() {
        return SoftwareHolder.INSTANCE;
    }

    private static final class SoftwareHolder {
        static final CompressionBackend INSTANCE = new SoftwareCompressionBackend();
    }

    public static CompressionBackend backend() {
        CompressionBackend existing = backend;
        if (existing != null) {
            return existing;
        }
        synchronized (TesseraRuntime.class) {
            if (backend == null) {
                backend = selectBackend();
            }
            return backend;
        }
    }

    /** Selects the backend and encodes one block, which makes the native encoders build their tables. */
    public static void warmUp() {
        ByteBuffer block = ByteBuffer.allocateDirect(64);
        backend().compressBc7(block, 4, 4, 7);
        backend().compressBc1(block, 4, 4, 7);
    }

    private static CompressionBackend selectBackend() {
        if (isCompatModeForced()) {
            LOGGER.info("Tessera compat mode forced -- using software (pure Java) compression backend");
            return softwareBackend();
        }
        try {
            // The first use of the class loads the library and checks its version.
            JniCompressionBackend.abiVersion();
            CompressionBackend chosen = new JniCompressionBackend();
            LOGGER.info("Tessera native compression bridge available -- running at full performance ({})", chosen.name());
            return chosen;
        } catch (Throwable t) {
            Throwable cause = t instanceof ExceptionInInitializerError && t.getCause() != null ? t.getCause() : t;
            LOGGER.warn("Tessera native compression bridge unavailable ({}: {}) -- falling back to the pure-Java "
                            + "software encoder. Atlases will still compress, just at lower fidelity/throughput.",
                    cause.getClass().getSimpleName(), cause.getMessage());
            return softwareBackend();
        }
    }
}
