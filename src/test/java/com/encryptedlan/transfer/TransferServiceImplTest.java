package com.encryptedlan.transfer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TransferServiceImplTest {

    @TempDir
    Path directory;

    private final ExecutorService events = Executors.newSingleThreadExecutor();
    private final TransferServiceImpl service = new TransferServiceImpl(events);
    private final Recorder recorder = new Recorder();

    @BeforeEach
    void listen() {
        service.addListener(recorder);
    }

    @AfterEach
    void closeService() {
        service.close();
    }

    @Test
    void receivesAFileAndReportsEveryStep() throws IOException {
        UUID id = offer(3);

        service.acceptTransfer(id, directory);
        service.receiveChunk(id, 0, new byte[] {1, 2});
        service.receiveChunk(id, 1, new byte[] {3});
        Path file = service.completeReceive(id);

        assertArrayEquals(new byte[] {1, 2, 3}, Files.readAllBytes(file));
        assertEquals(List.of("AWAITING_ACCEPT 0", "IN_PROGRESS 0", "progress 2", "progress 3",
                "COMPLETED 3"), recorder.events());
        assertEquals(1, fileCount());
        assertThrows(TransferException.class, () -> service.cancelTransfer(id));
    }

    @Test
    void receivesAnEmptyFile() throws IOException {
        UUID id = offer(0);
        service.acceptTransfer(id, directory);

        assertEquals(0, Files.size(service.completeReceive(id)));
        assertEquals("COMPLETED 0", recorder.last());
    }

    @Test
    void rejectsAnOfferOnlyOnce() {
        UUID id = offer(1);
        service.rejectTransfer(id);

        assertThrows(TransferException.class, () -> service.rejectTransfer(id));
        assertEquals(List.of("AWAITING_ACCEPT 0", "REJECTED 0"), recorder.events());
    }

    @Test
    void cancelsBeforeAndDuringReception() throws IOException {
        UUID waiting = offer(2);
        service.cancelTransfer(waiting);
        assertEquals("CANCELLED 0", recorder.last());

        UUID receiving = offer(2);
        service.acceptTransfer(receiving, directory);
        service.receiveChunk(receiving, 0, new byte[] {1});
        service.cancelTransfer(receiving);

        assertEquals("CANCELLED 1", recorder.last());
        assertEquals(0, fileCount());
        assertThrows(TransferException.class,
                () -> service.receiveChunk(receiving, 1, new byte[] {2}));
    }

    @Test
    void failsOnceWhenTheFolderIsMissing() {
        UUID id = offer(1);

        assertThrows(TransferException.class,
                () -> service.acceptTransfer(id, directory.resolve("missing")));

        assertEquals(List.of("AWAITING_ACCEPT 0", "FAILED 0", "error FAILED"), recorder.events());
    }

    @Test
    void failsAndCleansUpAfterAWrongChunkOrAnEarlyEnd() throws IOException {
        UUID wrongChunk = offer(2);
        service.acceptTransfer(wrongChunk, directory);
        assertThrows(TransferException.class,
                () -> service.receiveChunk(wrongChunk, 1, new byte[] {1}));
        assertEquals("error FAILED", recorder.last());

        UUID earlyEnd = offer(2);
        service.acceptTransfer(earlyEnd, directory);
        assertThrows(TransferException.class, () -> service.completeReceive(earlyEnd));
        assertEquals("error FAILED", recorder.last());
        assertEquals(0, fileCount());
    }

    @Test
    void failsAndCleansUpAfterALostConnection() throws IOException {
        UUID waiting = offer(2);
        service.failTransfer(waiting, "Connection lost");
        assertEquals("error FAILED", recorder.last());

        UUID receiving = offer(2);
        service.acceptTransfer(receiving, directory);
        service.failTransfer(receiving, "Connection lost");
        assertEquals("error FAILED", recorder.last());
        assertEquals(0, fileCount());
    }

    @Test
    void refusesInvalidRequests() {
        UUID id = offer(1);
        Transfer sameId = Transfer.incoming(id, "b.txt", 1);
        sameId.moveTo(TransferStatus.AWAITING_ACCEPT);
        Transfer pending = Transfer.incoming(UUID.randomUUID(), "b.txt", 1);

        assertThrows(TransferException.class, () -> service.registerOffer(sameId));
        assertThrows(IllegalArgumentException.class, () -> service.registerOffer(pending));
        assertThrows(TransferException.class, () -> service.rejectTransfer(UUID.randomUUID()));
        assertThrows(TransferException.class, () -> service.receiveChunk(id, 0, new byte[] {1}));
        assertThrows(TransferException.class, () -> service.completeReceive(id));
        assertEquals(List.of("AWAITING_ACCEPT 0"), recorder.events());
    }

    @Test
    void listenersReceiveFrozenCopies() {
        UUID id = offer(1);
        Transfer waiting = recorder.lastTransfer();
        service.rejectTransfer(id);

        assertEquals(TransferStatus.AWAITING_ACCEPT, waiting.getStatus());
        assertNull(waiting.getCompletedAt());
        assertEquals(waiting.getStartedAt(), recorder.lastTransfer().getStartedAt());
        assertNotNull(recorder.lastTransfer().getCompletedAt());
        assertThrows(IllegalStateException.class, () -> waiting.moveTo(TransferStatus.FAILED));
        assertThrows(IllegalStateException.class, () -> waiting.addBytes(1));
    }

    @Test
    void isolatesBrokenListenersAndIgnoresDuplicatesAndRemovedOnes() {
        Recorder removed = new Recorder();
        service.removeListener(recorder);
        service.addListener(new Recorder() {
            @Override
            public void onStatusChanged(Transfer transfer) {
                throw new IllegalStateException("broken on purpose");
            }
        });
        service.addListener(recorder);
        service.addListener(recorder);
        service.addListener(removed);
        service.removeListener(removed);

        service.registerOffer(newOffer(1));

        assertEquals(List.of("AWAITING_ACCEPT 0"), recorder.events());
        assertEquals(List.of(), removed.events());
    }

    @Test
    void aListenerCanAcceptAnOfferAndEventsStayInOrder() {
        service.addListener(new Recorder() {
            @Override
            public void onStatusChanged(Transfer transfer) {
                if (transfer.getStatus() == TransferStatus.AWAITING_ACCEPT) {
                    service.acceptTransfer(transfer.getId(), directory);
                }
            }
        });
        Recorder lastListener = new Recorder();
        service.addListener(lastListener);

        UUID id = offer(1);
        flushEvents();
        service.cancelTransfer(id);

        assertEquals(List.of("AWAITING_ACCEPT 0", "IN_PROGRESS 0", "CANCELLED 0"),
                lastListener.events());
    }

    @Test
    void onlyOneCallWinsWhenAcceptAndRejectRace() throws Exception {
        try (var executor = Executors.newFixedThreadPool(2)) {
            for (int i = 0; i < 100; i++) {
                recorder.clear();
                UUID id = offer(1);
                var start = new CyclicBarrier(2);
                var accept = executor.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    return succeeds(() -> service.acceptTransfer(id, directory));
                });
                var reject = executor.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    return succeeds(() -> service.rejectTransfer(id));
                });
                boolean accepted = accept.get(10, TimeUnit.SECONDS);
                assertEquals(!accepted, reject.get(10, TimeUnit.SECONDS));
                assertEquals(List.of("AWAITING_ACCEPT 0", accepted ? "IN_PROGRESS 0" : "REJECTED 0"),
                        recorder.events());
                if (accepted) {
                    service.cancelTransfer(id);
                }
                assertEquals(0, fileCount());
            }
        }
    }

    @Test
    void onlyOneCallWinsWhenCompleteAndCancelRace() throws Exception {
        try (var executor = Executors.newFixedThreadPool(2)) {
            for (int i = 0; i < 100; i++) {
                recorder.clear();
                UUID id = offer(0);
                service.acceptTransfer(id, directory);
                var start = new CyclicBarrier(2);
                var complete = executor.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    return succeeds(() -> service.completeReceive(id));
                });
                var cancel = executor.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    return succeeds(() -> service.cancelTransfer(id));
                });
                boolean completed = complete.get(10, TimeUnit.SECONDS);
                assertEquals(!completed, cancel.get(10, TimeUnit.SECONDS));
                assertEquals(List.of("AWAITING_ACCEPT 0", "IN_PROGRESS 0",
                        completed ? "COMPLETED 0" : "CANCELLED 0"), recorder.events());
                assertEquals(completed ? 1 : 0, fileCount());
                if (completed) {
                    Files.delete(directory.resolve("received.txt"));
                }
            }
        }
    }

    @Test
    void aSlowListenerDoesNotBlockTheReceivingThread() throws Exception {
        var release = new CountDownLatch(1);
        service.addListener(new Recorder() {
            @Override
            public void onProgress(Transfer transfer) {
                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        });
        UUID id = offer(2);

        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            service.acceptTransfer(id, directory);
            service.receiveChunk(id, 0, new byte[] {1});
            service.receiveChunk(id, 1, new byte[] {2});
            service.completeReceive(id);
        });
        release.countDown();

        assertEquals("COMPLETED 2", recorder.last());
    }

    @Test
    void closingFailsUnfinishedTransfersAndDeliversTheLastEvents() throws IOException {
        offer(1);
        UUID receiving = offer(2);
        service.acceptTransfer(receiving, directory);
        service.receiveChunk(receiving, 0, new byte[] {1});

        service.close();
        service.close();

        assertEquals(2, recorder.events().stream().filter(e -> e.startsWith("FAILED")).count());
        assertEquals(2, recorder.events().stream().filter(e -> e.equals("error FAILED")).count());
        assertEquals(0, fileCount());
        assertThrows(TransferException.class, () -> service.registerOffer(newOffer(1)));
        assertThrows(TransferException.class, () -> service.cancelTransfer(receiving));
    }

    @Test
    void closeWaitsForTheLastEventsOfATransferThatIsEnding() throws Exception {
        try (ClosingExecutor executor = new ClosingExecutor()) {
            TransferServiceImpl closing = new TransferServiceImpl(executor);
            Recorder closingEvents = new Recorder();
            closing.addListener(closingEvents);
            Transfer transfer = newOffer(1);
            closing.registerOffer(transfer);

            executor.closeDuringNextEvent(closing::close);
            closing.failTransfer(transfer.getId(), "The connection was lost");

            executor.closer.join();
            assertEquals(List.of("AWAITING_ACCEPT 0", "FAILED 0", "error FAILED"),
                    closingEvents.received);
        }
    }

    /** Lets another thread try to close the service just before an event is queued. */
    private static final class ClosingExecutor extends ThreadPoolExecutor {
        private volatile Runnable close;
        private Thread closer;

        private ClosingExecutor() {
            super(1, 1, 0, TimeUnit.SECONDS, new LinkedBlockingQueue<>());
        }

        private void closeDuringNextEvent(Runnable action) {
            close = action;
        }

        @Override
        public void execute(Runnable task) {
            Runnable action = close;
            if (action != null) {
                close = null;
                closer = new Thread(action);
                closer.start();
                try {
                    // Long enough for close() to finish if nothing makes it wait.
                    closer.join(500);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            super.execute(task);
        }
    }

    private UUID offer(long size) {
        Transfer transfer = newOffer(size);
        service.registerOffer(transfer);
        return transfer.getId();
    }

    private static Transfer newOffer(long size) {
        Transfer transfer = Transfer.incoming(UUID.randomUUID(), "received.txt", size);
        transfer.moveTo(TransferStatus.AWAITING_ACCEPT);
        return transfer;
    }

    private long fileCount() throws IOException {
        try (var files = Files.list(directory)) {
            return files.count();
        }
    }

    private static boolean succeeds(Runnable action) {
        try {
            action.run();
            return true;
        } catch (TransferException e) {
            return false;
        }
    }

    private void flushEvents() {
        if (events.isShutdown()) {
            return;
        }
        try {
            events.submit(() -> { }).get(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new AssertionError("Events were not delivered", e);
        }
    }

    private class Recorder implements TransferListener {
        private final List<String> received = new CopyOnWriteArrayList<>();
        private volatile Transfer lastReceived;

        List<String> events() {
            flushEvents();
            return received;
        }

        Transfer lastTransfer() {
            flushEvents();
            return lastReceived;
        }

        String last() {
            return events().get(received.size() - 1);
        }

        void clear() {
            events().clear();
        }

        @Override
        public void onStatusChanged(Transfer transfer) {
            lastReceived = transfer;
            received.add(transfer.getStatus() + " " + transfer.getBytesDone());
        }

        @Override
        public void onProgress(Transfer transfer) {
            received.add("progress " + transfer.getBytesDone());
        }

        @Override
        public void onError(Transfer transfer, String message) {
            received.add("error " + transfer.getStatus());
        }
    }
}
