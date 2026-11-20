package com.encryptedlan.transfer;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

public final class IncomingFileWriter implements AutoCloseable {

    private final Path directory;
    private final String fileName;
    private final long expectedSize;
    private final Path temporaryFile;
    private final OutputStream output;

    private long bytesWritten;
    private boolean closed;

    public IncomingFileWriter(Path directory, String remoteFileName,
                              long expectedSize) throws IOException {
        if (expectedSize < 0) {
            throw new IllegalArgumentException("Expected size must be non-negative");
        }

        this.fileName = SafeFileName.validate(remoteFileName);
        this.directory = directory.toRealPath();
        this.expectedSize = expectedSize;
        this.temporaryFile = Files.createTempFile(this.directory, ".incoming-", ".part");

        try {
            this.output = Files.newOutputStream(temporaryFile);
        } catch (IOException | RuntimeException e) {
            try {
                Files.deleteIfExists(temporaryFile);
            } catch (IOException cleanupError) {
                e.addSuppressed(cleanupError);
            }
            throw e;
        }
    }

    public void write(byte[] chunk) throws IOException {
        ensureOpen();
        Objects.requireNonNull(chunk, "chunk");

        if (chunk.length > expectedSize - bytesWritten) {
            throw new IOException("Received data exceeds the declared file size");
        }

        try {
            output.write(chunk);
            bytesWritten += chunk.length;
        } catch (IOException e) {
            try {
                close();
            } catch (IOException cleanupError) {
                e.addSuppressed(cleanupError);
            }
            throw e;
        }
    }

    public Path finish() throws IOException {
        ensureOpen();
        if (bytesWritten != expectedSize) {
            throw new IOException("Received file is incomplete");
        }

        Path destination = SafeFileName.resolveInside(directory, fileName);
        closed = true;
        output.close();
        Files.createLink(destination, temporaryFile);
        return destination;
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("Incoming file writer is closed");
        }
    }

    @Override
    public void close() throws IOException {
        try {
            if (!closed) {
                closed = true;
                output.close();
            }
        } finally {
            Files.deleteIfExists(temporaryFile);
        }
    }
}