package com.encryptedlan.network;

/**
 * Reports a failure in the network layer: a connection that cannot be opened,
 * a port that cannot be listened on, or a connection that dropped.
 */
public class NetworkException extends Exception {

    public NetworkException(String message) {
        super(message);
    }

    public NetworkException(String message, Throwable cause) {
        super(message, cause);
    }
}
