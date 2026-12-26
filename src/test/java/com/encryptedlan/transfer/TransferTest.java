
package com.encryptedlan.transfer;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class TransferTest {

    // =========================================================
    // State transitions
    // =========================================================

    @Test
    void shouldAllowValidTransition() {
        Transfer transfer = new Transfer(
                "rapport.pdf", Direction.SEND, 5000);

        transfer.moveTo(TransferStatus.AWAITING_ACCEPT);

        assertEquals(
                TransferStatus.AWAITING_ACCEPT,
                transfer.getStatus()
        );
    }

    @Test
    void shouldRejectInvalidTransition() {
        Transfer transfer = new Transfer(
                "rapport.pdf", Direction.SEND, 5000);

        Instant started = transfer.getStartedAt();

        assertThrows(
                IllegalStateException.class,
                () -> transfer.moveTo(TransferStatus.COMPLETED)
        );

        assertEquals(TransferStatus.PENDING, transfer.getStatus());
        assertEquals(started, transfer.getStartedAt());
        assertNull(transfer.getCompletedAt());
    }

    // =========================================================
    // Transfer creation and metadata
    // =========================================================

    @Test
    void outgoingTransferHasGeneratedIdAndInitialState() {
        Instant before = Instant.now();

        Transfer transfer = new Transfer(
                "rapport.pdf", Direction.SEND, 100);

        Instant after = Instant.now();

        assertNotNull(transfer.getId());
        assertEquals(TransferStatus.PENDING, transfer.getStatus());
        assertEquals(0, transfer.getBytesDone());
        assertNull(transfer.getContactId());

        assertNotNull(transfer.getStartedAt());
        assertFalse(transfer.getStartedAt().isBefore(before));
        assertFalse(transfer.getStartedAt().isAfter(after));
        assertNull(transfer.getCompletedAt());
    }

    @Test
    void incomingTransferKeepsRemoteId() {
        UUID remoteId = UUID.randomUUID();

        Instant before = Instant.now();

        Transfer transfer = Transfer.incoming(
                remoteId, "photo.jpg", 123, 42L);

        Instant after = Instant.now();

        assertEquals(remoteId, transfer.getId());
        assertEquals(Direction.RECEIVE, transfer.getDirection());
        assertEquals(42L, transfer.getContactId());
        assertEquals(TransferStatus.PENDING, transfer.getStatus());

        assertNotNull(transfer.getStartedAt());
        assertFalse(transfer.getStartedAt().isBefore(before));
        assertFalse(transfer.getStartedAt().isAfter(after));
        assertNull(transfer.getCompletedAt());
    }

    @Test
    void validatesMetadata() {
        assertThrows(
                TransferException.class,
                () -> new Transfer("../escape.txt", Direction.SEND, 10)
        );

        assertThrows(
                NullPointerException.class,
                () -> new Transfer("a.txt", null, 10)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> new Transfer("a.txt", Direction.SEND, -1)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> new Transfer("a.txt", Direction.SEND, 10, 0L)
        );

        assertThrows(
                NullPointerException.class,
                () -> Transfer.incoming(null, "a.txt", 10)
        );
    }

    @Test
    void allowsEmptyFiles() {
        Transfer transfer = new Transfer(
                "empty.txt", Direction.SEND, 0);

        assertEquals(0, transfer.getTotalBytes());

        assertThrows(
                IllegalStateException.class,
                () -> transfer.addBytes(1)
        );
    }

    // =========================================================
    // Timestamp contract — M5/M7
    // =========================================================

    @ParameterizedTest
    @EnumSource(Direction.class)
    void startedAtRemainsUnchangedThroughoutLifecycle(
            Direction direction) {

        Transfer transfer = direction == Direction.RECEIVE
                ? Transfer.incoming(UUID.randomUUID(), "a.txt", 10)
                : new Transfer("a.txt", direction, 10);

        Instant started = transfer.getStartedAt();

        assertNotNull(started);
        assertNull(transfer.getCompletedAt());

        transfer.moveTo(TransferStatus.AWAITING_ACCEPT);

        assertEquals(started, transfer.getStartedAt());
        assertNull(transfer.getCompletedAt());

        transfer.moveTo(TransferStatus.IN_PROGRESS);

        assertEquals(started, transfer.getStartedAt());
        assertNull(transfer.getCompletedAt());

        transfer.addBytes(10);

        assertEquals(started, transfer.getStartedAt());
        assertNull(transfer.getCompletedAt());

        transfer.moveTo(TransferStatus.COMPLETED);

        assertEquals(started, transfer.getStartedAt());
        assertNotNull(transfer.getCompletedAt());
    }

    @ParameterizedTest
    @EnumSource(
            value = TransferStatus.class,
            names = {
                    "COMPLETED",
                    "FAILED",
                    "REJECTED",
                    "CANCELLED"
            }
    )
    void completedAtIsSetWhenEnteringTerminalState(
            TransferStatus terminalStatus) {

        Transfer transfer = prepareForTerminalState(terminalStatus);

        Instant started = transfer.getStartedAt();

        assertNull(transfer.getCompletedAt());

        Instant before = Instant.now();

        transfer.moveTo(terminalStatus);

        Instant after = Instant.now();

        Instant completed = transfer.getCompletedAt();

        assertAll(
                () -> assertEquals(
                        terminalStatus, transfer.getStatus()),
                () -> assertEquals(
                        started, transfer.getStartedAt()),
                () -> assertNotNull(completed)
        );

        assertFalse(completed.isBefore(before));
        assertFalse(completed.isAfter(after));
    }

    @ParameterizedTest
    @EnumSource(
            value = TransferStatus.class,
            names = {
                    "COMPLETED",
                    "FAILED",
                    "REJECTED",
                    "CANCELLED"
            }
    )
    void invalidTransitionAfterTerminalStatePreservesTimestamps(
            TransferStatus terminalStatus) {

        Transfer transfer = prepareForTerminalState(terminalStatus);

        transfer.moveTo(terminalStatus);

        Instant started = transfer.getStartedAt();
        Instant completed = transfer.getCompletedAt();

        assertNotNull(completed);

        for (TransferStatus next : TransferStatus.values()) {

            assertThrows(
                    IllegalStateException.class,
                    () -> transfer.moveTo(next)
            );

            assertAll(
                    () -> assertEquals(
                            terminalStatus, transfer.getStatus()),
                    () -> assertEquals(
                            started, transfer.getStartedAt()),
                    () -> assertEquals(
                            completed, transfer.getCompletedAt())
            );
        }
    }

    @Test
    void nullTransitionDoesNotModifyTimestamps() {
        Transfer transfer = new Transfer(
                "a.txt", Direction.SEND, 10);

        Instant started = transfer.getStartedAt();

        assertThrows(
                IllegalStateException.class,
                () -> transfer.moveTo(null)
        );

        assertEquals(TransferStatus.PENDING, transfer.getStatus());
        assertEquals(started, transfer.getStartedAt());
        assertNull(transfer.getCompletedAt());
    }

    @Test
    void failedTransferCanReceiveCompletionTimestampFromPending() {
        Transfer transfer = new Transfer(
                "a.txt", Direction.SEND, 10);

        Instant started = transfer.getStartedAt();

        assertNull(transfer.getCompletedAt());

        transfer.moveTo(TransferStatus.FAILED);

        assertEquals(TransferStatus.FAILED, transfer.getStatus());
        assertEquals(started, transfer.getStartedAt());
        assertNotNull(transfer.getCompletedAt());
    }

    // =========================================================
    // Progress validation
    // =========================================================

    @Test
    void rejectsInvalidProgressWithoutChangingCounter() {
        Transfer transfer = new Transfer(
                "a.txt", Direction.SEND, 5);

        assertThrows(
                IllegalArgumentException.class,
                () -> transfer.addBytes(0)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> transfer.addBytes(-1)
        );

        transfer.addBytes(4);

        assertThrows(
                IllegalStateException.class,
                () -> transfer.addBytes(2)
        );

        assertEquals(4, transfer.getBytesDone());

        transfer.addBytes(1);

        assertEquals(5, transfer.getBytesDone());
    }

    @Test
    void doesNotOverflowLongCounter() {
        Transfer transfer = new Transfer(
                "huge.bin", Direction.SEND, Long.MAX_VALUE);

        transfer.addBytes(Long.MAX_VALUE);

        assertThrows(
                IllegalStateException.class,
                () -> transfer.addBytes(1)
        );

        assertEquals(Long.MAX_VALUE, transfer.getBytesDone());
    }

    @Test
    void cannotCompleteAnIncompleteTransfer() {
        Transfer transfer = new Transfer(
                "a.txt", Direction.RECEIVE, 5);

        Instant started = transfer.getStartedAt();

        transfer.moveTo(TransferStatus.AWAITING_ACCEPT);
        transfer.moveTo(TransferStatus.IN_PROGRESS);
        transfer.addBytes(4);

        assertThrows(
                IllegalStateException.class,
                () -> transfer.moveTo(TransferStatus.COMPLETED)
        );

        assertEquals(
                TransferStatus.IN_PROGRESS,
                transfer.getStatus()
        );

        assertEquals(4, transfer.getBytesDone());
        assertEquals(started, transfer.getStartedAt());
        assertNull(transfer.getCompletedAt());
    }

    @Test
    void cannotAddBytesAfterCancellation() {
        Transfer transfer = new Transfer(
                "a.txt", Direction.RECEIVE, 5);

        transfer.moveTo(TransferStatus.AWAITING_ACCEPT);
        transfer.moveTo(TransferStatus.IN_PROGRESS);
        transfer.addBytes(1);
        transfer.moveTo(TransferStatus.CANCELLED);

        assertThrows(
                IllegalStateException.class,
                () -> transfer.addBytes(1)
        );

        assertEquals(
                TransferStatus.CANCELLED,
                transfer.getStatus()
        );

        assertEquals(1, transfer.getBytesDone());
    }

    // =========================================================
    // Concurrency tests
    // =========================================================

    @Test
    void eightThreadsCanIncrementWithoutLostUpdates()
            throws Exception {

        int threads = 8;
        int incrementsPerThread = 1000;

        Transfer transfer = new Transfer(
                "big.bin",
                Direction.SEND,
                (long) threads * incrementsPerThread
        );

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);

        try {
            List<Future<?>> futures = new ArrayList<>();

            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    start.await();

                    for (int j = 0; j < incrementsPerThread; j++) {
                        transfer.addBytes(1);
                    }

                    return null;
                }));
            }

            start.countDown();

            for (Future<?> future : futures) {
                future.get(10, TimeUnit.SECONDS);
            }

            assertEquals(
                    (long) threads * incrementsPerThread,
                    transfer.getBytesDone()
            );

        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void onlyOneOfEightCompetingThreadsCanFillTheLastByte()
            throws Exception {

        Transfer transfer = new Transfer(
                "tiny.bin", Direction.SEND, 1);

        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);

        try {
            List<Future<Boolean>> futures = new ArrayList<>();

            for (int i = 0; i < 8; i++) {
                futures.add(pool.submit((Callable<Boolean>) () -> {
                    start.await();

                    try {
                        transfer.addBytes(1);
                        return true;
                    } catch (IllegalStateException expected) {
                        return false;
                    }
                }));
            }

            start.countDown();

            int successes = 0;

            for (Future<Boolean> future : futures) {
                if (future.get(10, TimeUnit.SECONDS)) {
                    successes++;
                }
            }

            assertEquals(1, successes);
            assertEquals(1, transfer.getBytesDone());

        } finally {
            pool.shutdownNow();
        }
    }

    // =========================================================
    // Test helpers
    // =========================================================

    private Transfer prepareForTerminalState(
            TransferStatus terminalStatus) {

        Transfer transfer = new Transfer(
                "a.txt", Direction.SEND, 10);

        transfer.moveTo(TransferStatus.AWAITING_ACCEPT);

        switch (terminalStatus) {
            case COMPLETED -> {
                transfer.moveTo(TransferStatus.IN_PROGRESS);
                transfer.addBytes(10);
            }

            case CANCELLED -> {
                transfer.moveTo(TransferStatus.IN_PROGRESS);
                transfer.addBytes(3);
            }

            case FAILED, REJECTED -> {
                // Both transitions are allowed from AWAITING_ACCEPT.
            }

            default -> throw new IllegalArgumentException(
                    "Expected a terminal status: " + terminalStatus
            );
        }

        return transfer;
    }
}
