package com.encryptedlan.transfer;

import static org.junit.jupiter.api.Assertions.*;

import com.sun.nio.file.ExtendedOpenOption;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

class IncomingTransferTest {

    @TempDir
    Path directory;

    @Test
    void receivesTwoChunksAndCompletes() throws IOException {
        Transfer transfer = Transfer.incoming(UUID.randomUUID(), "exemple.txt", 3);
        transfer.moveTo(TransferStatus.AWAITING_ACCEPT);
        Path receivedFile;

        try (IncomingTransfer incoming = new IncomingTransfer(transfer, directory)) {
            assertEquals(TransferStatus.IN_PROGRESS, transfer.getStatus());

            incoming.receiveChunk(0, new byte[] {65});
            assertEquals(1, transfer.getBytesDone());

            incoming.receiveChunk(1, new byte[] {66, 67});
            receivedFile = incoming.finish();

            assertEquals(TransferStatus.COMPLETED, transfer.getStatus());
            assertEquals(3, transfer.getBytesDone());
        }

        assertArrayEquals(new byte[] {65, 66, 67}, Files.readAllBytes(receivedFile));
    }

    @Test
    void marksTransferFailedAndCleansUpOnInterruption() throws IOException {
        Transfer transfer = Transfer.incoming(UUID.randomUUID(), "exemple.txt", 3);
        transfer.moveTo(TransferStatus.AWAITING_ACCEPT);

        try (IncomingTransfer incoming = new IncomingTransfer(transfer, directory)) {
            incoming.receiveChunk(0, new byte[] {65});
        }

        assertEquals(TransferStatus.FAILED, transfer.getStatus());
        try (var files = Files.list(directory)) {
            assertEquals(0, files.count());
        }
    }

    @Test
    void rejectsDuplicateChunkBeforeWritingIt() throws IOException {
        Transfer transfer = Transfer.incoming(UUID.randomUUID(), "exemple.txt", 3);
        transfer.moveTo(TransferStatus.AWAITING_ACCEPT);

        try (IncomingTransfer incoming = new IncomingTransfer(transfer, directory)) {
            incoming.receiveChunk(0, new byte[] {65});

            assertThrows(IOException.class,
                    () -> incoming.receiveChunk(0, new byte[] {66}));

            assertEquals(TransferStatus.FAILED, transfer.getStatus());
            assertEquals(1, transfer.getBytesDone());
        }

        try (var files = Files.list(directory)) {
            assertEquals(0, files.count());
        }
    }

    @Test
    void publishesEmptyFileWithoutReceivingAnyChunks() throws IOException {
        Transfer transfer = Transfer.incoming(UUID.randomUUID(), "empty.txt", 0);
        transfer.moveTo(TransferStatus.AWAITING_ACCEPT);

        try (var incoming = new IncomingTransfer(transfer, directory)) {
            Path received = incoming.finish();

            assertEquals(0, Files.size(received));
            assertEquals(TransferStatus.COMPLETED, transfer.getStatus());
            assertNotNull(transfer.getCompletedAt());
            try (var files = Files.list(directory)) {
                assertEquals(List.of(received), files.toList());
            }
        }
    }

    @Test
    void failsAndCleansUpWhenNoAlternativeNameFits() throws IOException {
        String fileName = "a." + "b".repeat(SafeFileName.MAX_NAME_BYTES - 2);
        Path existing = directory.resolve(fileName);
        Files.writeString(existing, "existing content");
        Transfer transfer = Transfer.incoming(UUID.randomUUID(), fileName, 1);
        transfer.moveTo(TransferStatus.AWAITING_ACCEPT);

        try (var incoming = new IncomingTransfer(transfer, directory)) {
            incoming.receiveChunk(0, new byte[] {65});

            assertThrows(IOException.class, incoming::finish);
            assertEquals(TransferStatus.FAILED, transfer.getStatus());
            assertNotNull(transfer.getCompletedAt());
            assertEquals("existing content", Files.readString(existing));
            try (var files = Files.list(directory)) {
                assertEquals(1, files.count());
            }
        }
    }

    @Test
    void failsAndCleansUpWhenDestinationDoesNotSupportHardLinks() throws IOException {
        Path archive = directory.resolve("destination.zip");
        Transfer transfer = Transfer.incoming(UUID.randomUUID(), "received.txt", 1);
        transfer.moveTo(TransferStatus.AWAITING_ACCEPT);

        try (var zip = FileSystems.newFileSystem(archive, Map.of("create", "true"));
             var incoming = new IncomingTransfer(transfer, zip.getPath("/"))) {
            incoming.receiveChunk(0, new byte[] {65});

            IOException failure = assertThrows(IOException.class, incoming::finish);
            assertInstanceOf(UnsupportedOperationException.class, failure.getCause());
            assertEquals(TransferStatus.FAILED, transfer.getStatus());
            try (var files = Files.list(zip.getPath("/"))) {
                assertEquals(0, files.count());
            }
        }
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void keepsPublishSuccessfulWhenTemporaryLinkCleanupAndLoggingFail() throws IOException {
        byte[] content = {65};
        Transfer transfer = Transfer.incoming(UUID.randomUUID(), "received.txt", content.length);
        transfer.moveTo(TransferStatus.AWAITING_ACCEPT);
        var loggingAttempted = new AtomicBoolean();
        Logger logger = Logger.getLogger(IncomingFileWriter.class.getName());
        Handler brokenHandler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                loggingAttempted.set(true);
                throw new IllegalStateException("Injected logging failure");
            }

            @Override
            public void flush() { }

            @Override
            public void close() { }
        };
        logger.addHandler(brokenHandler);

        Path temporary;
        Path received;
        try (var incoming = new IncomingTransfer(transfer, directory)) {
            incoming.receiveChunk(0, content);
            try (var files = Files.list(directory)) {
                temporary = files.findFirst().orElseThrow();
            }
            try (var openFile = FileChannel.open(temporary, StandardOpenOption.READ,
                    ExtendedOpenOption.NOSHARE_DELETE)) {
                received = incoming.finish();

                assertTrue(loggingAttempted.get());
                assertEquals(TransferStatus.COMPLETED, transfer.getStatus());
                assertArrayEquals(content, Files.readAllBytes(received));
                assertTrue(Files.exists(temporary));
            }
        } finally {
            logger.removeHandler(brokenHandler);
        }
        assertFalse(Files.exists(temporary));
        assertEquals(TransferStatus.COMPLETED, transfer.getStatus());
        assertArrayEquals(content, Files.readAllBytes(received));
    }
}
