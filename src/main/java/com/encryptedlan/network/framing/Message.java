
package com.encryptedlan.network.framing;

import java.util.Objects;

/**
 * Represents a message exchanged between two peers.
 *
 * <p>A message consists of a message type and a byte array containing
 * its payload.</p>
 *
 * <p>This class protects its internal payload by creating defensive
 * copies when the message is constructed and when the payload is
 * retrieved. This prevents external modifications to the internal data.</p>
 */
public class Message {

    /**
     * The type identifying the message.
     */
    private final MessageType type;

    /**
     * The binary data carried by the message.
     */
    private final byte[] payload;

    /**
     * Creates a message with the specified type and payload.
     *
     * <p>The payload is cloned to prevent external modifications
     * from affecting the message's internal data.</p>
     *
     * @param type the type identifying the message
     * @param payload the binary data carried by the message
     * @throws NullPointerException if the type or payload is null
     */
    public Message(MessageType type, byte[] payload) {
        this.type = Objects.requireNonNull(type, "Message type cannot be null");
        this.payload = Objects.requireNonNull(payload, "Payload cannot be null").clone();
    }

    /**
     * Returns the type of this message.
     *
     * @return the message type
     */
    public MessageType getType() {
        return type;
    }

    /**
     * Returns a copy of the message payload.
     *
     * <p>A defensive copy is returned so that modifications to the
     * returned array cannot affect the message's internal payload.</p>
     *
     * @return a copy of the payload
     */
    public byte[] getPayload() {
        return payload.clone();
    }
}
