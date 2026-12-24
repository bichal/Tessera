package net.bichal.mods.tessera.gui;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Marker;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.filter.AbstractFilter;
import org.apache.logging.log4j.message.Message;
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

    private static Result decide(String formattedMessage) {
        if (formattedMessage != null && formattedMessage.contains(KNOWN_BENIGN_MESSAGE)) {
            return Result.DENY;
        }
        return Result.NEUTRAL;
    }

    @Override
    public Result filter(org.apache.logging.log4j.core.LogEvent event) {
        return decide(event.getMessage() == null ? null : event.getMessage().getFormattedMessage());
    }

    @Override
    public Result filter(Logger logger, Level level, Marker marker, String msg, Object... params) {
        return decide(msg);
    }

    @Override
    public Result filter(Logger logger, Level level, Marker marker, Object msg, Throwable t) {
        return decide(msg == null ? null : msg.toString());
    }

    @Override
    public Result filter(Logger logger, Level level, Marker marker, Message msg, Throwable t) {
        return decide(msg == null ? null : msg.getFormattedMessage());
    }
}
