
package com.encryptedlan.network;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.function.Consumer;

/**
 * Provides the implementation of the network service.
 *
 * <p>Manages incoming and outgoing TCP connections between peers.
 * Incoming connections are handled by a dedicated ConnectionListener,
 * while outgoing connections are established using Socket.</p>
 *
 * <p>This class manages the listener lifecycle but does not manage
 * the lifecycle of established PeerConnection instances.</p>
 */
public class NetworkServiceImp implements NetworkService {

    /**
     * Maximum time allowed for establishing an outgoing connection.
     * The value is expressed in milliseconds.
     */
    private static final int CONNECT_TIMEOUT_MS = 5000;

    /**
     * Listener responsible for accepting incoming peer connections.
     */
    private ConnectionListener listener;

    /**
     * Starts listening for incoming peer connections on the specified port.
     *
     * <p>Creates a ConnectionListener and starts its dedicated accept thread.
     * If a listener has already been created, the operation is rejected.</p>
     *
     * @param port the local port on which to listen
     * @param onIncoming callback invoked when a peer connects
     * @throws NetworkException if the listener cannot be started
     * @throws IllegalStateException if a listener already exists
     */
    @Override
    public synchronized void startListening(
            int port,
            Consumer<PeerConnection> onIncoming
    ) throws NetworkException {

        if (listener != null) {
            throw new IllegalStateException(
                    "Listener is already started"
            );
        }

        listener = new ConnectionListener(port, onIncoming);

        try {
            listener.start();
        } catch (NetworkException e) {
            listener = null;
            throw e;
        }
    }

    /**
     * Establishes an outgoing TCP connection to another peer.
     *
     * <p>Creates an unconnected Socket and attempts to connect to the
     * specified host and port. The connection attempt is limited to
     * CONNECT_TIMEOUT_MS milliseconds.</p>
     *
     * <p>Once connected, the Socket is wrapped in a PeerConnection,
     * which takes ownership of the socket.</p>
     *
     * @param host the IP address or hostname of the remote peer
     * @param port the remote port to connect to
     * @return the established peer connection
     * @throws NetworkException if the connection cannot be established
     */
    @Override
    public PeerConnection connect(String host, int port)
            throws NetworkException {

        Socket socket = new Socket();

        try {
            InetSocketAddress address =
                    new InetSocketAddress(host, port);

            socket.connect(address, CONNECT_TIMEOUT_MS);

            return new PeerConnection(socket);

        } catch (IOException | NetworkException e) {

            try {
                socket.close();
            } catch (IOException closeException) {
                e.addSuppressed(closeException);
            }

            throw new NetworkException(
                    "Could not connect to peer at " + host + ":" + port,
                    e
            );

        } catch (RuntimeException e) {

            try {
                socket.close();
            } catch (IOException closeException) {
                e.addSuppressed(closeException);
            }

            throw e;
        }
    }

    /**
     * Stops accepting incoming connections.
     *
     * <p>Closes the ConnectionListener and releases its listening socket.
     * Already established PeerConnection instances remain open and are
     * not affected by this operation.</p>
     *
     * <p>After stopping, the service can start listening again.</p>
     */
    @Override
    public synchronized void stop() {

        if (listener != null) {
            listener.stop();
            listener = null;
        }
    }
}
