
package com.encryptedlan.network;

import java.util.function.Consumer;

/**
 * Defines the operations provided by the network layer
 * to manage incoming and outgoing peer connections.
 *
 * <p>The interface separates the network service contract
 * from its implementation, allowing the application to use
 * network operations without depending on their internal details.</p>
 */
public interface NetworkService {

    /**
     * Starts listening for incoming TCP connections on the specified port.
     *
     * <p>When a peer connects, the accepted connection is passed
     * to the provided callback as a PeerConnection.</p>
     *
     * @param port the local port on which to listen
     * @param onIncoming callback invoked when a peer connects
     * @throws NetworkException if the listener cannot be started
     */
    void startListening(
            int port,
            Consumer<PeerConnection> onIncoming
    ) throws NetworkException;

    /**
     * Establishes an outgoing TCP connection to another peer.
     *
     * @param host the IP address or hostname of the remote peer
     * @param port the port on which the remote peer is listening
     * @return the established peer connection
     * @throws NetworkException if the connection cannot be established
     */
    PeerConnection connect(String host, int port) throws NetworkException;

    /**
     * Stops accepting new incoming connections.
     * Existing peer connections remain open.
     */
    void stop();
}
