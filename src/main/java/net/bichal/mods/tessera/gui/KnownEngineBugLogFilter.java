package net.bichal.mods.tessera.gui;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.filter.AbstractFilter;
import org.slf4j.LoggerFactory;

/**
 * Keeps one message of a bug of the game out of the log, where it would repeat endlessly:
 * <a href="https://bugs.mojang.com/browse/MC/issues/MC-293754">MC-293754</a>, in the game without mods as well since 1.21.5. It
 * says {@code GL_INVALID_OPERATION in (null)}, so there is no telling which call it is about, and it is harmless.
 *
 * <p>Only that exact text is dropped, and only of the game's own OpenGL debug log: by its number (1282) or type, real errors
 * of other mods would go with it. Once the game no longer writes it, this does nothing.
 */
public final class KnownEngineBugLogFilter extends AbstractFilter {

    private static final String GL_DEBUG_LOGGER_NAME = "com.mojang.blaze3d.platform.GlDebug";

    private static final String KNOWN_BENIGN_MESSAGE =
            "Error has been generated. GL error GL_INVALID_OPERATION in (null): (ID: 173538523) Generic error";

    private static volatile boolean installed;

    private KnownEngineBugLogFilter() {
        super(Result.DENY, Result.NEUTRAL);
    }

    /** Once per game: later calls do nothing. */
    public static synchronized void install() {
        if (installed) {
            return;
        }
        installed = true;
        // By way of the configuration of the logger, or of the nearest one above it: Logger#addFilter is not public API.
        LoggerContext context = (LoggerContext) LogManager.getContext(false);
        LoggerConfig loggerConfig = context.getConfiguration().getLoggerConfig(GL_DEBUG_LOGGER_NAME);
        loggerConfig.addFilter(new KnownEngineBugLogFilter());
        context.updateLoggers();
        LoggerFactory.getLogger("Tessera").info("A harmless message of the game that would repeat endlessly is kept out of the log"
                + " (https://bugs.mojang.com/browse/MC/issues/MC-293754)");
    }

    @Override
    public Result filter(LogEvent event) {
        // The nearest configuration is usually that of every logger.
        return GL_DEBUG_LOGGER_NAME.equals(event.getLoggerName()) && event.getMessage() != null
                && event.getMessage().getFormattedMessage().contains(KNOWN_BENIGN_MESSAGE) ? Result.DENY : Result.NEUTRAL;
    }
}
