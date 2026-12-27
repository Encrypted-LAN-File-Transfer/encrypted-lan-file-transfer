package com.encryptedlan.crypto;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TransferReplayGuardTest {
    private static final Instant NOW = Instant.parse("2026-11-20T12:00:00Z");
    // Test configuration only; the application's time window remains to be agreed.
    private static final Duration WINDOW = Duration.ofMinutes(5);

    @Test
    void acceptsFreshRequestOnlyOnceEvenWithConcurrentCopies() throws Exception {
        TransferReplayGuard guard = new TransferReplayGuard(Clock.fixed(NOW, ZoneOffset.UTC), WINDOW, 2);
        UUID id = UUID.randomUUID();
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            Callable<Boolean> request = () -> {
                start.await();
                try {
                    guard.checkAndRemember(id, NOW);
                    return true;
                } catch (CryptoException rejected) {
                    return false;
                }
            };
            var first = executor.submit(request);
            var second = executor.submit(request);
            start.countDown();
            assertNotEquals(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS),
                    "Exactly one concurrent copy may be accepted.");
        }
        assertThrows(CryptoException.class, () -> guard.checkAndRemember(id, NOW));
        guard.checkAndRemember(UUID.randomUUID(), NOW);
    }

    @Test
    void enforcesInclusiveTimeWindowAndRejectsExtremeTimestampsWithoutFillingCache() throws Exception {
        TransferReplayGuard guard = new TransferReplayGuard(Clock.fixed(NOW, ZoneOffset.UTC), WINDOW, 2);
        for (Instant invalid : new Instant[] {
                NOW.minus(WINDOW).minusNanos(1), NOW.plus(WINDOW).plusNanos(1),
                Instant.MIN, Instant.MAX}) {
            assertThrows(CryptoException.class,
                    () -> guard.checkAndRemember(UUID.randomUUID(), invalid));
        }
        guard.checkAndRemember(UUID.randomUUID(), NOW.minus(WINDOW));
        guard.checkAndRemember(UUID.randomUUID(), NOW.plus(WINDOW));
    }

    @Test
    void retainsFutureDatedIdUntilFreshnessExpiresAndNeverEvictsLiveIdsForCapacity()
            throws Exception {
        MutableClock clock = new MutableClock(NOW);
        TransferReplayGuard guard = new TransferReplayGuard(clock, WINDOW, 1);
        UUID original = UUID.randomUUID();
        Instant signed = NOW.plus(WINDOW);
        guard.checkAndRemember(original, signed);

        // An insertion-time TTL would expire too soon: this timestamp is still valid.
        clock.now = NOW.plus(WINDOW).plusSeconds(1);
        assertThrows(CryptoException.class, () -> guard.checkAndRemember(original, signed));
        CryptoException full = assertThrows(CryptoException.class,
                () -> guard.checkAndRemember(UUID.randomUUID(), clock.instant()));
        assertEquals("Transfer replay cache is full.", full.getMessage());

        clock.now = signed.plus(WINDOW);
        assertThrows(CryptoException.class, () -> guard.checkAndRemember(original, signed));
        assertThrows(CryptoException.class,
                () -> guard.checkAndRemember(UUID.randomUUID(), clock.instant()));

        clock.now = clock.now.plusNanos(1);
        guard.checkAndRemember(UUID.randomUUID(), clock.instant());
        assertThrows(CryptoException.class, () -> guard.checkAndRemember(original, signed));
    }

    @Test
    void clockRollbackCannotResurrectPreviouslyExpiredRequest() throws Exception {
        MutableClock clock = new MutableClock(NOW);
        TransferReplayGuard guard = new TransferReplayGuard(clock, WINDOW, 1);
        UUID first = UUID.randomUUID();
        guard.checkAndRemember(first, NOW);
        clock.now = NOW.plus(WINDOW).plusSeconds(1);
        guard.checkAndRemember(UUID.randomUUID(), clock.instant()); // Prunes the first ID.

        clock.now = NOW;
        CryptoException failure = assertThrows(CryptoException.class,
                () -> guard.checkAndRemember(first, NOW));
        assertEquals("Clock moved backwards. Cannot safely check transfer replay.", failure.getMessage());

        clock.now = NOW.plus(WINDOW.multipliedBy(2)).plusSeconds(2);
        guard.checkAndRemember(UUID.randomUUID(), clock.instant());
    }

    @Test
    void validatesConfigurationArgumentsAndSupportsExplicitZeroSkew() throws Exception {
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        assertThrows(NullPointerException.class, () -> new TransferReplayGuard(null, WINDOW, 1));
        assertThrows(NullPointerException.class, () -> new TransferReplayGuard(clock, null, 1));
        assertThrows(IllegalArgumentException.class, () -> new TransferReplayGuard(clock, WINDOW, 0));
        assertThrows(IllegalArgumentException.class,
                () -> new TransferReplayGuard(clock, Duration.ofSeconds(-1), 1));
        TransferReplayGuard guard = new TransferReplayGuard(clock, Duration.ZERO, 1);
        assertThrows(NullPointerException.class, () -> guard.checkAndRemember(null, NOW));
        assertThrows(NullPointerException.class, () -> guard.checkAndRemember(UUID.randomUUID(), null));
        assertThrows(CryptoException.class,
                () -> guard.checkAndRemember(UUID.randomUUID(), NOW.plusNanos(1)));
        guard.checkAndRemember(UUID.randomUUID(), NOW);
    }

    private static final class MutableClock extends Clock {
        private Instant now;

        private MutableClock(Instant now) {
            this.now = now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            if (!ZoneOffset.UTC.equals(zone)) {
                throw new UnsupportedOperationException("Only UTC is used by these tests.");
            }
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
