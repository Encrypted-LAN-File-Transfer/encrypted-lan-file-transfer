package com.encryptedlan.network;

import com.encryptedlan.network.framing.Message;
import com.encryptedlan.network.framing.MessageType;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class PeerConnectionTest {

    @Test
    void constructorShouldRejectNullSocket() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new PeerConnection(null)
        );
    }

    @Test
    void constructorShouldRejectNullCallback() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new PeerConnection(new Socket(), null)
        );
    }

    @Test
    void shouldSendAndReceiveMessageBetweenTwoPeers() throws Exception {

        try (ServerSocket serverSocket = new ServerSocket(0)) {

            Socket socketA = new Socket(
                    "127.0.0.1",
                    serverSocket.getLocalPort()
            );

            Socket socketB = serverSocket.accept();

            PeerConnection peerA = new PeerConnection(socketA);
            PeerConnection peerB = new PeerConnection(socketB);

            byte[] payload = "Hello Peer B!".getBytes(
                    StandardCharsets.UTF_8
            );

            Message sentMessage = new Message(
                    MessageType.TRANSFER_OFFER,
                    payload
            );

            peerA.send(sentMessage);

            Message receivedMessage = peerB.receive();

            assertNotNull(receivedMessage);

            assertEquals(
                    MessageType.TRANSFER_OFFER,
                    receivedMessage.getType()
            );

            assertArrayEquals(
                    payload,
                    receivedMessage.getPayload()
            );

            peerA.close();
            peerB.close();
        }
    }

    @Test
    void receiveShouldReturnNullAndNotifyWhenPeerCloses()
            throws Exception {

        try (ServerSocket serverSocket = new ServerSocket(0)) {

            Socket socketA = new Socket(
                    "127.0.0.1",
                    serverSocket.getLocalPort()
            );

            Socket socketB = serverSocket.accept();

            AtomicInteger callbackCount = new AtomicInteger(0);

            PeerConnection peerA = new PeerConnection(socketA);

            PeerConnection peerB = new PeerConnection(
                    socketB,
                    callbackCount::incrementAndGet
            );

            peerA.close();

            Message receivedMessage = peerB.receive();

            assertNull(receivedMessage);
            assertEquals(1, callbackCount.get());

            // Closing again must not notify M1 twice.
            peerB.close();

            assertEquals(1, callbackCount.get());
        }
    }

    @Test
    void closeShouldExecuteCallbackOnlyOnce() throws Exception {

        try (ServerSocket serverSocket = new ServerSocket(0)) {

            Socket socketA = new Socket(
                    "127.0.0.1",
                    serverSocket.getLocalPort()
            );

            Socket socketB = serverSocket.accept();

            AtomicInteger callbackCount = new AtomicInteger(0);

            PeerConnection peer = new PeerConnection(
                    socketB,
                    callbackCount::incrementAndGet
            );

            peer.close();
            peer.close();
            peer.close();

            assertEquals(1, callbackCount.get());

            socketA.close();
        }
    }

    @Test
    void receiveShouldThrowNetworkExceptionWhenFrameIsInterrupted()
            throws Exception {

        try (ServerSocket serverSocket = new ServerSocket(0)) {

            Socket socketA = new Socket(
                    "127.0.0.1",
                    serverSocket.getLocalPort()
            );

            Socket socketB = serverSocket.accept();

            AtomicInteger callbackCount = new AtomicInteger(0);

            PeerConnection peerB = new PeerConnection(
                    socketB,
                    callbackCount::incrementAndGet
            );

            OutputStream output = socketA.getOutputStream();

            // Send only the first byte of a frame.
            output.write(MessageType.TRANSFER_OFFER.getCode());
            output.flush();

            // Close sender before completing the frame.
            socketA.close();

            assertThrows(
                    NetworkException.class,
                    peerB::receive
            );

            // Interrupted frame must close the connection.
            assertEquals(1, callbackCount.get());

            peerB.close();

            assertEquals(1, callbackCount.get());
        }
    }

    @Test
    void receiveShouldNotCloseConnectionOnSocketTimeout()
            throws Exception {

        try (ServerSocket serverSocket = new ServerSocket(0)) {

            Socket socketA = new Socket(
                    "127.0.0.1",
                    serverSocket.getLocalPort()
            );

            Socket socketB = serverSocket.accept();

            // Configure timeout before constructing PeerConnection.
            socketB.setSoTimeout(200);

            AtomicInteger callbackCount = new AtomicInteger(0);

            PeerConnection peerB = new PeerConnection(
                    socketB,
                    callbackCount::incrementAndGet
            );

            NetworkException exception = assertThrows(
                    NetworkException.class,
                    peerB::receive
            );

            assertInstanceOf(
                    SocketTimeoutException.class,
                    exception.getCause()
            );

            // Timeout must not trigger the callback.
            assertEquals(0, callbackCount.get());

            // The connection can still be closed normally.
            peerB.close();

            assertEquals(1, callbackCount.get());

            socketA.close();
        }
    }

    @Test
    void receiveResumesAfterTimeoutInsideFrame() throws Exception {
        try (ServerSocket server = new ServerSocket(0);
             Socket remote = new Socket("localhost", server.getLocalPort());
             Socket local = server.accept()) {

            local.setSoTimeout(300);
            PeerConnection peer = new PeerConnection(local);
            OutputStream out = remote.getOutputStream();

            out.write(new byte[]{4, 0, 0, 0, 3, 1});
            out.flush();

            NetworkException timeout = assertThrows(
                    NetworkException.class,
                    peer::receive
            );
            assertInstanceOf(SocketTimeoutException.class, timeout.getCause());

            // Complete the first payload, then send a second empty frame.
            out.write(new byte[]{2, 3, 2, 0, 0, 0, 0});
            out.flush();

            Message first = peer.receive();
            assertNotNull(first);
            assertEquals(MessageType.FILE_CHUNK, first.getType());
            assertArrayEquals(new byte[]{1, 2, 3}, first.getPayload());

            Message second = peer.receive();
            assertNotNull(second);
            assertEquals(MessageType.TRANSFER_ACCEPT, second.getType());
            assertArrayEquals(new byte[0], second.getPayload());

            peer.close();
            remote.close();
        }
    }

    @Test
    void sendShouldNotifyWhenOutputFails() throws Exception {

        AtomicInteger callbackCount = new AtomicInteger(0);

        Socket failingSocket = new FailingOutputSocket();

        PeerConnection peer = new PeerConnection(
                failingSocket,
                callbackCount::incrementAndGet
        );

        Message message = new Message(
                MessageType.TRANSFER_OFFER,
                "Hello".getBytes(StandardCharsets.UTF_8)
        );

        assertThrows(
                NetworkException.class,
                () -> peer.send(message)
        );

        assertEquals(1, callbackCount.get());

        // A second close must not trigger another callback.
        peer.close();

        assertEquals(1, callbackCount.get());
    }

    @Test
    void receiveShouldNotifyWhenInputFails() throws Exception {

        AtomicInteger callbackCount = new AtomicInteger(0);

        Socket failingSocket = new FailingInputSocket();

        PeerConnection peer = new PeerConnection(
                failingSocket,
                callbackCount::incrementAndGet
        );

        assertThrows(
                NetworkException.class,
                peer::receive
        );

        assertEquals(1, callbackCount.get());
    }

    /**
     * Simulates a socket whose output stream always fails.
     */
    private static class FailingOutputSocket extends Socket {

        @Override
        public ByteArrayInputStream getInputStream() {
            return new ByteArrayInputStream(new byte[0]);
        }

        @Override
        public OutputStream getOutputStream() {
            return new OutputStream() {

                @Override
                public void write(int value) throws IOException {
                    throw new IOException("Simulated output failure");
                }
            };
        }
    }

    /**
     * Simulates a socket whose input stream always fails.
     */
    private static class FailingInputSocket extends Socket {

        @Override
        public InputStream getInputStream() {
            return new InputStream() {

                @Override
                public int read() throws IOException {
                    throw new IOException("Simulated input failure");
                }
            };
        }

        @Override
        public OutputStream getOutputStream() {
            return new ByteArrayOutputStream();
        }
    }

    /**
     * Simulates a socket whose input stream blocks until the socket closes.
     */
    private static class BlockingInputSocket extends Socket {

        private final CountDownLatch readStarted = new CountDownLatch(1);
        private final CountDownLatch socketClosed = new CountDownLatch(1);

        @Override
        public InputStream getInputStream() {
            return new InputStream() {

                @Override
                public int read() throws IOException {

                    readStarted.countDown();

                    try {
                        boolean closed = socketClosed.await(
                                5,
                                TimeUnit.SECONDS
                        );

                        if (!closed) {
                            throw new IOException("Read timed out");
                        }

                        return -1;

                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();

                        throw new IOException(
                                "Read interrupted",
                                e
                        );
                    }
                }
            };
        }

        @Override
        public OutputStream getOutputStream() {
            return new ByteArrayOutputStream();
        }

        @Override
        public void close() throws IOException {
            try {
                super.close();
            } finally {
                socketClosed.countDown();
            }
        }
    }

    @Test
    void concurrentCloseCallsShouldExecuteCallbackOnlyOnce() throws Exception {

        AtomicInteger callbackCount = new AtomicInteger(0);

        PeerConnection peer = new PeerConnection(
                new FailingInputSocket(),
                callbackCount::incrementAndGet
        );

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch startSignal = new CountDownLatch(1);

        try {
            Future<?> firstClose = executor.submit(() -> {
                startSignal.await();
                peer.close();
                return null;
            });

            Future<?> secondClose = executor.submit(() -> {
                startSignal.await();
                peer.close();
                return null;
            });

            // Both threads start almost simultaneously.
            startSignal.countDown();

            firstClose.get(2, TimeUnit.SECONDS);
            secondClose.get(2, TimeUnit.SECONDS);

            assertEquals(1, callbackCount.get());

        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void closeShouldUnblockAWaitingReceive() throws Exception {

        AtomicInteger callbackCount = new AtomicInteger(0);

        BlockingInputSocket socket = new BlockingInputSocket();

        PeerConnection peer = new PeerConnection(
                socket,
                callbackCount::incrementAndGet
        );

        ExecutorService executor = Executors.newFixedThreadPool(2);

        try {
            // The first thread waits for a message.
            Future<Message> receiveFuture = executor.submit(peer::receive);

            // Wait until receive() actually starts reading.
            assertTrue(socket.readStarted.await(1, TimeUnit.SECONDS));

            // The second thread closes the connection.
            Future<?> closeFuture = executor.submit(() -> {
                peer.close();
                return null;
            });

            // Closing must finish quickly.
            closeFuture.get(1, TimeUnit.SECONDS);

            // The blocked read must also finish.
            assertNull(receiveFuture.get(2, TimeUnit.SECONDS));

            assertEquals(1, callbackCount.get());

        } finally {
            executor.shutdownNow();
        }
    }
}