package com.encryptedlan.transfer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class IncomingTransferTerminationTest {

    @TempDir
    Path directory;

    @Test
    void cancelsAfterPartialProgressAndRejectsLateOperations() throws IOException {
        Transfer transfer = offer(2);
        try (var incoming = new IncomingTransfer(transfer, directory)) {
            incoming.receiveChunk(0, new byte[]{65});
            incoming.cancel();

            assertEquals(TransferStatus.CANCELLED, transfer.getStatus());
            assertEquals(1, transfer.getBytesDone());
            var cancelledAt = transfer.getCompletedAt();
            assertNotNull(cancelledAt);
            assertThrows(IllegalStateException.class, () -> incoming.receiveChunk(1, new byte[]{66}));
            assertThrows(IllegalStateException.class, incoming::finish);
            assertEquals(TransferStatus.CANCELLED, transfer.getStatus());
            assertEquals(cancelledAt, transfer.getCompletedAt());
            assertEmptyDirectory();
        }
    }

    @Test
    void removesTemporaryFileWhenEndArrivesBeforeAllBytes() throws IOException {
        Transfer transfer = offer(2);
        try (var incoming = new IncomingTransfer(transfer, directory)) {
            incoming.receiveChunk(0, new byte[]{65});

            assertThrows(IOException.class, incoming::finish);
            assertEquals(TransferStatus.FAILED, transfer.getStatus());
            assertNotNull(transfer.getCompletedAt());
            assertEquals(1, transfer.getBytesDone());
            assertEmptyDirectory();
        }
    }

    @Test
    void rejectsAChunkThatExceedsTheDeclaredTotal() throws IOException {
        Transfer transfer = offer(2);
        try (var incoming = new IncomingTransfer(transfer, directory)) {
            incoming.receiveChunk(0, new byte[]{65});

            assertThrows(IOException.class, () -> incoming.receiveChunk(1, new byte[]{66, 67}));
            assertEquals(TransferStatus.FAILED, transfer.getStatus());
            assertEquals(1, transfer.getBytesDone());
            assertEmptyDirectory();
        }
    }

    @Test
    void rejectsAChunkBeforeTheExpectedIndexArrives() throws IOException {
        Transfer transfer = offer(2);
        try (var incoming = new IncomingTransfer(transfer, directory)) {
            assertThrows(IOException.class, () -> incoming.receiveChunk(1, new byte[]{66}));

            assertEquals(TransferStatus.FAILED, transfer.getStatus());
            assertEquals(0, transfer.getBytesDone());
            assertNotNull(transfer.getCompletedAt());
            assertEmptyDirectory();
        }
    }

    @Test
    void keepsFinalFileAndStatusConsistentWhenFinishRacesWithCancellation() throws Exception {
        byte[] content = {65};
        Transfer transfer = offer(content.length);
        var ready = new CyclicBarrier(2);
        Path published;
        boolean cancelled;

        try (var incoming = new IncomingTransfer(transfer, directory);
             var executor = Executors.newFixedThreadPool(2)) {
            incoming.receiveChunk(0, content);
            var finish = executor.submit(() -> {
                ready.await(5, TimeUnit.SECONDS);
                try {
                    return incoming.finish();
                } catch (IllegalStateException cancelledFirst) {
                    return null;
                }
            });
            var cancel = executor.submit(() -> {
                ready.await(5, TimeUnit.SECONDS);
                try {
                    incoming.cancel();
                    return true;
                } catch (IllegalStateException completedFirst) {
                    return false;
                }
            });
            published = finish.get(10, TimeUnit.SECONDS);
            cancelled = cancel.get(10, TimeUnit.SECONDS);
        }

        assertNotNull(transfer.getCompletedAt());
        if (published == null) {
            assertTrue(cancelled);
            assertEquals(TransferStatus.CANCELLED, transfer.getStatus());
            assertEmptyDirectory();
        } else {
            assertFalse(cancelled);
            assertEquals(TransferStatus.COMPLETED, transfer.getStatus());
            assertArrayEquals(content, Files.readAllBytes(published));
            try (var files = Files.list(directory)) {
                assertEquals(List.of(published), files.toList());
            }
        }
    }

    private Transfer offer(long size) {
        Transfer transfer = Transfer.incoming(UUID.randomUUID(), "received.txt", size);
        transfer.moveTo(TransferStatus.AWAITING_ACCEPT);
        return transfer;
    }

    private void assertEmptyDirectory() throws IOException {
        try (var files = Files.list(directory)) {
            assertEquals(0, files.count());
        }
    }
}
