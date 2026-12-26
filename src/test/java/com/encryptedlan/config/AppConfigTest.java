
package com.encryptedlan.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.util.Properties;
import java.util.logging.Level;

import static org.junit.jupiter.api.Assertions.*;

class AppConfigTest {

    @Test
    void shouldLoadConfigurationFromResources() {
        AppConfig config = AppConfig.load();

        assertNotNull(config);
        assertEquals(5050, config.getNetworkPort());
        assertEquals(
                Path.of("data/encrypted-lan.db"),
                config.getDatabasePath()
        );
        assertEquals(Level.INFO, config.getLogLevel());
    }

    @Test
    void shouldUseDefaultValuesWhenPropertiesAreMissing() {
        Properties properties = new Properties();

        AppConfig config = AppConfig.fromProperties(properties);

        assertEquals(5050, config.getNetworkPort());
        assertEquals(
                Path.of("data/encrypted-lan.db"),
                config.getDatabasePath()
        );
        assertEquals(Level.INFO, config.getLogLevel());
    }

    @Test
    void shouldLoadCustomConfiguration() {
        Properties properties = new Properties();

        properties.setProperty("network.port", "8080");
        properties.setProperty("database.path", "test/custom.db");
        properties.setProperty("logging.level", "FINE");

        AppConfig config = AppConfig.fromProperties(properties);

        assertEquals(8080, config.getNetworkPort());
        assertEquals(
                Path.of("test/custom.db"),
                config.getDatabasePath()
        );
        assertEquals(Level.FINE, config.getLogLevel());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "0", "-1", "65536", "70000", "abc", "", " "
    })
    void shouldUseDefaultPortWhenPortIsInvalid(String invalidPort) {
        Properties properties = new Properties();
        properties.setProperty("network.port", invalidPort);

        AppConfig config = AppConfig.fromProperties(properties);

        assertEquals(5050, config.getNetworkPort());
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 5050, 8080, 65535})
    void shouldAcceptValidPorts(int validPort) {
        Properties properties = new Properties();

        properties.setProperty(
                "network.port",
                String.valueOf(validPort)
        );

        AppConfig config = AppConfig.fromProperties(properties);

        assertEquals(validPort, config.getNetworkPort());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "   "})
    void shouldUseDefaultDatabasePathWhenPathIsBlank(
            String invalidPath) {

        Properties properties = new Properties();
        properties.setProperty("database.path", invalidPath);

        AppConfig config = AppConfig.fromProperties(properties);

        assertEquals(
                Path.of("data/encrypted-lan.db"),
                config.getDatabasePath()
        );
    }

    @Test
    void shouldUseDefaultDatabasePathWhenPathIsInvalid() {
        Properties properties = new Properties();
        properties.setProperty("database.path", "invalid\u0000path");

        AppConfig config = AppConfig.fromProperties(properties);

        assertEquals(
                Path.of("data/encrypted-lan.db"),
                config.getDatabasePath()
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "INVALID", "DEBUG", "", " "
    })
    void shouldUseDefaultLogLevelWhenLevelIsInvalid(
            String invalidLevel) {

        Properties properties = new Properties();
        properties.setProperty("logging.level", invalidLevel);

        AppConfig config = AppConfig.fromProperties(properties);

        assertEquals(Level.INFO, config.getLogLevel());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "OFF", "SEVERE", "WARNING", "INFO",
            "CONFIG", "FINE", "FINER", "FINEST", "ALL"
    })
    void shouldAcceptValidLogLevels(String validLevel) {
        Properties properties = new Properties();
        properties.setProperty("logging.level", validLevel);

        AppConfig config = AppConfig.fromProperties(properties);

        assertEquals(
                Level.parse(validLevel),
                config.getLogLevel()
        );
    }

    @Test
    void shouldTrimWhitespaceFromProperties() {
        Properties properties = new Properties();

        properties.setProperty("network.port", " 8080 ");
        properties.setProperty("database.path", " test/custom.db ");
        properties.setProperty("logging.level", " WARNING ");

        AppConfig config = AppConfig.fromProperties(properties);

        assertEquals(8080, config.getNetworkPort());
        assertEquals(
                Path.of("test/custom.db"),
                config.getDatabasePath()
        );
        assertEquals(Level.WARNING, config.getLogLevel());
    }

    @Test
    void shouldPreserveValidPropertiesWhenAnotherIsInvalid() {
        Properties properties = new Properties();

        properties.setProperty("network.port", "invalid");
        properties.setProperty("database.path", "test/custom.db");
        properties.setProperty("logging.level", "SEVERE");

        AppConfig config = AppConfig.fromProperties(properties);

        assertEquals(5050, config.getNetworkPort());
        assertEquals(
                Path.of("test/custom.db"),
                config.getDatabasePath()
        );
        assertEquals(Level.SEVERE, config.getLogLevel());
    }
}
