
package com.encryptedlan.persistence;

import com.encryptedlan.contact.Contact;

import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.sql.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class ContactRepository {

    private final Database database;

    public ContactRepository(Database database) {
        this.database = java.util.Objects.requireNonNull(database);
    }

    public Contact save(Contact contact) throws SQLException {
        String sql = """
            INSERT INTO contacts
                (alias, public_key, fingerprint, host, port)
            VALUES (?, ?, ?, ?, ?)
            """;

        try (Connection conn = database.getConnection();
             PreparedStatement stmt = conn.prepareStatement(
                 sql, Statement.RETURN_GENERATED_KEYS)) {

            stmt.setString(1, contact.alias());
            stmt.setBytes(2, contact.publicKey().getEncoded());
            stmt.setString(3, contact.fingerprint());
            stmt.setString(4, contact.host());
            stmt.setInt(5, contact.port());

            stmt.executeUpdate();

            try (ResultSet keys = stmt.getGeneratedKeys()) {
                if (keys.next()) {
                    return new Contact(
                        keys.getLong(1),
                        contact.alias(),
                        contact.publicKey(),
                        contact.fingerprint(),
                        contact.host(),
                        contact.port()
                    );
                }
            }

            throw new SQLException(
                "Unable to retrieve generated contact ID"
            );
        }
    }

    public Optional<Contact> findById(long id) throws SQLException {
        String sql = "SELECT * FROM contacts WHERE id = ?";

        try (Connection conn = database.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {

            stmt.setLong(1, id);

            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next()
                    ? Optional.of(mapContact(rs))
                    : Optional.empty();
            }
        }
    }

public Optional<Contact> findByFingerprint(String fingerprint)
        throws SQLException {

    String sql = """
        SELECT *
        FROM contacts
        WHERE fingerprint = ?
        """;

    try (Connection conn = database.getConnection();
         PreparedStatement stmt = conn.prepareStatement(sql)) {

        stmt.setString(1, fingerprint);

        try (ResultSet rs = stmt.executeQuery()) {
            return rs.next()
                ? Optional.of(mapContact(rs))
                : Optional.empty();
        }
    }
}

    public List<Contact> findAll() throws SQLException {
        String sql = "SELECT * FROM contacts ORDER BY id";

        List<Contact> contacts = new ArrayList<>();

        try (Connection conn = database.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql);
             ResultSet rs = stmt.executeQuery()) {

            while (rs.next()) {
                contacts.add(mapContact(rs));
            }
        }

        return contacts;
    }

    public boolean update(Contact contact) throws SQLException {
        String sql = """
            UPDATE contacts
            SET alias = ?, host = ?, port = ?
            WHERE id = ?
            """;

        try (Connection conn = database.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {

            stmt.setString(1, contact.alias());
            stmt.setString(2, contact.host());
            stmt.setInt(3, contact.port());
            stmt.setLong(4, contact.id());

            return stmt.executeUpdate() > 0;
        }
    }

    public boolean deleteById(long id) throws SQLException {
        String sql = "DELETE FROM contacts WHERE id = ?";

        try (Connection conn = database.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {

            stmt.setLong(1, id);
            return stmt.executeUpdate() > 0;
        }
    }

    private Contact mapContact(ResultSet rs) throws SQLException {
        try {
            byte[] encoded = rs.getBytes("public_key");

            PublicKey publicKey = KeyFactory
                .getInstance("RSA")
                .generatePublic(new X509EncodedKeySpec(encoded));

            return new Contact(
                rs.getLong("id"),
                rs.getString("alias"),
                publicKey,
                rs.getString("fingerprint"),
                rs.getString("host"),
                rs.getInt("port")
            );

        } catch (java.security.GeneralSecurityException e) {
            throw new SQLException(
                "Unable to reconstruct RSA public key", e
            );
        }
    }
}
