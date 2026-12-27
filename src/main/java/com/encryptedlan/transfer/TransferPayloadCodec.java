package com.encryptedlan.transfer;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Objects;
import java.util.UUID;

/**
 * Binary payload codec shared by the M7 sender and receiver.
 *
 * <p>All numeric fields are big-endian. UUIDs are encoded as their two
 * 64-bit components. This class handles application payloads only; the
 * five-byte TCP frame header remains the responsibility of MessageCodec.</p>
 */
public final class TransferPayloadCodec implements SendPayloadCodec, ReceivePayloadCodec {

    private static final int UUID_SIZE = 16;
    private static final int INT_SIZE = Integer.BYTES;
    private static final int CHUNK_PREFIX_SIZE = UUID_SIZE + INT_SIZE;
    private static final int ERROR_PREFIX_SIZE = UUID_SIZE + 2 * INT_SIZE;

    private static final int MAX_PAYLOAD_SIZE = 1_048_576;
    private static final int MIN_ENCRYPTED_CHUNK_SIZE = 17; // at least 1 data byte + GCM tag
    private static final int MAX_ENCRYPTED_CHUNK_SIZE = MAX_PAYLOAD_SIZE - CHUNK_PREFIX_SIZE;
    private static final int MAX_ERROR_MESSAGE_SIZE = 1_024;

    private static final int MIN_REJECT_CODE = REJECT_BY_USER;
    private static final int MAX_REJECT_CODE = REJECT_INVALID_OFFER;
    private static final int MIN_ERROR_CODE = ERROR_CANCELLED;
    private static final int MAX_ERROR_CODE = ERROR_FILE;

    @Override
    public byte[] encodeAccept(UUID transferId) {
        return encodeOnlyId(transferId);
    }

    @Override
    public UUID decodeAccept(byte[] payload) throws IOException {
        return decodeOnlyId(payload, "TRANSFER_ACCEPT");
    }

    @Override
    public byte[] encodeComplete(UUID transferId) {
        return encodeOnlyId(transferId);
    }

    @Override
    public UUID decodeComplete(byte[] payload) throws IOException {
        return decodeOnlyId(payload, "TRANSFER_COMPLETE");
    }

    @Override
    public byte[] encodeReject(UUID transferId, int reasonCode) {
        requireUuid(transferId);
        requireCode(reasonCode, MIN_REJECT_CODE, MAX_REJECT_CODE, "reject reason");
        return ByteBuffer.allocate(UUID_SIZE + INT_SIZE)
                .order(ByteOrder.BIG_ENDIAN)
                .putLong(transferId.getMostSignificantBits())
                .putLong(transferId.getLeastSignificantBits())
                .putInt(reasonCode)
                .array();
    }

    @Override
    public Reject decodeReject(byte[] payload) throws IOException {
        requireExactLength(payload, UUID_SIZE + INT_SIZE, "TRANSFER_REJECT");
        ByteBuffer buffer = ByteBuffer.wrap(payload).order(ByteOrder.BIG_ENDIAN);
        UUID transferId = readUuid(buffer);
        int reasonCode = buffer.getInt();
        requireDecodedCode(reasonCode, MIN_REJECT_CODE, MAX_REJECT_CODE,
                "Unknown reject reason code: ");
        return new Reject(transferId, reasonCode);
    }

    @Override
    public byte[] encodeChunk(UUID transferId, int index, byte[] encrypted) {
        requireUuid(transferId);
        if (index < 0) {
            throw new IllegalArgumentException("Chunk index cannot be negative");
        }
        if (encrypted == null
                || encrypted.length < MIN_ENCRYPTED_CHUNK_SIZE
                || encrypted.length > MAX_ENCRYPTED_CHUNK_SIZE) {
            throw new IllegalArgumentException("Invalid encrypted chunk length");
        }

        return ByteBuffer.allocate(CHUNK_PREFIX_SIZE + encrypted.length)
                .order(ByteOrder.BIG_ENDIAN)
                .putLong(transferId.getMostSignificantBits())
                .putLong(transferId.getLeastSignificantBits())
                .putInt(index)
                .put(encrypted)
                .array();
    }

    @Override
    public FileChunk decodeChunk(byte[] payload) throws IOException {
        if (payload == null
                || payload.length < CHUNK_PREFIX_SIZE + MIN_ENCRYPTED_CHUNK_SIZE
                || payload.length > MAX_PAYLOAD_SIZE) {
            throw new IOException("Invalid FILE_CHUNK payload length");
        }

        ByteBuffer buffer = ByteBuffer.wrap(payload).order(ByteOrder.BIG_ENDIAN);
        UUID transferId = readUuid(buffer);
        int index = buffer.getInt();
        if (index < 0) {
            throw new IOException("Negative FILE_CHUNK index");
        }

        byte[] encrypted = Arrays.copyOfRange(
                payload, CHUNK_PREFIX_SIZE, payload.length);
        return new FileChunk(transferId, index, encrypted);
    }

    @Override
    public byte[] encodeError(UUID transferId, int errorCode, String message) {
        requireUuid(transferId);
        requireCode(errorCode, MIN_ERROR_CODE, MAX_ERROR_CODE, "error code");
        byte[] messageBytes = encodeUtf8(message);
        if (messageBytes.length > MAX_ERROR_MESSAGE_SIZE) {
            throw new IllegalArgumentException("Error message exceeds 1024 UTF-8 bytes");
        }

        return ByteBuffer.allocate(ERROR_PREFIX_SIZE + messageBytes.length)
                .order(ByteOrder.BIG_ENDIAN)
                .putLong(transferId.getMostSignificantBits())
                .putLong(transferId.getLeastSignificantBits())
                .putInt(errorCode)
                .putInt(messageBytes.length)
                .put(messageBytes)
                .array();
    }

    @Override
    public TransferError decodeError(byte[] payload) throws IOException {
        if (payload == null || payload.length < ERROR_PREFIX_SIZE
                || payload.length > ERROR_PREFIX_SIZE + MAX_ERROR_MESSAGE_SIZE) {
            throw new IOException("Invalid TRANSFER_ERROR payload length");
        }

        ByteBuffer buffer = ByteBuffer.wrap(payload).order(ByteOrder.BIG_ENDIAN);
        UUID transferId = readUuid(buffer);
        int errorCode = buffer.getInt();
        requireDecodedCode(errorCode, MIN_ERROR_CODE, MAX_ERROR_CODE,
                "Unknown error code: ");

        int messageLength = buffer.getInt();
        if (messageLength < 0 || messageLength > MAX_ERROR_MESSAGE_SIZE
                || messageLength != buffer.remaining()) {
            throw new IOException("Invalid TRANSFER_ERROR message length");
        }

        byte[] messageBytes = new byte[messageLength];
        buffer.get(messageBytes);
        decodeUtf8(messageBytes);
        return new TransferError(transferId, errorCode);
    }

    private static byte[] encodeOnlyId(UUID transferId) {
        requireUuid(transferId);
        return ByteBuffer.allocate(UUID_SIZE)
                .order(ByteOrder.BIG_ENDIAN)
                .putLong(transferId.getMostSignificantBits())
                .putLong(transferId.getLeastSignificantBits())
                .array();
    }

    private static UUID decodeOnlyId(byte[] payload, String type) throws IOException {
        requireExactLength(payload, UUID_SIZE, type);
        return readUuid(ByteBuffer.wrap(payload).order(ByteOrder.BIG_ENDIAN));
    }

    private static UUID readUuid(ByteBuffer buffer) {
        return new UUID(buffer.getLong(), buffer.getLong());
    }

    private static void requireUuid(UUID transferId) {
        if (transferId == null) {
            throw new IllegalArgumentException("Transfer ID cannot be null");
        }
    }

    private static void requireCode(int code, int min, int max, String description) {
        if (code < min || code > max) {
            throw new IllegalArgumentException("Invalid " + description + ": " + code);
        }
    }

    private static void requireDecodedCode(int code, int min, int max, String message)
            throws IOException {
        if (code < min || code > max) {
            throw new IOException(message + code);
        }
    }

    private static void requireExactLength(byte[] payload, int expected, String type)
            throws IOException {
        if (payload == null || payload.length != expected) {
            throw new IOException("Invalid " + type + " payload length");
        }
    }

    private static byte[] encodeUtf8(String value) {
        if (value == null) {
            throw new IllegalArgumentException("Error message cannot be null");
        }
        try {
            ByteBuffer encoded = StandardCharsets.UTF_8.newEncoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .encode(CharBuffer.wrap(value));
            byte[] result = new byte[encoded.remaining()];
            encoded.get(result);
            return result;
        } catch (CharacterCodingException e) {
            throw new IllegalArgumentException("Error message is not valid Unicode", e);
        }
    }

    private static String decodeUtf8(byte[] value) throws IOException {
        Objects.requireNonNull(value);
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(value))
                    .toString();
        } catch (CharacterCodingException e) {
            throw new IOException("Malformed UTF-8 in TRANSFER_ERROR", e);
        }
    }
}
