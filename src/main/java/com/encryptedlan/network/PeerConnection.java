
package com.encryptedlan.network;

import com.encryptedlan.network.framing.Message;
import com.encryptedlan.network.framing.MessageCodec;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;

/**
 * Represents a communication connection with another peer.
 *
 * <p>A PeerConnection uses a Socket to exchange complete messages.
 * The MessageCodec is responsible for encoding and decoding messages
 * according to the framing protocol.</p>
 *
 * <p>This class provides methods to send, receive, and close a connection.
 * Only one thread should call receive() at a time.</p>
 */
public class PeerConnection {

    private final Socket socket;
    private final MessageCodec codec;
    private final InputStream input;
    private final OutputStream output;

    /**
     * Creates a PeerConnection using an existing socket.
     *
     * <p>The connection takes ownership of the socket. If the input or
     * output streams cannot be initialized, the socket is closed.</p>
     *
     * @param socket the socket used to communicate with the peer
     * @throws IllegalArgumentException if the socket is null
     * @throws NetworkException if the socket streams cannot be initialized
     */
    public PeerConnection(Socket socket) throws NetworkException {

        if (socket == null) {
            throw new IllegalArgumentException(
                    "Socket cannot be null"
            );
        }

        this.socket = socket;
        this.codec = new MessageCodec();

        try {
            this.input = socket.getInputStream();
            this.output = socket.getOutputStream();

        } catch (IOException e) {

            try {
                socket.close();
            } catch (IOException closeException) {
                e.addSuppressed(closeException);
            }

            throw new NetworkException(
                    "Failed to initialize peer connection",
                    e
            );
        }
    }

    /**
     * Sends a complete message to the connected peer.
     *
     * <p>This method is synchronized to prevent messages sent by
     * different threads from having their bytes interleaved.</p>
     *
     * @param message the message to send
     * @throws NetworkException if an I/O error occurs while sending
     */
    public synchronized void send(Message message) throws NetworkException {

        try {
            codec.write(message, output);

        } catch (IOException e) {
            throw new NetworkException(
                    "Failed to send message",
                    e
            );
        }
    }

    /**
     * Receives a complete message from the connected peer.
     *
     * <p>This method blocks until a complete message is received
     * or the connection reaches the end of the input stream.</p>
     *
     * @return the received message, or null if the peer has closed
     *         the connection cleanly before a new message begins
     * @throws NetworkException if an I/O error occurs or a frame is incomplete
     */
    public Message receive() throws NetworkException {

        try {
            return codec.read(input);

        } catch (IOException e) {
            throw new NetworkException(
                    "Failed to receive message",
                    e
            );
        }
    }

    /**
     * Closes the connection and its associated socket streams.
     *
     * @throws NetworkException if an I/O error occurs while closing
     */
    public void close() throws NetworkException {

        try {
            socket.close();

        } catch (IOException e) {
            throw new NetworkException(
                    "Failed to close connection",
                    e
            );
        }
    }
}
