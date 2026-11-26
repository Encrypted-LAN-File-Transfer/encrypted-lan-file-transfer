package com.encryptedlan.persistence;

import com.encryptedlan.transfer.Direction;
import com.encryptedlan.transfer.SafeFileName;
import com.encryptedlan.transfer.TransferStatus;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable snapshot of a transfer for persistence.
 *
 * The database identifier may be null before insertion.
 * The contact identifier may be null for an unknown
 * or deleted contact.
 *
 * Timestamp/status consistency rules for completedAt
 * are pending M5/M7 contract validation.
 */
public record TransferRecord(
        Long id,
        UUID transferId,
        Long contactId,
        String fileName,
        long fileSize,
        long bytesDone,
        Direction direction,
        TransferStatus status,
        Instant startedAt,
        Instant completedAt
) {

    public TransferRecord {
        if (id != null && id <= 0) {
            throw new IllegalArgumentException(
                    "id must be positive");
        }

        Objects.requireNonNull(transferId, "transferId");

        if (contactId != null && contactId <= 0) {
            throw new IllegalArgumentException(
                    "contactId must be positive");
        }

        fileName = SafeFileName.validate(fileName);

        if (fileSize < 0) {
            throw new IllegalArgumentException(
                    "fileSize must not be negative");
        }

        if (bytesDone < 0 || bytesDone > fileSize) {
            throw new IllegalArgumentException(
                    "bytesDone must be between 0 and fileSize");
        }

        Objects.requireNonNull(direction, "direction");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(startedAt, "startedAt");

        if (status == TransferStatus.COMPLETED
                && bytesDone != fileSize) {
            throw new IllegalArgumentException(
                    "A completed transfer must contain all bytes");
        }
    }
}