package com.encryptedlan.persistence;

import com.encryptedlan.transfer.Direction;
import com.encryptedlan.transfer.TransferStatus;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Provides SQLite persistence operations for transfer history.
 */
public final class TransferRecordRepository {

    private final Database database;

    public TransferRecordRepository(Database database) {
        this.database = Objects.requireNonNull(
                database, "database");
    }

    /**
     * Inserts a new transfer record and returns it
     * with its generated database identifier.
     */
    public TransferRecord insert(TransferRecord record)
            throws SQLException {

        Objects.requireNonNull(record, "record");

        if (record.id() != null) {
            throw new IllegalArgumentException(
                    "A new transfer record must not have an ID");
        }

        String sql = """
                INSERT INTO transfer_records (
                    transfer_id,
                    contact_id,
                    file_name,
                    file_size,
                    bytes_done,
                    direction,
                    status,
                    started_at,
                    completed_at
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;

        try (Connection conn = database.getConnection();
             PreparedStatement stmt = conn.prepareStatement(
                     sql, Statement.RETURN_GENERATED_KEYS)) {

            stmt.setString(
                    1, record.transferId().toString());

            if (record.contactId() == null) {
                stmt.setNull(2, Types.INTEGER);
            } else {
                stmt.setLong(2, record.contactId());
            }

            stmt.setString(3, record.fileName());
            stmt.setLong(4, record.fileSize());
            stmt.setLong(5, record.bytesDone());
            stmt.setString(6, record.direction().name());
            stmt.setString(7, record.status().name());

            stmt.setString(
                    8, record.startedAt().toString());

            if (record.completedAt() == null) {
                stmt.setNull(9, Types.VARCHAR);
            } else {
                stmt.setString(
                        9, record.completedAt().toString());
            }

            stmt.executeUpdate();

            try (ResultSet keys = stmt.getGeneratedKeys()) {

                if (keys.next()) {
                    return new TransferRecord(
                            keys.getLong(1),
                            record.transferId(),
                            record.contactId(),
                            record.fileName(),
                            record.fileSize(),
                            record.bytesDone(),
                            record.direction(),
                            record.status(),
                            record.startedAt(),
                            record.completedAt()
                    );
                }
            }

            throw new SQLException(
                    "Unable to retrieve generated transfer record ID");
        }
    }

    /**
     * Returns all transfer records, ordered from
     * newest to oldest by their creation timestamp.
     */
    public List<TransferRecord> findAll()
            throws SQLException {

        String sql = """
                SELECT
                    id,
                    transfer_id,
                    contact_id,
                    file_name,
                    file_size,
                    bytes_done,
                    direction,
                    status,
                    started_at,
                    completed_at
                FROM transfer_records
                """;

        List<TransferRecord> records = new ArrayList<>();

        try (Connection conn = database.getConnection();
             PreparedStatement stmt =
                     conn.prepareStatement(sql);
             ResultSet rs = stmt.executeQuery()) {

            while (rs.next()) {
                records.add(mapRecord(rs));
            }
        }

        records.sort(
                Comparator.comparing(
                        TransferRecord::startedAt)
                        .reversed()
                        .thenComparing(
                                TransferRecord::id,
                                Comparator.reverseOrder())
        );

        return records;
    }

    /**
     * Converts a SQLite row into a TransferRecord.
     */
    private TransferRecord mapRecord(ResultSet rs)
            throws SQLException {

        long contactIdValue = rs.getLong("contact_id");

        Long contactId = rs.wasNull()
                ? null
                : contactIdValue;

        String completedAtValue =
                rs.getString("completed_at");

        try {
            return new TransferRecord(
                    rs.getLong("id"),
                    UUID.fromString(
                            rs.getString("transfer_id")),
                    contactId,
                    rs.getString("file_name"),
                    rs.getLong("file_size"),
                    rs.getLong("bytes_done"),
                    Direction.valueOf(
                            rs.getString("direction")),
                    TransferStatus.valueOf(
                            rs.getString("status")),
                    Instant.parse(
                            rs.getString("started_at")),
                    completedAtValue == null
                            ? null
                            : Instant.parse(completedAtValue)
            );

        } catch (RuntimeException e) {
            throw new SQLException(
                    "Unable to reconstruct transfer record", e);
        }
    }
}