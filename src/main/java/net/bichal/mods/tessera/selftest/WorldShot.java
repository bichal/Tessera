package net.bichal.mods.tessera.selftest;

import net.minecraft.client.Minecraft;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * {@code -Dtessera.selftest.world=<commands file>}: opens (creating it on the first run) a creative superflat world,
 * builds a showcase of textures with the commands of that file, stands the player in front of it and leaves
 * {@code tessera-world-ready} in the game directory for a screenshot. Up to 1.21.4, and 26.1 on.
 */
final class WorldShot implements TesseraSelfTest.Run {

    static final String COMMANDS = System.getProperty("tessera.selftest.world");

    /** Ticks: the title screen, the world, between commands (the server drops those sent faster), the textures, the screenshot. */
    private static final int OPEN_AFTER = 150, SETTLE = 100, APART = 3, READY_AFTER = 500, STOP_AFTER = 620;

    private int joined;
    private List<String> commands;

    @Override
    public void tick(Minecraft mc, int tick) throws IOException {
        if (mc.level == null || mc.player == null) {
            if (tick == OPEN_AFTER && !TestWorld.open(mc)) {
                TesseraSelfTest.finish(mc, " (world shot)", false, List.of("not written for this version"));
            }
            return;
        }
        if (commands == null) {
            joined = tick;
            //? <1.21.10
            mc.options.hideGui = true;
            commands = Files.readAllLines(Path.of(COMMANDS));
            TesseraSelfTest.LOGGER.info("Tessera world shot: in the world, running {} commands", commands.size());
        }
        int since = tick - joined - SETTLE, last = commands.size() * APART;
        if (since >= 0 && since < last) {
            String command = since % APART == 0 ? commands.get(since / APART).strip() : "";
            if (!command.isEmpty()) {
                mc.player.connection.sendCommand(command);
            }
        } else if (since == last + READY_AFTER) {
            Files.writeString(mc.gameDirectory.toPath().resolve("tessera-world-ready"), "ready");
        } else if (since == last + STOP_AFTER) {
            mc.stop();
        }
    }
}
