package com.encryptedlan.persistence;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Objects;

/**
 * Gestion des connexions et de l'initialisation SQLite.
 *
 * Une connexion est ouverte par opération.
 * L'appelant doit fermer chaque connexion avec try-with-resources.
 */
public final class Database {

    private final String jdbcUrl;

    /**
     * Base SQLite stockée dans un fichier local.
     */
    public Database(Path databasePath) {
        Objects.requireNonNull(databasePath, "databasePath");

        Path absolutePath = databasePath.toAbsolutePath().normalize();

        try {
            Path parent = absolutePath.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
        } catch (IOException e) {
            throw new IllegalStateException(
                    "Impossible de créer le dossier de la base SQLite", e);
        }

        this.jdbcUrl = "jdbc:sqlite:" + absolutePath;
    }

    /**
     * Ouvre une connexion configurée.
     * Le mode WAL est initialisé séparément par initialize().
     */
    public Connection getConnection() throws SQLException {
        Connection connection = DriverManager.getConnection(jdbcUrl);

        try {
            try (Statement statement = connection.createStatement()) {
                statement.execute("PRAGMA busy_timeout = 5000");
                statement.execute("PRAGMA foreign_keys = ON");
            }
            return connection;
        } catch (SQLException e) {
            try {
                connection.close();
            } catch (SQLException closeError) {
                e.addSuppressed(closeError);
            }
            throw e;
        }
    }

    /**
     * Initialise le schéma et active WAL.
     * À appeler au démarrage avant d'utiliser les repositories.
     */
    public void initialize() throws SQLException {
        try (Connection connection = getConnection()) {

            try (Statement statement = connection.createStatement()) {
                statement.execute("PRAGMA journal_mode = WAL");
            }

            String schema = readSchema();

            // Le schéma contient plusieurs instructions SQL.
            // On les exécute dans une transaction.
            boolean originalAutoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);

            try {
                for (String sql : schema.split(";")) {
                    String command = sql.strip();
                    if (!command.isEmpty()) {
                        try (Statement statement = connection.createStatement()) {
                            statement.execute(command);
                        }
                    }
                }

                connection.commit();
            } catch (SQLException e) {
                try {
                    connection.rollback();
                } catch (SQLException rollbackError) {
                    e.addSuppressed(rollbackError);
                }
                throw e;
            } finally {
                connection.setAutoCommit(originalAutoCommit);
            }
        }
    }

    /**
     * Lit schema.sql depuis les ressources Maven.
     */
    private String readSchema() {
        try (InputStream input = Database.class
                .getResourceAsStream("/schema.sql")) {

            if (input == null) {
                throw new IllegalStateException(
                        "Ressource schema.sql introuvable");
            }

            return new String(
                    input.readAllBytes(),
                    StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(
                    "Impossible de lire schema.sql", e);
        }
    }
}
