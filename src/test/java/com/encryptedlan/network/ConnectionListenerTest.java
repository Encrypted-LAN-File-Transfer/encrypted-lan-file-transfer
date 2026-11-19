
package com.encryptedlan.network;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.Socket;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

class ConnectionListenerTest {

    private static final int TIMEOUT_SECONDS = 2;

    @Test
    void callsCallbackWhenIncomingConnectionIsAccepted() throws Exception {

        CountDownLatch received = new CountDownLatch(1);
        AtomicReference<PeerConnection> receivedPeer = new AtomicReference<>();

        ConnectionListener listener = new ConnectionListener(0, peer -> {
            receivedPeer.set(peer);
            received.countDown();
        });

        listener.start();

        try (Socket client = new Socket("localhost", listener.getLocalPort())) {

            assertTrue(
                    received.await(TIMEOUT_SECONDS, TimeUnit.SECONDS),
                    "The listener should invoke the callback when a peer connects"
            );

        } finally {
            closePeer(receivedPeer.get());
            listener.stop();
        }
    }

    @Test
    void stopReleasesListeningPort() throws Exception {

        ConnectionListener listener = new ConnectionListener(0, peer -> { });

        listener.start();

        int port = listener.getLocalPort();

        listener.stop();

        assertThrows(
                IOException.class,
                () -> {
                    try (Socket ignored = new Socket("localhost", port)) {
                        // The connection should not succeed.
                    }
                },
                "A stopped listener should no longer accept connections"
        );
    }

    @Test
    void failingCallbackDoesNotStopAcceptingConnections() throws Exception {

        AtomicInteger callbackCalls = new AtomicInteger();
        CountDownLatch secondCallback = new CountDownLatch(1);

        ConnectionListener listener = new ConnectionListener(0, peer -> {

            int callNumber = callbackCalls.incrementAndGet();

            if (callNumber == 1) {
                throw new RuntimeException("Simulated callback failure");
            }

            secondCallback.countDown();
        });

        listener.start();

        try {
            try (Socket firstClient =
                         new Socket("localhost", listener.getLocalPort())) {
                // First callback intentionally fails.
            }

            try (Socket secondClient =
                         new Socket("localhost", listener.getLocalPort())) {
                assertTrue(
                        secondCallback.await(TIMEOUT_SECONDS, TimeUnit.SECONDS),
                        "The listener should continue accepting connections after a callback failure"
                );
            }

        } finally {
            listener.stop();
        }
    }

    @Test
    void rejectsStartingAnAlreadyRunningListener() throws Exception {

        ConnectionListener listener = new ConnectionListener(0, peer -> { });

        listener.start();

        try {
            assertThrows(
                    IllegalStateException.class,
                    listener::start,
                    "Starting an already running listener should be rejected"
            );

        } finally {
            listener.stop();
        }
    }

    /**
     * Closes a peer connection if it was successfully created.
     */
    private void closePeer(PeerConnection peer) throws NetworkException {

        if (peer != null) {
            peer.close();
        }
    }
}
