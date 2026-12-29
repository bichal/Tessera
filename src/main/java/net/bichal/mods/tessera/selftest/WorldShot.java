package net.bichal.mods.tessera.selftest;

import net.minecraft.client.Minecraft;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * {@code -Dtessera.selftest.world=<commands file>}: opens (creating it on the first run) a creative superflat world,
 * builds a showcase of textures with the commands of that file, stands the player in front of it and leaves
 * {@code tessera-world-ready} in the game directory for a screenshot.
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
            if (tick == OPEN_AFTER) {
                TestWorld.open(mc);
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
            if (command.equals("@f3")) {
                showDebugScreen(mc);
            } else if (!command.isEmpty()) {
                mc.player.connection.sendCommand(command);
            }
        } else if (since == last + READY_AFTER) {
            Files.writeString(mc.gameDirectory.toPath().resolve("tessera-world-ready"), "ready");
        } else if (since == last + STOP_AFTER) {
            mc.stop();
        }
    }

    /** The line {@code @f3} among the commands: with everything Tessera has for it, on the versions where players choose what it shows. */
    private static void showDebugScreen(Minecraft mc) {
        //? if >=26.4 {
        /*for (String entry : new String[]{"atlas_compression", "atlas_compression_breakdown"}) {
            mc.debugEntries.setStatus(net.minecraft.resources.ResourceKey.create(net.minecraft.client.core.registries.ClientRegistries.DEBUG_SCREEN_ENTRY,
                    net.bichal.mods.tessera.compat.TesseraCompat.id(entry)), net.bichal.mods.tessera.gui.DebugOverlay.shownStatus());
        }
        mc.debugEntries.setOverlayVisible(true);
        *///?} else if >=1.21.11 {
        /*for (String entry : new String[]{"atlas_compression", "atlas_compression_breakdown"}) {
            mc.debugEntries.setStatus(net.bichal.mods.tessera.compat.TesseraCompat.id(entry), net.bichal.mods.tessera.gui.DebugOverlay.shownStatus());
        }
        mc.debugEntries.setOverlayVisible(true);
        *///?}
    }
}
