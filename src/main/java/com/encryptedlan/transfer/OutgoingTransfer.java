package com.encryptedlan.transfer;

import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Objects;
import java.util.Optional;

/**
 * Reads a local file as ordered plaintext chunks and tracks its outgoing transfer.
 *
 * <p>This class does no encryption and no network I/O. The caller encrypts and sends each
 * chunk, then calls {@link #chunkSent(int)}. No lock is held while the caller sends, so
 * a slow connection does not block {@link #cancel()}.</p>
 */
public final class OutgoingTransfer implements AutoCloseable {

    /** Plaintext bytes in every chunk except the last one, as agreed by M2 and M7. */
    public static final int CHUNK_SIZE = 64 * 1024;

    /** A plaintext chunk. The index starts at zero. */
    public record Chunk(int index, byte[] data) {
    }

    private final Transfer transfer;
    private final FileChannel channel;
    private Chunk pending;
    private int nextChunkIndex;
    private boolean endReached;

    public OutgoingTransfer(Path file, Long contactId) throws IOException {
        Objects.requireNonNull(file, "file");
        if (!Files.isRegularFile(file)) {
            throw new IOException("Not a regular file: " + file);
        }

        channel = FileChannel.open(file, StandardOpenOption.READ);
        try {
            transfer = new Transfer(file.getFileName().toString(), Direction.SEND,
                    channel.size(), contactId);
        } catch (IOException | RuntimeException failure) {
            try {
                channel.close();
            } catch (IOException cleanupError) {
                failure.addSuppressed(cleanupError);
            }
            throw failure;
        }
    }

    public Transfer getTransfer() {
        return transfer;
    }

    /** Call once the offer has been sent to the peer. */
    public synchronized void offered() {
        transfer.moveTo(TransferStatus.AWAITING_ACCEPT);
    }

    /** Call when the peer accepts the offer. */
    public synchronized void accepted() {
        transfer.moveTo(TransferStatus.IN_PROGRESS);
    }

    /** Call when the peer rejects the offer. */
    public synchronized void rejected() throws IOException {
        transfer.moveTo(TransferStatus.REJECTED);
        channel.close();
    }

    /**
     * Reads the next chunk, or returns empty when the whole file has been sent.
     *
     * @throws IOException if the file cannot be read or its size changed; the transfer fails
     */
    public synchronized Optional<Chunk> nextChunk() throws IOException {
        requireInProgress();
        if (pending != null) {
            throw new IllegalStateException("Chunk " + pending.index() + " has not been sent yet");
        }

        try {
            long remaining = transfer.getTotalBytes() - transfer.getBytesDone();
            if (remaining == 0) {
                if (channel.size() != transfer.getTotalBytes()) {
                    throw new IOException("The file size changed during the transfer");
                }
                endReached = true;
                return Optional.empty();
            }

            ByteBuffer buffer = ByteBuffer.allocate((int) Math.min(CHUNK_SIZE, remaining));
            while (buffer.hasRemaining()) {
                if (channel.read(buffer) < 0) {
                    throw new EOFException("The file became shorter during the transfer");
                }
            }
            pending = new Chunk(nextChunkIndex, buffer.array());
            return Optional.of(pending);
        } catch (IOException failure) {
            transfer.moveTo(TransferStatus.FAILED);
            try {
                channel.close();
            } catch (IOException cleanupError) {
                failure.addSuppressed(cleanupError);
            }
            throw failure;
        }
    }

    /** Counts the last chunk as sent and allows the next one to be read. */
    public synchronized void chunkSent(int chunkIndex) {
        requireInProgress();
        if (pending == null || pending.index() != chunkIndex) {
            throw new IllegalStateException("Chunk " + chunkIndex + " is not waiting to be sent");
        }
        transfer.addBytes(pending.data().length);
        pending = null;
        nextChunkIndex = Math.incrementExact(nextChunkIndex);
    }

    /** Completes the transfer. Call only after the receiver's final ACK has been verified. */
    public synchronized void confirmed() throws IOException {
        requireInProgress();
        if (!endReached) {
            throw new IllegalStateException("The file has not been fully sent");
        }
        transfer.moveTo(TransferStatus.COMPLETED);
        channel.close();
    }

    public synchronized void cancel() throws IOException {
        transfer.moveTo(TransferStatus.CANCELLED);
        channel.close();
    }

    /** Releases the file. A transfer that is not finished becomes FAILED. */
    @Override
    public synchronized void close() throws IOException {
        if (!transfer.getStatus().isTerminal()) {
            transfer.moveTo(TransferStatus.FAILED);
        }
        channel.close();
    }

    private void requireInProgress() {
        if (transfer.getStatus() != TransferStatus.IN_PROGRESS) {
            throw new IllegalStateException("Outgoing transfer is not in progress");
        }
    }
}
