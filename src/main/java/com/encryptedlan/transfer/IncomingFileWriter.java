package com.encryptedlan.transfer;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class IncomingFileWriter implements AutoCloseable {

    private static final Logger LOGGER = Logger.getLogger(IncomingFileWriter.class.getName());

    private final Path directory;
    private final String fileName;
    private final long expectedSize;
    private final Path temporaryFile;
    private final OutputStream output;

    private long bytesWritten;
    private boolean closed;
    private boolean temporaryLinkPresent = true;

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

        Path destination;
        try {
            closeOutput();
            destination = publish();
        } catch (IOException failure) {
            try {
                close();
            } catch (IOException | SecurityException cleanupError) {
                failure.addSuppressed(cleanupError);
            }
            throw failure;
        }

        // The final link already exists. Report cleanup errors without losing
        // the successful publication, and let close retry removing the temporary link.
        try {
            removeTemporaryLink();
        } catch (IOException | SecurityException cleanupError) {
            try {
                LOGGER.log(Level.WARNING, "Could not remove the published file's temporary link",
                        cleanupError);
            } catch (RuntimeException ignored) {
                // A logging handler cannot invalidate an already published file.
            }
        }
        return destination;
    }

    private Path publish() throws IOException {
        try {
            Iterator<Path> candidates = SafeFileName.candidatesInside(directory, fileName).iterator();
            while (candidates.hasNext()) {
                Path candidate = candidates.next();
                try {
                    return Files.createLink(candidate, temporaryFile);
                } catch (FileAlreadyExistsException ignored) {
                    // Another file owns this name. Try the next numbered candidate.
                }
            }
        } catch (UnsupportedOperationException | TransferException | SecurityException failure) {
            throw new IOException("Could not publish the received file", failure);
        }
        throw new IOException("No free file name found for: " + fileName);
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("Incoming file writer is closed");
        }
    }

    @Override
    public void close() throws IOException {
        try {
            closeOutput();
        } finally {
            removeTemporaryLink();
        }
    }

    private void removeTemporaryLink() throws IOException {
        if (temporaryLinkPresent) {
            Files.deleteIfExists(temporaryFile);
            temporaryLinkPresent = false;
        }
    }

    private void closeOutput() throws IOException {
        if (!closed) {
            closed = true;
            output.close();
        }
    }
}
