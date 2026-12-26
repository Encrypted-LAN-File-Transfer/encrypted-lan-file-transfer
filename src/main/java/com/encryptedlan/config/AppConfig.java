
package com.encryptedlan.config;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.Properties;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class AppConfig {

    private static final Logger LOGGER =
            Logger.getLogger(AppConfig.class.getName());

    private static final String CONFIG_FILE =
            "config.default.properties";

    private static final int DEFAULT_PORT = 5050;

    private static final String DEFAULT_DATABASE_PATH =
            "data/encrypted-lan.db";

    private static final Level DEFAULT_LOG_LEVEL = Level.INFO;

    private final int networkPort;
    private final Path databasePath;
    private final Level logLevel;

    private AppConfig(Properties properties) {
        this.networkPort = readPort(properties);
        this.databasePath = readDatabasePath(properties);
        this.logLevel = readLogLevel(properties);
    }

    public static AppConfig load() {

        Properties properties = new Properties();

        try (InputStream input = AppConfig.class
                .getClassLoader()
                .getResourceAsStream(CONFIG_FILE)) {

            if (input != null) {
                properties.load(input);
            } else {
                LOGGER.warning(
                        "Configuration file not found. "
                                + "Using default values.");
            }

        } catch (IOException | IllegalArgumentException e) {
            LOGGER.log(Level.WARNING,
                    "Unable to load configuration. "
                            + "Using default values.", e);

            properties.clear();
        }

        return fromProperties(properties);
    }

    static AppConfig fromProperties(Properties properties) {
        return new AppConfig(properties);
    }

    private static int readPort(Properties properties) {

        String value = properties.getProperty(
                "network.port",
                String.valueOf(DEFAULT_PORT)
        ).trim();

        try {
            int port = Integer.parseInt(value);

            if (port >= 1 && port <= 65535) {
                return port;
            }

        } catch (NumberFormatException e) {
            // Fall back to the default port.
        }

        LOGGER.warning(
                "Invalid network.port. Using default port: "
                        + DEFAULT_PORT);

        return DEFAULT_PORT;
    }

    private static Path readDatabasePath(Properties properties) {

        String value = properties.getProperty(
                "database.path",
                DEFAULT_DATABASE_PATH
        ).trim();

        if (!value.isEmpty()) {
            try {
                return Path.of(value);

            } catch (IllegalArgumentException e) {
                // Fall back to the default database path.
            }
        }

        LOGGER.warning(
                "Invalid database.path. Using default path.");

        return Path.of(DEFAULT_DATABASE_PATH);
    }

    private static Level readLogLevel(Properties properties) {

        String value = properties.getProperty(
                "logging.level",
                DEFAULT_LOG_LEVEL.getName()
        ).trim();

        try {
            return Level.parse(value);

        } catch (IllegalArgumentException e) {
            LOGGER.warning(
                    "Invalid logging.level. Using INFO.");

            return DEFAULT_LOG_LEVEL;
        }
    }

    public int getNetworkPort() {
        return networkPort;
    }

    public Path getDatabasePath() {
        return databasePath;
    }

    public Level getLogLevel() {
        return logLevel;
    }
}
