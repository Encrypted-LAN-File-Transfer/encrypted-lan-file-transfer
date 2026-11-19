
package com.encryptedlan.network;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

class NetworkServiceImplTest {

    private static final int TIMEOUT_SECONDS = 2;

    /**
     * Verifies that the network service accepts incoming connections
     * and passes them to the provided callback.
     */
    @Test
    void startListeningAcceptsIncomingConnection() throws Exception {

        int port = findAvailablePort();

        CountDownLatch received = new CountDownLatch(1);
        AtomicReference<PeerConnection> receivedPeer = new AtomicReference<>();

        NetworkServiceImp service = new NetworkServiceImp();

        service.startListening(port, peer -> {
            receivedPeer.set(peer);
            received.countDown();
        });

        try (Socket client = new Socket("localhost", port)) {

            assertTrue(
                    received.await(TIMEOUT_SECONDS, TimeUnit.SECONDS),
                    "The callback should be invoked when a peer connects"
            );

            assertNotNull(
                    receivedPeer.get(),
                    "The callback should receive a PeerConnection"
            );

        } finally {
            closePeer(receivedPeer.get());
            service.stop();
        }
    }

    /**
     * Verifies that starting an already-running listener
     * is rejected.
     */
    @Test
    void startListeningRejectsSecondStart() throws Exception {

        NetworkServiceImp service = new NetworkServiceImp();

        service.startListening(findAvailablePort(), peer -> { });

        try {
            assertThrows(
                    IllegalStateException.class,
                    () -> service.startListening(findAvailablePort(), peer -> { }),
                    "Starting a second listener should be rejected"
            );

        } finally {
            service.stop();
        }
    }

    /**
     * Verifies that stopping the network service releases
     * the listening port.
     */
    @Test
    void stopReleasesListeningPort() throws Exception {

        int port = findAvailablePort();

        NetworkServiceImp service = new NetworkServiceImp();

        service.startListening(port, peer -> { });

        service.stop();

        assertThrows(
                IOException.class,
                () -> {
                    try (Socket ignored = new Socket("localhost", port)) {
                        // A connection should not be accepted.
                    }
                },
                "The listening port should no longer accept connections"
        );
    }

    /**
     * Verifies that the service can start listening again
     * after the previous listener has been stopped.
     */
    @Test
    void startListeningWorksAfterStop() throws Exception {

        int port = findAvailablePort();

        CountDownLatch received = new CountDownLatch(1);
        AtomicReference<PeerConnection> receivedPeer = new AtomicReference<>();

        NetworkServiceImp service = new NetworkServiceImp();

        service.startListening(port, peer -> { });
        service.stop();

        service.startListening(port, peer -> {
            receivedPeer.set(peer);
            received.countDown();
        });

        try (Socket client = new Socket("localhost", port)) {

            assertTrue(
                    received.await(TIMEOUT_SECONDS, TimeUnit.SECONDS),
                    "The listener should accept connections after restarting"
            );

        } finally {
            closePeer(receivedPeer.get());
            service.stop();
        }
    }

    /**
     * Verifies that the service can establish an outgoing TCP connection
     * and return it as a PeerConnection.
     */
    @Test
    void connectEstablishesOutgoingConnection() throws Exception {

        NetworkServiceImp service = new NetworkServiceImp();

        try (ServerSocket server = new ServerSocket(0)) {

            PeerConnection peer = service.connect(
                    "localhost",
                    server.getLocalPort()
            );

            try (Socket acceptedSocket = server.accept()) {

                assertNotNull(
                        peer,
                        "The service should return an established PeerConnection"
                );

            } finally {
                peer.close();
            }
        }
    }

    /**
     * Verifies that a failed outgoing connection attempt
     * is reported as a NetworkException.
     */
    @Test
    void connectThrowsNetworkExceptionWhenConnectionFails() throws Exception {

        int port = findAvailablePort();

        NetworkServiceImp service = new NetworkServiceImp();

        assertThrows(
                NetworkException.class,
                () -> service.connect("localhost", port),
                "A connection to a port without a listening server should fail"
        );
    }

    /**
     * Returns an available local TCP port for testing.
     *
     * @return an available port number
     * @throws IOException if a temporary server socket cannot be created
     */
    private int findAvailablePort() throws IOException {

        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    /**
     * Closes a peer connection if one was successfully created.
     *
     * @param peer the peer connection to close
     * @throws NetworkException if closing the connection fails
     */
    private void closePeer(PeerConnection peer) throws NetworkException {

        if (peer != null) {
            peer.close();
        }
    }
}
