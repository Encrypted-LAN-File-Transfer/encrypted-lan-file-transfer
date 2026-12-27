package com.encryptedlan.transfer;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable snapshot of a transfer at a specific moment.
 */
public record TransferSnapshot(
        UUID id,
        String fileName,
        Direction direction,
        long totalBytes,
        Long contactId,
        Instant startedAt,
        Instant completedAt,
        long bytesDone,
        TransferStatus status) {

    public TransferSnapshot {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(fileName, "fileName");
        Objects.requireNonNull(direction, "direction");
        Objects.requireNonNull(startedAt, "startedAt");
        Objects.requireNonNull(status, "status");

        if (totalBytes < 0) {
            throw new IllegalArgumentException(
                    "totalBytes must not be negative");
        }

        if (bytesDone < 0 || bytesDone > totalBytes) {
            throw new IllegalArgumentException(
                    "Invalid bytesDone value");
        }

        if (contactId != null && contactId <= 0) {
            throw new IllegalArgumentException(
                    "contactId must be positive");
        }
    }
}