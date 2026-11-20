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

class TransferTest {

    @Test
    void shouldAllowValidTransition() {
        Transfer transfer = new Transfer("rapport.pdf", Direction.SEND, 5000);
        transfer.moveTo(TransferStatus.AWAITING_ACCEPT);
        assertEquals(TransferStatus.AWAITING_ACCEPT, transfer.getStatus());
    }

    @Test
    void shouldRejectInvalidTransition() {
        Transfer transfer = new Transfer("rapport.pdf", Direction.SEND, 5000);
        assertThrows(IllegalStateException.class,
                () -> transfer.moveTo(TransferStatus.COMPLETED));
    }

    @Test
    void outgoingTransferHasGeneratedIdAndInitialState() {
        Transfer transfer = new Transfer("rapport.pdf", Direction.SEND, 100);
        assertNotNull(transfer.getId());
        assertEquals(TransferStatus.PENDING, transfer.getStatus());
        assertEquals(0, transfer.getBytesDone());
        assertNull(transfer.getStartedAt());
        assertNull(transfer.getContactId());
    }

    @Test
    void incomingTransferKeepsRemoteId() {
        UUID remoteId = UUID.randomUUID();
        Transfer transfer = Transfer.incoming(remoteId, "photo.jpg", 123, 42L);
        assertEquals(remoteId, transfer.getId());
        assertEquals(Direction.RECEIVE, transfer.getDirection());
        assertEquals(42L, transfer.getContactId());
    }

    @Test
    void validatesMetadata() {
        assertThrows(TransferException.class,
                () -> new Transfer("../escape.txt", Direction.SEND, 10));
        assertThrows(NullPointerException.class,
                () -> new Transfer("a.txt", null, 10));
        assertThrows(IllegalArgumentException.class,
                () -> new Transfer("a.txt", Direction.SEND, -1));
        assertThrows(IllegalArgumentException.class,
                () -> new Transfer("a.txt", Direction.SEND, 10, 0L));
        assertThrows(NullPointerException.class,
                () -> Transfer.incoming(null, "a.txt", 10));
    }

    @Test
    void allowsEmptyFiles() {
        Transfer transfer = new Transfer("empty.txt", Direction.SEND, 0);
        assertEquals(0, transfer.getTotalBytes());
        assertThrows(IllegalStateException.class, () -> transfer.addBytes(1));
    }

    @Test
void startedAtIsSetWhenInProgressBegins() {
    Transfer transfer = new Transfer("a.txt", Direction.SEND, 10);
    transfer.moveTo(TransferStatus.AWAITING_ACCEPT);
    assertNull(transfer.getStartedAt());

    Instant before = Instant.now();
    transfer.moveTo(TransferStatus.IN_PROGRESS);
    Instant after = Instant.now();

    assertNotNull(transfer.getStartedAt());
    assertFalse(transfer.getStartedAt().isBefore(before));
    assertFalse(transfer.getStartedAt().isAfter(after));

    Instant started = transfer.getStartedAt();
    transfer.addBytes(10);
    transfer.moveTo(TransferStatus.COMPLETED);
    assertEquals(started, transfer.getStartedAt());
}

    @Test
    void rejectsInvalidProgressWithoutChangingCounter() {
        Transfer transfer = new Transfer("a.txt", Direction.SEND, 5);
        assertThrows(IllegalArgumentException.class, () -> transfer.addBytes(0));
        assertThrows(IllegalArgumentException.class, () -> transfer.addBytes(-1));
        transfer.addBytes(4);
        assertThrows(IllegalStateException.class, () -> transfer.addBytes(2));
        assertEquals(4, transfer.getBytesDone());
        transfer.addBytes(1);
        assertEquals(5, transfer.getBytesDone());
    }

    @Test
    void doesNotOverflowLongCounter() {
        Transfer transfer = new Transfer("huge.bin", Direction.SEND, Long.MAX_VALUE);
        transfer.addBytes(Long.MAX_VALUE);
        assertThrows(IllegalStateException.class, () -> transfer.addBytes(1));
        assertEquals(Long.MAX_VALUE, transfer.getBytesDone());
    }

    @Test
    void eightThreadsCanIncrementWithoutLostUpdates() throws Exception {
        int threads = 8;
        int incrementsPerThread = 1000;
        Transfer transfer = new Transfer("big.bin", Direction.SEND,
                (long) threads * incrementsPerThread);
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
            assertEquals((long) threads * incrementsPerThread, transfer.getBytesDone());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void onlyOneOfEightCompetingThreadsCanFillTheLastByte() throws Exception {
        Transfer transfer = new Transfer("tiny.bin", Direction.SEND, 1);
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
                if (future.get(10, TimeUnit.SECONDS)) successes++;
            }
            assertEquals(1, successes);
            assertEquals(1, transfer.getBytesDone());
        } finally {
            pool.shutdownNow();
        }
    }
    @Test
void cannotCompleteAnIncompleteTransfer() {
    Transfer transfer = new Transfer("a.txt", Direction.RECEIVE, 5);
    transfer.moveTo(TransferStatus.AWAITING_ACCEPT);
    transfer.moveTo(TransferStatus.IN_PROGRESS);
    transfer.addBytes(4);

    assertThrows(IllegalStateException.class,
            () -> transfer.moveTo(TransferStatus.COMPLETED));

    assertEquals(TransferStatus.IN_PROGRESS, transfer.getStatus());
    assertEquals(4, transfer.getBytesDone());
}

@Test
void cannotAddBytesAfterCancellation() {
    Transfer transfer = new Transfer("a.txt", Direction.RECEIVE, 5);
    transfer.moveTo(TransferStatus.AWAITING_ACCEPT);
    transfer.moveTo(TransferStatus.IN_PROGRESS);
    transfer.addBytes(1);
    transfer.moveTo(TransferStatus.CANCELLED);

    assertThrows(IllegalStateException.class, () -> transfer.addBytes(1));

    assertEquals(TransferStatus.CANCELLED, transfer.getStatus());
    assertEquals(1, transfer.getBytesDone());
}
}
