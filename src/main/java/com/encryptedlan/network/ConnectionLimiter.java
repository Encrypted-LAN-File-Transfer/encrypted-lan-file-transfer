package com.encryptedlan.network;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Limits the number of reserved peer connections shared by incoming
 * and outgoing connection attempts.

 * A reservation represents one connection slot. It must be released
 * when connection construction fails or when the resulting peer closes.
 */
public final class ConnectionLimiter {

    public static final int DEFAULT_MAX_CONNECTIONS = 10;

    private final int maxConnections;
    private final AtomicInteger activeConnections = new AtomicInteger();

    public ConnectionLimiter() {
        this(DEFAULT_MAX_CONNECTIONS);
    }

    public ConnectionLimiter(int maxConnections) {
        if (maxConnections < 1) {
            throw new IllegalArgumentException("maxConnections must be positive");
        }
        this.maxConnections = maxConnections;
    }

    /**
     * Attempts to reserve one connection slot.
     *
     * @return a reservation, or null if the limit has been reached
     */
    public Reservation tryReserve() {
        while (true) {
            int current = activeConnections.get();

            if (current >= maxConnections) {
                return null;
            }

            if (activeConnections.compareAndSet(current, current + 1)) {
                return new Reservation(this);
            }
        }
    }

    private void releaseSlot() {
        int remaining = activeConnections.decrementAndGet();
        if (remaining < 0) {
            throw new IllegalStateException("Connection slot released more than once");
        }
    }

    public int getActiveConnections() {
        return activeConnections.get();
    }

    public int getMaxConnections() {
        return maxConnections;
    }

    /**
     * A one-use token for a reserved connection slot.
     * Calling release more than once has no additional effect.
     */
    public static final class Reservation {
        private final ConnectionLimiter owner;
        private final AtomicBoolean released = new AtomicBoolean(false);

        private Reservation(ConnectionLimiter owner) {
            this.owner = owner;
        }

        public void release() {
            if (released.compareAndSet(false, true)) {
                owner.releaseSlot();
            }
        }

        public boolean isReleased() {
            return released.get();
        }
    }
}
