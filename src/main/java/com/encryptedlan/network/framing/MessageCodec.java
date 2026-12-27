
package com.encryptedlan.network.framing;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Encodes and decodes messages exchanged between peers.
 *
 * <p>This class is responsible for converting Message objects into
 * byte sequences that can be transmitted through an output stream,
 * and reconstructing Message objects from an input stream.</p>
 *
 * <p>Each message follows the framing structure:</p>
 *
 * <pre>
 * +----------------+----------------------+------------------+
 * | TYPE (1 byte)  | LENGTH (4 bytes)     | PAYLOAD (N bytes)|
 * +----------------+----------------------+------------------+
 * </pre>
 *
 * <p>The length field is encoded using big-endian byte order.
 * The payload size is limited to MAX_PAYLOAD_SIZE.</p>
 *
 * <p>This class does not close the streams provided by its callers.</p>
 */
public class MessageCodec {

    /**
     * Maximum payload size accepted by this codec (1 MiB).
     */
    private static final int MAX_PAYLOAD_SIZE = 1024 * 1024;

    /**
     * Encodes and writes a complete message to an output stream.
     *
     * <p>The encoded message consists of:</p>
     * <ol>
     *     <li>The message type code (1 byte).</li>
     *     <li>The payload length (4 bytes, big-endian).</li>
     *     <li>The payload data (variable length).</li>
     * </ol>
     *
     * <p>The output stream is flushed after the complete message is written.</p>
     *
     * @param message the message to encode and send
     * @param output the output stream used to write the encoded message
     * @throws IllegalArgumentException if the message or output stream is null
     * @throws IOException if the payload exceeds the maximum size
     *                     or an I/O error occurs while writing
     */
    public void write(Message message, OutputStream output)
            throws IOException {

        if (message == null) {
            throw new IllegalArgumentException(
                    "Message cannot be null"
            );
        }

        if (output == null) {
            throw new IllegalArgumentException(
                    "Output stream cannot be null"
            );
        }

        byte[] payload = message.getPayload();

        if (payload.length > MAX_PAYLOAD_SIZE) {
            throw new IOException(
                    "Payload exceeds maximum allowed size"
            );
        }

        DataOutputStream dataOutput = new DataOutputStream(output);

        dataOutput.writeByte(message.getType().getCode());

        dataOutput.writeInt(payload.length);

        dataOutput.write(payload);

        dataOutput.flush();
    }

    /**
     * Creates a stateful frame reader for a single input stream.
     *
     * <p>Unlike {@link #read(InputStream)}, this reader preserves partial
     * header and payload bytes when a read is interrupted by a timeout.
     * Reuse the same instance for every read from the same connection.</p>
     */
    public FrameReader newFrameReader() {
        return new FrameReader();
    }

    /**
     * Incremental reader whose state survives SocketTimeoutException.
     * It must not be shared between different input streams.
     */
    public static final class FrameReader {

        private final byte[] header = new byte[5];
        private int headerBytesRead;
        private byte[] payload;
        private int payloadBytesRead;
        private MessageType type;

        /**
         * Reads one complete frame, retaining all successfully read bytes
         * if the underlying stream times out before the frame is complete.
         *
         * @return the next message, or null on EOF before a new frame starts
         */
        public Message read(InputStream input) throws IOException {
            if (input == null) {
                throw new IllegalArgumentException("Input stream cannot be null");
            }

            while (headerBytesRead < header.length) {
                int count = input.read(
                        header,
                        headerBytesRead,
                        header.length - headerBytesRead
                );

                if (count == -1) {
                    if (headerBytesRead == 0) {
                        return null;
                    }
                    throw new java.io.EOFException("Incomplete message header");
                }

                if (count == 0) {
                    continue;
                }

                headerBytesRead += count;
            }

            if (type == null) {
                int typeCode = header[0] & 0xFF;
                try {
                    type = MessageType.fromCode(typeCode);
                } catch (IllegalArgumentException e) {
                    throw new IOException("Unknown message type: " + typeCode, e);
                }

                int payloadLength =
                        ((header[1] & 0xFF) << 24)
                        | ((header[2] & 0xFF) << 16)
                        | ((header[3] & 0xFF) << 8)
                        | (header[4] & 0xFF);

                if (payloadLength < 0 || payloadLength > MAX_PAYLOAD_SIZE) {
                    throw new IOException(
                            "Invalid payload length: " + payloadLength
                    );
                }

                payload = new byte[payloadLength];
            }

            while (payloadBytesRead < payload.length) {
                int count = input.read(
                        payload,
                        payloadBytesRead,
                        payload.length - payloadBytesRead
                );

                if (count == -1) {
                    throw new java.io.EOFException("Incomplete message payload");
                }

                if (count == 0) {
                    continue;
                }

                payloadBytesRead += count;
            }

            Message message = new Message(type, payload);
            reset();
            return message;
        }

        private void reset() {
            headerBytesRead = 0;
            payload = null;
            payloadBytesRead = 0;
            type = null;
        }
    }

    /**
     * Reads and decodes one complete message from an input stream.
     *
     * <p>The method reads the message type first, validates it,
     * then reads the payload length and the complete payload.</p>
     *
     * <p>If the end of the stream is reached before a new message
     * begins, the method returns null. If the stream ends while
     * reading the header or payload, an IOException is thrown.</p>
     *
     * @param input the input stream from which to read the message
     * @return the decoded message, or null if the end of the stream
     *         is reached before a new message begins
     * @throws IllegalArgumentException if the input stream is null
     * @throws IOException if the message type is unknown, the payload
     *                     length is invalid, the frame is incomplete,
     *                     or another I/O error occurs
     */
    public Message read(InputStream input) throws IOException {

        if (input == null) {
            throw new IllegalArgumentException(
                    "Input stream cannot be null"
            );
        }

        DataInputStream dataInput = new DataInputStream(input);

        // Read the first byte: message type.
        int typeCode = dataInput.read();

        // End of stream: no new message.
        if (typeCode == -1) {
            return null;
        }

        // Validate the message type immediately.
        MessageType type;

        try {
            type = MessageType.fromCode(typeCode);
        } catch (IllegalArgumentException e) {
            throw new IOException("Unknown message type: " + typeCode, e);
        }

        // Read the next 4 bytes: payload length (big-endian).
        int payloadLength = dataInput.readInt();

        // Validate the payload length.
        if (payloadLength < 0 || payloadLength > MAX_PAYLOAD_SIZE) {
            throw new IOException("Invalid payload length: " + payloadLength);
        }

        // Read the complete payload.
        byte[] payload = new byte[payloadLength];

        dataInput.readFully(payload);

        return new Message(type, payload);
    }
}
