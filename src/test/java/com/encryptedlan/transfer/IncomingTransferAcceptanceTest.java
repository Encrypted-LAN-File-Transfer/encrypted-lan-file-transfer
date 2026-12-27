package com.encryptedlan.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class IncomingTransferAcceptanceTest {

    @TempDir
    Path directory;

    @Test
    void capturedStateStaysStableAfterProgressAndCompletion() throws IOException {
        Transfer offer = awaitingAcceptance(() -> { });
        var waiting = offer.snapshot();
        try (var receive = new IncomingTransfer(offer, directory)) {
            receive.receiveChunk(0, new byte[] {42});
            var inProgress = offer.snapshot();
            receive.finish();
            var completed = offer.snapshot();

            assertEquals(TransferStatus.AWAITING_ACCEPT, waiting.status());
            assertEquals(0, waiting.bytesDone());
            assertNull(waiting.completedAt());
            assertEquals(TransferStatus.IN_PROGRESS, inProgress.status());
            assertEquals(1, inProgress.bytesDone());
            assertNull(inProgress.completedAt());
            assertEquals(TransferStatus.COMPLETED, completed.status());
            assertEquals(1, completed.bytesDone());
            assertNotNull(completed.completedAt());
            assertEquals(offer.getCompletedAt(), completed.completedAt());
        }
    }

    @Test
    void releasesTheLosingWriterWhenTwoCallersAcceptTheSameOffer() throws Exception {
        var staging = new CyclicBarrier(2);
        Transfer offer = awaitingAcceptance(() -> {
            try {
                staging.await(5, TimeUnit.SECONDS);
            } catch (Exception failure) {
                throw new AssertionError("Both attempts should reach staging", failure);
            }
        });

        try (var executor = Executors.newFixedThreadPool(2)) {
            Future<IncomingTransfer> first = executor.submit(() -> new IncomingTransfer(offer, directory));
            Future<IncomingTransfer> second = executor.submit(() -> new IncomingTransfer(offer, directory));
            IncomingTransfer winner = null;
            Throwable rejection = null;
            for (var attempt : List.of(first, second)) {
                try {
                    winner = attempt.get(10, TimeUnit.SECONDS);
                } catch (ExecutionException failure) {
                    rejection = failure.getCause();
                }
            }
            assertNotNull(winner);
            try (var accepted = winner) {
                assertEquals(1, fileCount());
                assertInstanceOf(IllegalArgumentException.class, rejection);
                assertEquals(TransferStatus.IN_PROGRESS, offer.getStatus());
            }
        }
        assertEquals(0, fileCount());
    }

    @Test
    void earlierStagingFailureCannotFailTheReceiverThatAlreadyWon() throws Exception {
        var stagingReached = new CountDownLatch(1);
        var continueStaging = new CountDownLatch(1);
        Transfer offer = gatedOffer(stagingReached, continueStaging);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var failing = executor.submit(
                    () -> new IncomingTransfer(offer, directory.resolve("missing")));
            try {
                assertTrue(stagingReached.await(5, TimeUnit.SECONDS));
                try (var accepted = new IncomingTransfer(offer, directory)) {
                    continueStaging.countDown();
                    assertInstanceOf(IOException.class, assertThrows(ExecutionException.class,
                            () -> failing.get(10, TimeUnit.SECONDS)).getCause());
                    assertEquals(TransferStatus.IN_PROGRESS, offer.getStatus());
                    accepted.receiveChunk(0, new byte[] {42});
                    assertEquals(1, Files.size(accepted.finish()));
                    assertEquals(TransferStatus.COMPLETED, offer.getStatus());
                }
            } finally {
                continueStaging.countDown();
            }
        }
        assertEquals(1, fileCount());
    }

    @Test
    void cancellationDuringStagingRemovesTheTemporaryFile() throws Exception {
        var stagingReached = new CountDownLatch(1);
        var continueStaging = new CountDownLatch(1);
        Transfer offer = gatedOffer(stagingReached, continueStaging);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var accepting = executor.submit(() -> new IncomingTransfer(offer, directory));
            try {
                assertTrue(stagingReached.await(5, TimeUnit.SECONDS));
                offer.moveTo(TransferStatus.CANCELLED);
            } finally {
                continueStaging.countDown();
            }
            var rejection = assertThrows(ExecutionException.class, () -> accepting.get(10, TimeUnit.SECONDS));
            assertEquals(0, fileCount());
            assertInstanceOf(IllegalArgumentException.class, rejection.getCause());
            assertEquals(TransferStatus.CANCELLED, offer.getStatus());
        }
    }

    private Transfer gatedOffer(CountDownLatch stagingReached, CountDownLatch continueStaging) {
        var firstAttempt = new AtomicBoolean(true);
        return awaitingAcceptance(() -> {
            if (firstAttempt.getAndSet(false)) {
                stagingReached.countDown();
                try {
                    assertTrue(continueStaging.await(5, TimeUnit.SECONDS));
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError("Interrupted while waiting to open the writer", failure);
                }
            }
        });
    }

    private static Transfer awaitingAcceptance(Runnable beforeStaging) {
        Transfer transfer = new Transfer("received.bin", Direction.RECEIVE, 1) {
            @Override
            public String getFileName() {
                beforeStaging.run();
                return super.getFileName();
            }
        };
        transfer.moveTo(TransferStatus.AWAITING_ACCEPT);
        return transfer;
    }

    private long fileCount() throws IOException {
        try (var files = Files.list(directory)) {
            return files.count();
        }
    }
}
