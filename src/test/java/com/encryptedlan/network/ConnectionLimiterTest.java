package com.encryptedlan.network;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

class ConnectionLimiterTest {

    @Test
    void acceptsTenReservationsAndRejectsEleventh() {
        ConnectionLimiter limiter = new ConnectionLimiter(10);
        List<ConnectionLimiter.Reservation> reservations = new ArrayList<>();

        for (int i = 0; i < 10; i++) {
            ConnectionLimiter.Reservation reservation = limiter.tryReserve();
            assertNotNull(reservation);
            reservations.add(reservation);
        }

        assertEquals(10, limiter.getActiveConnections());
        assertNull(limiter.tryReserve());

        reservations.forEach(ConnectionLimiter.Reservation::release);
        assertEquals(0, limiter.getActiveConnections());
    }

    @Test
    void releasingReservationMakesSlotAvailableAgain() {
        ConnectionLimiter limiter = new ConnectionLimiter(1);
        ConnectionLimiter.Reservation first = limiter.tryReserve();

        assertNotNull(first);
        assertNull(limiter.tryReserve());

        first.release();

        assertNotNull(limiter.tryReserve());
    }

    @Test
    void releasingSameReservationTwiceOnlyReleasesOneSlot() {
        ConnectionLimiter limiter = new ConnectionLimiter(1);
        ConnectionLimiter.Reservation reservation = limiter.tryReserve();

        reservation.release();
        reservation.release();

        assertEquals(0, limiter.getActiveConnections());
        assertTrue(reservation.isReleased());
    }

    @Test
    void concurrentReservationsNeverExceedMaximum() throws Exception {
        int maximum = 10;
        int attempts = 50;
        ConnectionLimiter limiter = new ConnectionLimiter(maximum);
        CountDownLatch ready = new CountDownLatch(attempts);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger successfulReservations = new AtomicInteger();
        List<ConnectionLimiter.Reservation> acquired =
                java.util.Collections.synchronizedList(new ArrayList<>());

        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < attempts; i++) {
            Thread thread = new Thread(() -> {
                ready.countDown();
                try {
                    start.await();
                    ConnectionLimiter.Reservation reservation = limiter.tryReserve();
                    if (reservation != null) {
                        successfulReservations.incrementAndGet();
                        acquired.add(reservation);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            threads.add(thread);
            thread.start();
        }

        assertTrue(ready.await(2, TimeUnit.SECONDS));
        start.countDown();

        for (Thread thread : threads) {
            thread.join(2_000);
        }

        assertEquals(maximum, successfulReservations.get());
        assertEquals(maximum, limiter.getActiveConnections());

        acquired.forEach(ConnectionLimiter.Reservation::release);
        assertEquals(0, limiter.getActiveConnections());
    }
}
