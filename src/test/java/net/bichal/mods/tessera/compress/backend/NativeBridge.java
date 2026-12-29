package net.bichal.mods.tessera.compress.backend;

import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Whether the tests that need the native bridge can run. */
public final class NativeBridge {

    private NativeBridge() {
    }

    /**
     * Skips the test where no library was built for this platform. With {@code REQUIRE_LIBRARIES=1} in the environment
     * (CI's release build, {@code -Pbichal.native.strict=true}) it fails instead: a release must not pass without them.
     */
    public static void assumeLoaded() {
        assumeTrue(!TesseraRuntime.isCompatModeForced(), "the native bridge is turned off (-Dtessera.compatMode=true)");
        try {
            JniCompressionBackend.abiVersion();
        } catch (LinkageError e) {
            if ("1".equals(System.getenv("REQUIRE_LIBRARIES"))) {
                fail("the native bridge is required and did not load", e);
            }
            assumeTrue(false, "no native bridge for this platform (./gradlew buildNativeTesseraBridge): " + e);
        }
    }
}
