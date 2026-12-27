
package com.encryptedlan.transfer;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public class Transfer {

    private final UUID id;
    private final String fileName;
    private final Direction direction;
    private final long totalBytes;
    private final Long contactId;
    private final Instant startedAt;

    private volatile long bytesDone;
    private volatile TransferStatus status = TransferStatus.PENDING;
    private volatile Instant completedAt;

    public Transfer(String fileName, Direction direction, long totalBytes) {
        this(UUID.randomUUID(), fileName, direction, totalBytes, null);
    }

    public Transfer(String fileName, Direction direction, long totalBytes,
                    Long contactId) {
        this(UUID.randomUUID(), fileName, direction, totalBytes, contactId);
    }

    private Transfer(UUID id, String fileName, Direction direction,
                     long totalBytes, Long contactId) {
        this.id = Objects.requireNonNull(id, "id");
        this.fileName = SafeFileName.validate(fileName);
        this.direction = Objects.requireNonNull(direction, "direction");

        if (totalBytes < 0) {
            throw new IllegalArgumentException("totalBytes must not be negative");
        }
        if (contactId != null && contactId <= 0) {
            throw new IllegalArgumentException("contactId must be positive");
        }

        this.totalBytes = totalBytes;
        this.contactId = contactId;
        this.startedAt = Instant.now();
    }

    public static Transfer incoming(UUID id, String fileName, long totalBytes) {
        return incoming(id, fileName, totalBytes, null);
    }

    public static Transfer incoming(UUID id, String fileName, long totalBytes,
                                    Long contactId) {
        return new Transfer(id, fileName, Direction.RECEIVE, totalBytes, contactId);
    }

    public UUID getId() { return id; }
    public String getFileName() { return fileName; }
    public Direction getDirection() { return direction; }
    public long getTotalBytes() { return totalBytes; }
    public Long getContactId() { return contactId; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getCompletedAt() { return completedAt; }
    public TransferStatus getStatus() { return status; }
    public long getBytesDone() { return bytesDone; }

    synchronized Snapshot snapshot() {
        return new Snapshot(status, bytesDone, completedAt);
    }

    record Snapshot(TransferStatus status, long bytesDone, Instant completedAt) {
    }

    public synchronized void moveTo(TransferStatus next) {
        if (next == null || !status.canMoveTo(next)) {
            throw new IllegalStateException(
                    "Invalid transition: " + status + " -> " + next);
        }

        if (next == TransferStatus.COMPLETED && bytesDone != totalBytes) {
            throw new IllegalStateException(
                    "Cannot complete a transfer with missing bytes");
        }

        if (next.isTerminal()) {
            completedAt = Instant.now();
        }

        status = next;
    }

    public synchronized void addBytes(long bytes) {
        if (bytes <= 0) {
            throw new IllegalArgumentException("Bytes must be positive");
        }
        if (status.isTerminal()) {
            throw new IllegalStateException("Cannot update a finished transfer");
        }
        if (bytes > totalBytes - bytesDone) {
            throw new IllegalStateException("Transferred bytes exceed file size");
        }

        bytesDone += bytes;
    }
}
