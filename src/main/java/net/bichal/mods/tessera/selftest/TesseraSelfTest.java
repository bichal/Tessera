package net.bichal.mods.tessera.selftest;

import net.bichal.mods.tessera.compat.Vulkan;
import net.minecraft.client.Minecraft;
//? if fabric {
/*import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
*///?} else {
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;
//?}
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
 *   <li>{@link WorldShot} ({@code -Dtessera.selftest.world=<file>}): nothing; a world to photograph.</li>
 * </ul>
 */
public final class TesseraSelfTest {

    /** One of them: called at the end of each client tick, counted from 1, until it calls {@link #finish} or stops the game. */
    interface Run {
        void tick(Minecraft mc, int tick) throws IOException;
    }

    public static final boolean ENABLED = Boolean.getBoolean("tessera.selftest");

    static final Logger LOGGER = LoggerFactory.getLogger("Tessera/SelfTest");

    private static Run run;
    private static int ticks;
    private static boolean done;

    private TesseraSelfTest() {
    }

    public static void register() {
        //? if fabric {
        /*ClientTickEvents.END_CLIENT_TICK.register(TesseraSelfTest::tick);
        *///?} else
        NeoForge.EVENT_BUS.addListener(ClientTickEvent.Post.class, event -> tick(Minecraft.getInstance()));
    }

    private static void tick(Minecraft mc) {
        if (done) {
            return;
        }
        if (run == null) {
            run = WorldShot.COMMANDS != null ? new WorldShot() : ScreenRun.WANTED ? new ScreenRun()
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
