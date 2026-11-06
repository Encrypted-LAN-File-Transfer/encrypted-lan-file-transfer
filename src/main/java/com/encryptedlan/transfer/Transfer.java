
package com.encryptedlan.transfer;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

public class Transfer {

    private final UUID id;
    private final String fileName;
    private final Direction direction;
    private final long totalBytes;

    private volatile TransferStatus status;
    private final AtomicLong bytesDone;

    public Transfer(String fileName, Direction direction,
                    long totalBytes) {

        this.id = UUID.randomUUID();
        this.fileName = fileName;
        this.direction = direction;
        this.totalBytes = totalBytes;

        this.status = TransferStatus.PENDING;
        this.bytesDone = new AtomicLong(0);
    }

    public UUID getId() {
        return id;
    }

    public String getFileName() {
        return fileName;
    }

    public Direction getDirection() {
        return direction;
    }

    public long getTotalBytes() {
        return totalBytes;
    }

    public TransferStatus getStatus() {
        return status;
    }

    public long getBytesDone() {
        return bytesDone.get();
    }

    public synchronized void moveTo(TransferStatus next) {
        if (next == null || !status.canMoveTo(next)) {
            throw new IllegalStateException(
                    "Invalid transition: " + status + " -> " + next
            );
        }

        this.status = next;
    }

    public void addBytes(long bytes) {
        if (bytes <= 0) {
            throw new IllegalArgumentException(
                    "Bytes must be positive"
            );
        }

        long updated = bytesDone.addAndGet(bytes);

        if (updated > totalBytes) {
            bytesDone.addAndGet(-bytes);
            throw new IllegalStateException(
                    "Transferred bytes exceed file size"
            );
        }
    }
}
