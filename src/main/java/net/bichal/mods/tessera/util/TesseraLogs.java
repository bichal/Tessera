package net.bichal.mods.tessera.util;

import net.bichal.mods.tessera.config.Config;
import org.slf4j.Logger;

/**
 * Verbose per-atlas and per-system logs: kept at {@code DEBUG} by default (so {@code logs/latest.log} stays quiet while
 * {@code logs/debug.log} keeps the full trace), and emitted at {@code INFO} when {@link Config#SHOW_EXTENDED_DEBUG_BREAKDOWN}
 * is enabled.
 */
public final class TesseraLogs {

    private TesseraLogs() {
    }

    public static void detail(Logger logger, String format, Object... args) {
        if (verbose()) {
            logger.info(format, args);
        } else {
            logger.debug(format, args);
        }
    }

    private static boolean verbose() {
        try {
            return Config.get(Config.SHOW_EXTENDED_DEBUG_BREAKDOWN);
        } catch (RuntimeException | LinkageError ignored) {
            return false;
        }
    }
}
