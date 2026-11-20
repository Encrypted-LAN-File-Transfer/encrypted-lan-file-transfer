package com.encryptedlan.network;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

class NetworkServiceImplTest {

    private static final int TIMEOUT_SECONDS = 3;

    @Test
    void startListeningAcceptsIncomingConnectionAndExposesActualPort() throws Exception {
        NetworkServiceImp service = new NetworkServiceImp();
        CountDownLatch received = new CountDownLatch(1);
        AtomicReference<PeerConnection> peerRef = new AtomicReference<>();

        service.startListening(0, peer -> {
            peerRef.set(peer);
            received.countDown();
        });

        try (Socket client = new Socket("localhost", service.getListeningPort())) {
            assertTrue(received.await(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            assertNotNull(peerRef.get());
            assertTrue(service.getListeningPort() > 0);
        } finally {
            closePeerQuietly(peerRef.get());
            service.stop();
        }
    }

    @Test
    void startListeningRejectsSecondStart() throws Exception {
        NetworkServiceImp service = new NetworkServiceImp();
        service.startListening(0, peer -> closePeerQuietly(peer));

        try {
            assertThrows(IllegalStateException.class,
                    () -> service.startListening(0, peer -> closePeerQuietly(peer)));
        } finally {
            service.stop();
        }
    }

    @Test
    void stopReleasesListeningPortAndAllowsRestart() throws Exception {
        NetworkServiceImp service = new NetworkServiceImp();
        service.startListening(0, peer -> closePeerQuietly(peer));
        int port = service.getListeningPort();
        service.stop();

        assertThrows(IllegalStateException.class, service::getListeningPort);

        service.startListening(port, peer -> closePeerQuietly(peer));
        try {
            assertEquals(port, service.getListeningPort());
        } finally {
            service.stop();
        }
    }

    @Test
    void connectEstablishesOutgoingConnectionAndClosesSlot() throws Exception {
        NetworkServiceImp service = new NetworkServiceImp();

        try (ServerSocket server = new ServerSocket(0)) {
            PeerConnection peer = service.connect("localhost", server.getLocalPort());
            try (Socket accepted = server.accept()) {
                assertNotNull(peer);
                assertEquals(1, service.getActiveConnectionCount());
            } finally {
                peer.close();
            }
            assertEquals(0, service.getActiveConnectionCount());
        }
    }

    @Test
    void failedOutgoingConnectionReleasesReservedSlot() throws Exception {
        NetworkServiceImp service = new NetworkServiceImp();
        int unusedPort;
        try (ServerSocket temporary = new ServerSocket(0)) {
            unusedPort = temporary.getLocalPort();
        }

        assertThrows(NetworkException.class,
                () -> service.connect("localhost", unusedPort));
        assertEquals(0, service.getActiveConnectionCount());
    }

    @Test
    void outgoingConnectionsShareTenPeerLimitAndReleaseSlots() throws Exception {
        NetworkServiceImp service = new NetworkServiceImp();
        List<PeerConnection> peers = new ArrayList<>();

        try (ServerSocket server = new ServerSocket(0)) {
            for (int i = 0; i < 10; i++) {
                peers.add(service.connect("localhost", server.getLocalPort()));
            }

            assertEquals(10, service.getActiveConnectionCount());
            assertThrows(NetworkException.class,
                    () -> service.connect("localhost", server.getLocalPort()));

            peers.get(0).close();
            peers.get(0).close();
            assertEquals(9, service.getActiveConnectionCount());

            PeerConnection replacement =
                    service.connect("localhost", server.getLocalPort());
            peers.add(replacement);
            assertEquals(10, service.getActiveConnectionCount());
        } finally {
            for (PeerConnection peer : peers) {
                closePeer(peer);
            }
            service.stop();
        }
    }

    @Test
    void incomingConnectionsShareTenPeerLimitAndReleaseSlotAfterClose() throws Exception {
        NetworkServiceImp service = new NetworkServiceImp();
        CountDownLatch tenAccepted = new CountDownLatch(10);
        CountDownLatch eleventhAccepted = new CountDownLatch(1);
        java.util.concurrent.atomic.AtomicInteger callbackCount =
                new java.util.concurrent.atomic.AtomicInteger();
        List<PeerConnection> peers =
                java.util.Collections.synchronizedList(new ArrayList<>());
        List<Socket> clients = new ArrayList<>();

        service.startListening(0, peer -> {
            peers.add(peer);
            int number = callbackCount.incrementAndGet();
            if (number <= 10) {
                tenAccepted.countDown();
            } else {
                eleventhAccepted.countDown();
            }
        });

        try {
            int port = service.getListeningPort();

            for (int i = 0; i < 10; i++) {
                clients.add(new Socket("localhost", port));
            }

            assertTrue(tenAccepted.await(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            assertEquals(10, service.getActiveConnectionCount());

            // The TCP handshake may complete, but the listener must close
            // the socket because no connection slot is available.
            try (Socket rejected = new Socket("localhost", port)) {
                rejected.setSoTimeout(2_000);
                assertEquals(-1, rejected.getInputStream().read());
            }

            // Closing one established peer must release exactly one slot.
            peers.get(0).close();
            assertEquals(9, service.getActiveConnectionCount());

            clients.add(new Socket("localhost", port));
            assertTrue(eleventhAccepted.await(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            assertEquals(10, service.getActiveConnectionCount());

        } finally {
            synchronized (peers) {
                for (PeerConnection peer : peers) {
                    closePeerQuietly(peer);
                }
            }
            for (Socket client : clients) {
                try {
                    client.close();
                } catch (IOException ignored) {
                    // Best-effort test cleanup.
                }
            }
            service.stop();
        }
    }

    @Test
    void detectedRemoteEofReleasesIncomingConnectionSlot() throws Exception {
        NetworkServiceImp service = new NetworkServiceImp();
        CountDownLatch accepted = new CountDownLatch(1);
        CountDownLatch receiveFinished = new CountDownLatch(1);
        AtomicReference<PeerConnection> peerRef = new AtomicReference<>();

        service.startListening(0, peer -> {
            peerRef.set(peer);
            accepted.countDown();
        });

        try (Socket client = new Socket("localhost", service.getListeningPort())) {
            assertTrue(accepted.await(TIMEOUT_SECONDS, TimeUnit.SECONDS));

            Thread receiver = new Thread(() -> {
                try {
                    assertNull(peerRef.get().receive());
                } catch (NetworkException e) {
                    throw new RuntimeException(e);
                } finally {
                    receiveFinished.countDown();
                }
            });
            receiver.start();

            client.close();

            assertTrue(receiveFinished.await(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            assertEquals(0, service.getActiveConnectionCount());
        } finally {
            closePeerQuietly(peerRef.get());
            service.stop();
        }
    }

    @Test
    void rejectsInvalidHostAndPortAsNetworkException() {
        NetworkServiceImp service = new NetworkServiceImp();
        assertThrows(NetworkException.class, () -> service.connect(null, 1234));
        assertThrows(NetworkException.class, () -> service.connect("localhost", -1));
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
