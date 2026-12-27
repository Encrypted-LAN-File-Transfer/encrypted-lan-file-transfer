package com.encryptedlan.transfer;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Objects;

public final class IncomingTransfer implements AutoCloseable {

    private final Transfer transfer;
    private final IncomingFileWriter writer;
    private long nextChunkIndex;

    public IncomingTransfer(Transfer transfer, Path destinationFolder)
            throws IOException {
        this.transfer = Objects.requireNonNull(transfer, "transfer");

        requireAwaitingAcceptance();

        IncomingFileWriter staged;
        try {
            staged = new IncomingFileWriter(
                    destinationFolder, transfer.getFileName(), transfer.getTotalBytes());
        } catch (IOException | SecurityException failure) {
            synchronized (transfer) {
                if (isAwaitingAcceptance()) {
                    transfer.moveTo(TransferStatus.FAILED);
                }
            }
            throw failure;
        }

        try {
            synchronized (transfer) {
                requireAwaitingAcceptance();
                transfer.moveTo(TransferStatus.IN_PROGRESS);
            }
        } catch (RuntimeException failure) {
            try {
                staged.close();
            } catch (IOException | SecurityException cleanupError) {
                failure.addSuppressed(cleanupError);
            }
            throw failure;
        }
        writer = staged;
    }

    public synchronized void receiveChunk(int chunkIndex, byte[] chunk)
            throws IOException {
        requireInProgress();
        Objects.requireNonNull(chunk, "chunk");

        try {
            if (chunkIndex != nextChunkIndex) {
                throw new IOException(
                        "Expected chunk " + nextChunkIndex + " but received " + chunkIndex);
            }
            if (chunk.length == 0) {
                throw new IOException("Received an empty chunk");
            }

            writer.write(chunk);
            transfer.addBytes(chunk.length);
            nextChunkIndex++;
        } catch (IOException e) {
            fail(e);
            throw e;
        }
    }

    public synchronized Path finish() throws IOException {
        requireInProgress();

        Path receivedFile;
        try {
            receivedFile = writer.finish();
        } catch (IOException e) {
            fail(e);
            throw e;
        }

        transfer.moveTo(TransferStatus.COMPLETED);
        return receivedFile;
    }

    public synchronized void cancel() throws IOException {
        requireInProgress();
        transfer.moveTo(TransferStatus.CANCELLED);
        writer.close();
    }

    @Override
    public synchronized void close() throws IOException {
        if (transfer.getStatus() == TransferStatus.IN_PROGRESS) {
            transfer.moveTo(TransferStatus.FAILED);
        }
        writer.close();
    }

    private boolean isAwaitingAcceptance() {
        Transfer.Snapshot snapshot = transfer.snapshot();
        return transfer.getDirection() == Direction.RECEIVE
                && snapshot.status() == TransferStatus.AWAITING_ACCEPT
                && snapshot.bytesDone() == 0;
    }

    private void requireAwaitingAcceptance() {
        if (!isAwaitingAcceptance()) {
            throw new IllegalArgumentException("Expected a new incoming transfer awaiting acceptance");
        }
    }

    private void requireInProgress() {
        if (transfer.getStatus() != TransferStatus.IN_PROGRESS) {
            throw new IllegalStateException("Incoming transfer is not in progress");
        }
    }

    private void fail(IOException failure) {
        transfer.moveTo(TransferStatus.FAILED);
        try {
            writer.close();
        } catch (IOException cleanupError) {
            failure.addSuppressed(cleanupError);
        }
    }
}
