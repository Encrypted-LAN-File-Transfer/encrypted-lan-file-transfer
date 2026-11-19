
package com.encryptedlan.persistence;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.encryptedlan.persistence.Database;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.*;

class DatabaseTest {

    @TempDir
    Path tempDir;

    @Test
    void shouldInitializeDatabaseAndCreateTables() throws Exception {
        Path dbPath = tempDir.resolve("test.db");
        Database database = new Database(dbPath);

        database.initialize();

        try (Connection conn = database.getConnection();
                Statement stmt = conn.createStatement()) {

            assertTrue(tableExists(stmt, "contacts"));
            assertTrue(tableExists(stmt, "transfer_records"));
            assertTrue(tableExists(stmt, "schema_version"));
        }
    }

    @Test
    void shouldStoreSchemaVersion() throws Exception {
        Database database = new Database(
                tempDir.resolve("version.db"));

        database.initialize();

        try (Connection conn = database.getConnection();
                Statement stmt = conn.createStatement();
                ResultSet rs = stmt.executeQuery(
                        "SELECT MAX(version) FROM schema_version")) {

            assertTrue(rs.next());
            assertEquals(1, rs.getInt(1));
        }
    }

    @Test
    void shouldEnableForeignKeysAndWal() throws Exception {
        Database database = new Database(
                tempDir.resolve("config.db"));

        database.initialize();

        try (Connection conn = database.getConnection();
                Statement stmt = conn.createStatement()) {

            try (ResultSet rs = stmt.executeQuery(
                    "PRAGMA foreign_keys")) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1));
            }

            try (ResultSet rs = stmt.executeQuery(
                    "PRAGMA journal_mode")) {
                assertTrue(rs.next());
                assertEquals("wal", rs.getString(1));
            }
        }
    }

    @Test
    void shouldInitializeTwiceWithoutError() throws Exception {
        Database database = new Database(
                tempDir.resolve("repeat.db"));

        database.initialize();
        assertDoesNotThrow(database::initialize);
    }

    private boolean tableExists(Statement stmt, String tableName)
            throws Exception {

        try (ResultSet rs = stmt.executeQuery(
                "SELECT name FROM sqlite_master " +
                        "WHERE type = 'table' AND name = '" +
                        tableName + "'")) {
            return rs.next();
        }
    }
    @Test
    void shouldConfigureBusyTimeout() throws Exception {
        Database database = new Database(
            tempDir.resolve("timeout.db"));

        database.initialize();

    try (Connection conn = database.getConnection();
         Statement stmt = conn.createStatement();
         ResultSet rs = stmt.executeQuery("PRAGMA busy_timeout")) {

        assertTrue(rs.next());
        assertEquals(5000, rs.getInt(1));
    }
    }
}
