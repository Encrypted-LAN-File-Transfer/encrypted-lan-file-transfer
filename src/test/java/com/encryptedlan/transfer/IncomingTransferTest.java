package com.encryptedlan.transfer;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.Test;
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
}