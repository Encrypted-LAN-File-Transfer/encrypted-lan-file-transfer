package com.encryptedlan.transfer;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/** Metadata and thread-safe byte progress for a single file transfer. */
public class Transfer {

    private final UUID id;
    private final String fileName;
    private final Direction direction;
    private final long totalBytes;
    private final Long contactId;
    private final AtomicLong bytesDone = new AtomicLong(0);

    private volatile TransferStatus status = TransferStatus.PENDING;
    private volatile Instant startedAt;

    /** Keeps the existing public constructor for compatibility. */
    public Transfer(String fileName, Direction direction, long totalBytes) {
        this(UUID.randomUUID(), fileName, direction, totalBytes, null);
    }

    /** Outgoing transfer optionally associated with a stored contact. */
    public Transfer(String fileName, Direction direction, long totalBytes, Long contactId) {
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
    }

    /** Preserves the transfer ID provided by the remote peer. */
    public static Transfer incoming(UUID id, String fileName, long totalBytes) {
        return incoming(id, fileName, totalBytes, null);
    }

    public static Transfer incoming(UUID id, String fileName, long totalBytes, Long contactId) {
        return new Transfer(id, fileName, Direction.RECEIVE, totalBytes, contactId);
    }

    public UUID getId() { return id; }
    public String getFileName() { return fileName; }
    public Direction getDirection() { return direction; }
    public long getTotalBytes() { return totalBytes; }
    public Long getContactId() { return contactId; }
    public Instant getStartedAt() { return startedAt; }
    public TransferStatus getStatus() { return status; }
    public long getBytesDone() { return bytesDone.get(); }

    public synchronized void moveTo(TransferStatus next) {
        if (next == null || !status.canMoveTo(next)) {
            throw new IllegalStateException("Invalid transition: " + status + " -> " + next);
        }
        if (next == TransferStatus.IN_PROGRESS && startedAt == null) {
            startedAt = Instant.now();
        }
        status = next;
    }

    /** Atomically rejects increments that would exceed totalBytes. */
    public void addBytes(long bytes) {
        if (bytes <= 0) {
            throw new IllegalArgumentException("Bytes must be positive");
        }
        while (true) {
            long current = bytesDone.get();
            if (bytes > totalBytes - current) {
                throw new IllegalStateException("Transferred bytes exceed file size");
            }
            if (bytesDone.compareAndSet(current, current + bytes)) {
                return;
            }
        }
    }
}
