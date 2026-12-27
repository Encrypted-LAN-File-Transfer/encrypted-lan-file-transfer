
package com.encryptedlan.network;

import com.encryptedlan.network.framing.Message;
import com.encryptedlan.network.framing.MessageCodec;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;


/**
 * Represents a communication connection with another peer.
 *
 * A PeerConnection uses a Socket to exchange complete messages.
 * The MessageCodec is responsible for encoding and decoding messages
 * according to the framing protocol.
 *
 * Only one thread can receive messages at a time.
 * Sending and receiving can happen concurrently.
 */
public class PeerConnection {

    private final Socket socket;
    private final MessageCodec codec;
    private final MessageCodec.FrameReader frameReader;
    private final InputStream input;
    private final OutputStream output;
    private final Runnable onClose;

    private final AtomicBoolean closed = new AtomicBoolean(false);

    // Protects writes without blocking receive().
    private final Object sendLock = new Object();

    /**
     * Compatibility constructor.
     * Uses a no-op callback when no close notification is needed.
     */
    public PeerConnection(Socket socket) throws NetworkException {
        this(socket, () -> {});
    }

    /**
     * Creates a PeerConnection using an existing socket.
     *
     * @param socket the socket used to communicate with the peer
     * @param onClose callback executed exactly once when the connection closes
     * @throws IllegalArgumentException if socket or onClose is null
     * @throws NetworkException if socket streams cannot be initialized
     */
    public PeerConnection(Socket socket, Runnable onClose) throws NetworkException {

        if (socket == null) {
            throw new IllegalArgumentException("Socket cannot be null");
        }

        if (onClose == null) {
            throw new IllegalArgumentException("onClose callback cannot be null");
        }

        this.socket = socket;
        this.codec = new MessageCodec();
        this.frameReader = codec.newFrameReader();
        this.onClose = onClose;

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
     * Multiple threads may send, but their frames cannot interleave.
     * Sending and receiving may happen simultaneously.
     *
     * @param message the message to send
     * @throws NetworkException if an I/O error occurs while sending
     */
    public void send(Message message) throws NetworkException {

        synchronized (sendLock) {

            if (closed.get()) {
                throw new NetworkException(
                        "Connection is already closed",
                        new IOException("PeerConnection is closed")
                );
            }

            try {
                codec.write(message, output);

            } catch (IOException e) {

                closeInternal(e);

                throw new NetworkException(
                        "Failed to send message",
                        e
                );
            }
        }
    }

    /**
     * Receives a complete message from the connected peer.
     *
     * Only one thread may receive at a time.
     * This method does not prevent close() from running concurrently.
     *
     * @return the received message, or null on clean EOF
     * @throws NetworkException if an I/O error occurs
     */
    public synchronized Message receive() throws NetworkException {

        if (closed.get()) {
            return null;
        }

        try {

            Message message = frameReader.read(input);

            // Clean EOF: the remote peer closed its connection.
            if (message == null) {
                closeInternal(null);
            }

            return message;

        } catch (SocketTimeoutException e) {

            // Timeout is not necessarily a disconnection.
            throw new NetworkException(
                    "Receive timed out",
                    e
            );

        } catch (IOException e) {

            // Other I/O failures indicate a broken connection.
            closeInternal(e);

            throw new NetworkException(
                    "Failed to receive message",
                    e
            );
        }
    }

    /**
     * Closes the connection.
     * Safe to call multiple times or from multiple threads.
     *
     * @throws NetworkException if an I/O error occurs while closing
     */
    public void close() throws NetworkException {

        IOException closeException = closeInternal(null);

        if (closeException != null) {
            throw new NetworkException(
                    "Failed to close connection",
                    closeException
            );
        }
    }

    /**
     * Performs connection cleanup and callback notification exactly once.
     *
     * Socket cleanup happens before callback execution.
     * Callback failures do not interfere with connection cleanup.
     *
     * @param originalException optional original I/O exception
     * @return socket closing exception, if any
     */
    private IOException closeInternal(IOException originalException) {

        if (!closed.compareAndSet(false, true)) {
            return null;
        }

        IOException closeException = null;

        try {
            socket.close();

        } catch (IOException e) {
            closeException = e;

            if (originalException != null) {
                originalException.addSuppressed(e);
            }
        }

        // The socket cleanup has already been attempted.
        // Notify M1 exactly once.
        try {
            onClose.run();

        } catch (RuntimeException ignored) {
            // A callback failure must not interfere with cleanup.
        }

        return closeException;
    }
}
