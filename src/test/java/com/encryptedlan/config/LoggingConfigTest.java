
package com.encryptedlan.config;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Properties;
import java.util.logging.ConsoleHandler;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

import static org.junit.jupiter.api.Assertions.*;

class LoggingConfigTest {

    private Logger rootLogger;
    private Level originalLevel;
    private Handler[] originalHandlers;

    @BeforeEach
    void setUp() {
        rootLogger = Logger.getLogger("");

        originalLevel = rootLogger.getLevel();
        originalHandlers = rootLogger.getHandlers();

        // Preserve existing handlers without closing them.
        for (Handler handler : originalHandlers) {
            rootLogger.removeHandler(handler);
        }
    }

    @AfterEach
    void tearDown() {
        // Remove handlers created during the test.
        for (Handler handler : rootLogger.getHandlers()) {
            rootLogger.removeHandler(handler);
            handler.close();
        }

        // Restore the original logging configuration.
        rootLogger.setLevel(originalLevel);

        for (Handler handler : originalHandlers) {
            rootLogger.addHandler(handler);
        }
    }

    private AppConfig createConfig(String logLevel) {
        Properties properties = new Properties();

        properties.setProperty("logging.level", logLevel);

        return AppConfig.fromProperties(properties);
    }

    @Test
    void shouldConfigureDefaultLoggingLevel() {
        AppConfig config = AppConfig.fromProperties(new Properties());

        LoggingConfig.configure(config);

        assertEquals(Level.INFO, rootLogger.getLevel());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "OFF", "SEVERE", "WARNING", "INFO",
            "CONFIG", "FINE", "FINER", "FINEST", "ALL"
    })
    void shouldConfigureRequestedLoggingLevel(String logLevel) {
        AppConfig config = createConfig(logLevel);

        LoggingConfig.configure(config);

        assertEquals(
                Level.parse(logLevel),
                rootLogger.getLevel());
    }

    @Test
    void shouldCreateExactlyOneConsoleHandler() {
        AppConfig config = createConfig("INFO");

        LoggingConfig.configure(config);

        Handler[] handlers = rootLogger.getHandlers();

        assertEquals(1, handlers.length);
        assertInstanceOf(ConsoleHandler.class, handlers[0]);
    }

    @Test
    void shouldConfigureHandlerLoggingLevel() {
        AppConfig config = createConfig("FINE");

        LoggingConfig.configure(config);

        Handler handler = rootLogger.getHandlers()[0];

        assertEquals(Level.FINE, handler.getLevel());
    }

    @Test
    void shouldUseSimpleFormatter() {
        AppConfig config = createConfig("INFO");

        LoggingConfig.configure(config);

        Handler handler = rootLogger.getHandlers()[0];

        assertInstanceOf(
                SimpleFormatter.class,
                handler.getFormatter());
    }

    @Test
    void shouldNotDuplicateHandlersWhenConfiguredMultipleTimes() {
        AppConfig config = createConfig("INFO");

        LoggingConfig.configure(config);
        LoggingConfig.configure(config);
        LoggingConfig.configure(config);

        assertEquals(1, rootLogger.getHandlers().length);
    }

    @Test
    void shouldUpdateLoggingLevelWhenReconfigured() {
        LoggingConfig.configure(createConfig("INFO"));

        LoggingConfig.configure(createConfig("WARNING"));

        assertEquals(Level.WARNING, rootLogger.getLevel());

        assertEquals(1, rootLogger.getHandlers().length);

        assertEquals(
                Level.WARNING,
                rootLogger.getHandlers()[0].getLevel());
    }

    @Test
    void shouldFilterMessagesBelowConfiguredLevel() {
        LoggingConfig.configure(createConfig("WARNING"));

        assertTrue(rootLogger.isLoggable(Level.SEVERE));
        assertTrue(rootLogger.isLoggable(Level.WARNING));

        assertFalse(rootLogger.isLoggable(Level.INFO));
        assertFalse(rootLogger.isLoggable(Level.FINE));
    }

    @Test
    void shouldDisableLoggingWhenLevelIsOff() {
        LoggingConfig.configure(createConfig("OFF"));

        assertFalse(rootLogger.isLoggable(Level.SEVERE));
        assertFalse(rootLogger.isLoggable(Level.WARNING));
        assertFalse(rootLogger.isLoggable(Level.INFO));
        assertFalse(rootLogger.isLoggable(Level.FINE));
    }

    @Test
    void shouldUseDefaultLevelWhenConfiguredLevelIsInvalid() {
        AppConfig config = createConfig("INVALID");

        LoggingConfig.configure(config);

        assertEquals(Level.INFO, rootLogger.getLevel());

        assertEquals(
                Level.INFO,
                rootLogger.getHandlers()[0].getLevel());
    }

    @Test
    void shouldRejectNullConfiguration() {
        assertThrows(
                NullPointerException.class,
                () -> LoggingConfig.configure(null));
    }
}
