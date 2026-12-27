package com.encryptedlan.crypto;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Checks signed-request timestamps and remembers accepted transfer IDs in memory.
 * Call ONLY after verifying the signature, intended recipient and sender trust,
 * before opening a transfer or registering its AES session. Unsigned metadata
 * must never be allowed to populate this cache.
 *
 * <p>Keep one shared guard for the receiver's lifetime. Entries expire only
 * after signedTimestamp + allowedSkew, including future-dated requests. A full
 * cache rejects new requests instead of evicting IDs that can still be replayed.
 * All checks and insertion are atomic. Clock rollback fails closed until the
 * clock catches up to the latest observed time.
 *
 * <p>The application supplies the time window and capacity; no protocol values
 * or timestamp wire units are assumed. This is process-local replay protection:
 * restart persistence and the application's retry policy remain team decisions.
 */
public final class TransferReplayGuard {
    private final Clock clock;
    private final Duration allowedSkew;
    private final int capacity;
    private final Map<UUID, Instant> accepted = new HashMap<>();
    private Instant latestObservedTime;

    public TransferReplayGuard(Clock clock, Duration allowedSkew, int capacity) {
        this.clock = Objects.requireNonNull(clock, "Clock must not be null.");
        this.allowedSkew = Objects.requireNonNull(allowedSkew, "Time window must not be null.");
        if (allowedSkew.isNegative() || capacity <= 0) {
            throw new IllegalArgumentException("Time window must be nonnegative and capacity positive.");
        }
        this.capacity = capacity;
    }

    /** Accepts a fresh ID once; any rejection leaves it unaccepted. */
    public synchronized void checkAndRemember(UUID transferId, Instant signedTimestamp)
            throws CryptoException {
        Objects.requireNonNull(transferId, "Transfer ID must not be null.");
        Objects.requireNonNull(signedTimestamp, "Signed timestamp must not be null.");
        Instant now = clock.instant();
        if (latestObservedTime != null && now.isBefore(latestObservedTime)) {
            throw new CryptoException("Clock moved backwards. Cannot safely check transfer replay.");
        }
        latestObservedTime = now;
        if (Duration.between(signedTimestamp, now).abs().compareTo(allowedSkew) > 0) {
            throw new CryptoException("Transfer timestamp is outside the allowed time window.");
        }

        Instant expiresAt;
        try {
            expiresAt = signedTimestamp.plus(allowedSkew);
        } catch (DateTimeException | ArithmeticException e) {
            throw new CryptoException("Transfer timestamp expiration is out of range.", e);
        }
        // The timestamp boundary is inclusive, so an entry at exactly now must remain.
        accepted.entrySet().removeIf(entry -> entry.getValue().isBefore(now));
        if (accepted.containsKey(transferId)) {
            throw new CryptoException("Transfer request has already been accepted.");
        }
        if (accepted.size() >= capacity) {
            throw new CryptoException("Transfer replay cache is full.");
        }
        accepted.put(transferId, expiresAt);
    }
}
