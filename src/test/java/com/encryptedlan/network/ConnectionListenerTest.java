package com.encryptedlan.network;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.net.Socket;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

class ConnectionListenerTest {

    private static final int TIMEOUT_SECONDS = 3;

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
            assertTrue(received.await(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            assertNotNull(receivedPeer.get());
        } finally {
            closePeerQuietly(receivedPeer.get());
            listener.stop();
        }
    }

    @Test
    void secondIncomingConnectionIsDispatchedWhileFirstCallbackIsBlocked() throws Exception {
        CountDownLatch firstEntered = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        CountDownLatch secondEntered = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        AtomicReference<PeerConnection> firstPeer = new AtomicReference<>();
        AtomicReference<PeerConnection> secondPeer = new AtomicReference<>();

        ConnectionListener listener = new ConnectionListener(0, peer -> {
            if (calls.incrementAndGet() == 1) {
                firstPeer.set(peer);
                firstEntered.countDown();
                try {
                    releaseFirst.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            } else {
                secondPeer.set(peer);
                secondEntered.countDown();
            }
        });

        listener.start();
        try (Socket first = new Socket("localhost", listener.getLocalPort());
             Socket second = new Socket("localhost", listener.getLocalPort())) {
            assertTrue(firstEntered.await(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            assertTrue(secondEntered.await(TIMEOUT_SECONDS, TimeUnit.SECONDS));
        } finally {
            releaseFirst.countDown();
            closePeer(firstPeer.get());
            closePeer(secondPeer.get());
            listener.stop();
        }
    }

    @Test
    void callbackFailureClosesPeerButDoesNotStopListener() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        CountDownLatch secondCallback = new CountDownLatch(1);
        ConnectionListener listener = new ConnectionListener(0, peer -> {
            if (calls.incrementAndGet() == 1) {
                throw new RuntimeException("Simulated callback failure");
            }
            secondCallback.countDown();
            closePeerQuietly(peer);
        });

        listener.start();
        try (Socket first = new Socket("localhost", listener.getLocalPort());
             Socket second = new Socket("localhost", listener.getLocalPort())) {
            assertTrue(secondCallback.await(TIMEOUT_SECONDS, TimeUnit.SECONDS));
        } finally {
            listener.stop();
        }
    }

    @Test
    void stopReleasesListeningPort() throws Exception {
        ConnectionListener listener = new ConnectionListener(0, peer -> closePeerQuietly(peer));
        listener.start();
        int port = listener.getLocalPort();
        listener.stop();

        assertThrows(IOException.class, () -> {
            try (Socket ignored = new Socket("localhost", port)) {
                // Connection must fail.
            }
        });
    }

    @Test
    void rejectsStartingAlreadyRunningListener() throws Exception {
        ConnectionListener listener = new ConnectionListener(0, peer -> closePeerQuietly(peer));
        listener.start();
        try {
            assertThrows(IllegalStateException.class, listener::start);
        } finally {
            listener.stop();
        }
    }

    private static void closePeerQuietly(PeerConnection peer) {
        if (peer != null) {
            try {
                peer.close();
            } catch (NetworkException e) {
                throw new RuntimeException(e);
            }
        }
    }

    private static void closePeer(PeerConnection peer) throws NetworkException {
        if (peer != null) {
            peer.close();
        }
    }
}
