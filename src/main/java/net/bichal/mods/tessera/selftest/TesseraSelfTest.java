package net.bichal.mods.tessera.selftest;

import net.bichal.mods.tessera.compat.Platform;
import net.bichal.mods.tessera.compat.Vulkan;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * Client self-test ({@code -Dtessera.selftest=true}, Gradle task {@code selftest}): checks Tessera in the running
 * game, writes {@code tessera-selftest.txt} in the game directory, whose first line ends with PASS or FAIL, and
 * quits. Runs headless in CI (Xvfb + Mesa). What is checked is one of these:
 *
 * <ul>
 *   <li>{@link OpenGlRun}, unless asked for another: every texture Tessera has touched, read back through OpenGL;</li>
 *   <li>{@link VulkanRun}, the same when the game draws with Vulkan, where they cannot be read back;</li>
 *   <li>{@link ScreenRun} ({@code -Dtessera.selftest.screen=true}): the settings screen;</li>
 *   <li>{@link WorldShot} ({@code -Dtessera.selftest.world=<file>}): nothing; a world to photograph;</li>
 *   <li>{@link ModesRun} ({@code -Dtessera.selftest.modes=true}): nothing; how fast each way of animating the blocks is.</li>
 * </ul>
 */
public final class TesseraSelfTest {

    /** One of them: called at the end of each client tick, counted from 1, until it calls {@link #finish} or stops the game. */
    interface Run {
        void tick(Minecraft mc, int tick) throws IOException;
    }

    /** Never in a released jar, which has nothing else of this package. */
    public static final boolean ENABLED = Boolean.getBoolean("tessera.selftest") && TesseraSelfTest.class.getResource("OpenGlRun.class") != null;

    static final Logger LOGGER = LoggerFactory.getLogger("Tessera/SelfTest");

    private static Run run;
    private static int ticks;
    private static boolean done;

    private TesseraSelfTest() {
    }

    public static void register() {
        Platform.eachTick(TesseraSelfTest::tick);
    }

    // What mixins tell a run. They name no other class of this package: Mixin looks up every class a mixin refers to
    // when it applies it, run or not, and a released jar has only this one.

    public static void beginAnimationCycle() {
        if (ENABLED) {
            ModesRun.beginAnimCycle();
        }
    }

    public static void endAnimationCycle() {
        if (ENABLED) {
            ModesRun.endAnimCycle();
        }
    }

    public static void frameDrawn() {
        if (ENABLED) {
            ModesRun.frame();
        }
    }

    private static void tick(Minecraft mc) {
        if (done) {
            return;
        }
        if (run == null) {
            run = WorldShot.COMMANDS != null ? new WorldShot() : ScreenRun.WANTED ? new ScreenRun() : ModesRun.WANTED ? new ModesRun()
                    : Vulkan.active() ? new VulkanRun() : new OpenGlRun();
        }
        try {
            run.tick(mc, ++ticks);
        } catch (IOException | RuntimeException | LinkageError e) {
            LOGGER.error("Tessera self-test crashed", e);
            finish(mc, "", false, List.of("crashed: " + e));
        }
    }

    /**
     * Writes the report and stops the game.
     *
     * @param what of a run other than the usual one, in the first line
     */
    static void finish(Minecraft mc, String what, boolean pass, List<String> lines) {
        done = true;
        List<String> report = new ArrayList<>(lines);
        report.add(0, "tessera selftest " + System.getProperty("tessera.selftest.version", "?") + what + ": " + (pass ? "PASS" : "FAIL"));
        report.forEach(LOGGER::info);
        try {
            Files.write(mc.gameDirectory.toPath().resolve("tessera-selftest.txt"), report);
        } catch (IOException e) {
            LOGGER.error("Tessera self-test: cannot write the report", e);
        }
        mc.stop();
    }
}
