
package com.encryptedlan.config;

import java.util.Objects;
import java.util.logging.ConsoleHandler;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

public final class LoggingConfig {

    private LoggingConfig() {
        // Utility class: prevent instantiation.
    }

    public static synchronized void configure(AppConfig config) {

        Objects.requireNonNull(config, "config must not be null");

        Level level = config.getLogLevel();

        Logger rootLogger = Logger.getLogger("");

        // Remove existing handlers to avoid duplicate logs.
        for (Handler handler : rootLogger.getHandlers()) {
            rootLogger.removeHandler(handler);
            handler.close();
        }

        // Configure the global logging level.
        rootLogger.setLevel(level);

        // Configure console output.
        ConsoleHandler consoleHandler = new ConsoleHandler();

        consoleHandler.setLevel(level);
        consoleHandler.setFormatter(new SimpleFormatter());

        rootLogger.addHandler(consoleHandler);
    }
}
