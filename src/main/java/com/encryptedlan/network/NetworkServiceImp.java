package com.encryptedlan.network;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Manages incoming and outgoing TCP connections.
 *
 * A single ConnectionLimiter is shared by both directions, so the maximum
 * applies to the total number of reserved peer connections.
 */
public class NetworkServiceImp implements NetworkService {

    private static final Logger LOGGER =
            Logger.getLogger(NetworkServiceImp.class.getName());

    private static final int CONNECT_TIMEOUT_MS = 5_000;
    private static final int SOCKET_READ_TIMEOUT_MS = 30_000;
    private static final int MAX_SIMULTANEOUS_PEERS = 10;

    private final ConnectionLimiter connectionLimiter =
            new ConnectionLimiter(MAX_SIMULTANEOUS_PEERS);

    private ConnectionListener listener;

    @Override
    public synchronized void startListening(
            int port,
            Consumer<PeerConnection> onIncoming
    ) throws NetworkException {

        if (port < 0 || port > 65535) {
            throw new NetworkException(
                    "Listening port must be between 0 and 65535",
                    new IllegalArgumentException("Invalid port: " + port)
            );
        }
        if (onIncoming == null) {
            throw new NetworkException(
                    "Incoming connection callback cannot be null",
                    new IllegalArgumentException("onIncoming is null")
            );
        }

        if (listener != null) {
            if (listener.isRunning()) {
                throw new IllegalStateException("Listener is already started");
            }
            listener.stop();
            listener = null;
        }

        ConnectionListener newListener =
                new ConnectionListener(port, onIncoming, connectionLimiter);

        newListener.start();
        listener = newListener;
    }

    @Override
    public PeerConnection connect(String host, int port) throws NetworkException {
        if (host == null || host.trim().isEmpty()) {
            throw new NetworkException(
                    "Peer host cannot be null or blank",
                    new IllegalArgumentException("Invalid host")
            );
        }
        if (port < 1 || port > 65535) {
            throw new NetworkException(
                    "Peer port must be between 1 and 65535",
                    new IllegalArgumentException("Invalid port: " + port)
            );
        }

        ConnectionLimiter.Reservation reservation = connectionLimiter.tryReserve();
        if (reservation == null) {
            throw new NetworkException(
                    "Maximum number of simultaneous peer connections reached ("
                            + MAX_SIMULTANEOUS_PEERS + ")",
                    new IOException("Connection limit reached")
            );
        }

        Socket socket = null;

        try {
            socket = new Socket();
            socket.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
            socket.setSoTimeout(SOCKET_READ_TIMEOUT_MS);
            socket.setTcpNoDelay(true);

            // PeerConnection releases the reservation when it closes.
            return new PeerConnection(socket, reservation::release);

        } catch (IOException | NetworkException e) {
            reservation.release();
            closeSocket(socket);
            throw new NetworkException(
                    "Could not connect to peer at " + host + ":" + port,
                    e
            );

        } catch (RuntimeException e) {
            reservation.release();
            closeSocket(socket);
            throw new NetworkException(
                    "Invalid connection parameters for " + host + ":" + port,
                    e
            );
        }
    }

    @Override
    public synchronized int getListeningPort() {
        if (listener == null || !listener.isRunning()) {
            throw new IllegalStateException("Network service is not listening");
        }
        return listener.getLocalPort();
    }

    @Override
    public synchronized void stop() {
        if (listener != null) {
            listener.stop();
            listener = null;
        }
    }

    int getActiveConnectionCount() {
        return connectionLimiter.getActiveConnections();
    }

    private static void closeSocket(Socket socket) {
        if (socket == null) {
            return;
        }
        try {
            socket.close();
        } catch (IOException closeException) {
            LOGGER.log(Level.WARNING, "Error while closing socket", closeException);
        }
    }
}
