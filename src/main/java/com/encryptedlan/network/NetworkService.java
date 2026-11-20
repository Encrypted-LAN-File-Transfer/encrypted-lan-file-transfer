package com.encryptedlan.network;

import java.util.function.Consumer;

/**
 * Defines the operations provided by the network layer to manage
 * incoming and outgoing peer connections.
 */
public interface NetworkService {

    /**
     * Starts listening for incoming TCP connections.
     *
     * @param port local listening port; 0 asks the operating system to choose one
     * @param onIncoming callback that receives each accepted peer
     * @throws NetworkException if the listener cannot be started
     */
    void startListening(int port, Consumer<PeerConnection> onIncoming)
            throws NetworkException;

    /**
     * Establishes an outgoing connection to another peer.
     *
     * @param host remote IP address or hostname
     * @param port remote listening port
     * @return the established peer connection
     * @throws NetworkException if the connection cannot be established or the limit is full
     */
    PeerConnection connect(String host, int port) throws NetworkException;

    /**
     * Returns the actual local port used by the active listener.
     *
     * @throws IllegalStateException if the service is not currently listening
     */
    int getListeningPort();

    /**
     * Stops accepting new incoming connections. Existing peer connections remain open.
     */
    void stop();
}
