
package com.encryptedlan.network.framing;

/**
 * Defines the types of messages exchanged between peers.
 *
 * <p>Each message type is associated with a unique numeric code
 * used by the framing protocol to identify the message.</p>
 *
 * <p>These codes are explicitly assigned and should remain stable
 * to ensure compatibility between communicating peers.</p>
 */
public enum MessageType {

    /**
     * Indicates an offer to transfer a file.
     */
    TRANSFER_OFFER(1),

    /**
     * Indicates that a file transfer offer has been accepted.
     */
    TRANSFER_ACCEPT(2),

    /**
     * Indicates that a file transfer offer has been rejected.
     */
    TRANSFER_REJECT(3),

    /**
     * Carries a chunk of file data.
     */
    FILE_CHUNK(4),

    /**
     * Indicates that a file transfer has been completed.
     */
    TRANSFER_COMPLETE(5),

    /**
     * Acknowledges the reception of a message or transfer data.
     */
    TRANSFER_ACK(6),

    /**
     * Indicates that an error occurred during a transfer.
     */
    TRANSFER_ERROR(7);

    /**
     * Numeric code associated with this message type.
     */
    private final int code;

    /**
     * Creates a message type with its associated numeric code.
     *
     * @param code the numeric code used by the framing protocol
     */
    MessageType(int code) {
        this.code = code;
    }

    /**
     * Returns the numeric code associated with this message type.
     *
     * @return the message type code
     */
    public int getCode() {
        return code;
    }

    /**
     * Retrieves a message type from its numeric code.
     *
     * @param code the numeric code to look up
     * @return the corresponding message type
     * @throws IllegalArgumentException if the code is unknown
     */
    public static MessageType fromCode(int code) {
        for (MessageType type : values()) {
            if (type.code == code) {
                return type;
            }
        }

        throw new IllegalArgumentException(
                "Unknown message type code: " + code
        );
    }
}
