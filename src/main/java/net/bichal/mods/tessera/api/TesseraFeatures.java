package net.bichal.mods.tessera.api;

import net.bichal.mods.tessera.compress.backend.TesseraRuntime;

/** What Tessera compresses with here, for other mods. What the JVM can do is Celeris's to say: {@code CelerisFeatures}. */
public final class TesseraFeatures {

    private TesseraFeatures() {
    }

    /** Whether textures are compressed by the native encoders (bc7enc_rdo, astc-encoder), and not by those in plain Java. */
    public static boolean isNativeCompressionActive() {
        return TesseraRuntime.isNativeActive();
    }

    /** The name of the encoders in use, for a log or a debug screen. */
    public static String compressionBackendName() {
        return TesseraRuntime.backend().name();
    }
}
