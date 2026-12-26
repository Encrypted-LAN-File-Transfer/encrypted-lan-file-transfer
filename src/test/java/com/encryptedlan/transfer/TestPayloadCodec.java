package com.encryptedlan.transfer;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;

/** The formats agreed in issue #63, for tests only. To be replaced by the M2 codecs. */
final class TestPayloadCodec implements ReceivePayloadCodec, SendPayloadCodec {

    static byte[] idBytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits())
                .putLong(id.getLeastSignificantBits()).array();
    }

    /** The code of a reject or error payload. */
    static int codeOf(byte[] payload) {
        return ByteBuffer.wrap(payload).getInt(16);
    }

    @Override
    public byte[] encodeAccept(UUID id) {
        return idBytes(id);
    }

    @Override
    public byte[] encodeReject(UUID id, int reasonCode) {
        return ByteBuffer.allocate(20).put(idBytes(id)).putInt(reasonCode).array();
    }

    @Override
    public byte[] encodeError(UUID id, int errorCode, String message) {
        byte[] text = message.getBytes(StandardCharsets.UTF_8);
        return ByteBuffer.allocate(24 + text.length).put(idBytes(id)).putInt(errorCode)
                .putInt(text.length).put(text).array();
    }

    @Override
    public byte[] encodeChunk(UUID id, int index, byte[] encrypted) {
        return ByteBuffer.allocate(20 + encrypted.length).put(idBytes(id)).putInt(index)
                .put(encrypted).array();
    }

    @Override
    public byte[] encodeComplete(UUID id) {
        return idBytes(id);
    }

    @Override
    public UUID decodeAccept(byte[] payload) throws IOException {
        return decodeOnlyId(payload);
    }

    @Override
    public UUID decodeComplete(byte[] payload) throws IOException {
        return decodeOnlyId(payload);
    }

    @Override
    public Reject decodeReject(byte[] payload) throws IOException {
        require(payload.length == 20);
        ByteBuffer buffer = ByteBuffer.wrap(payload);
        UUID id = readId(buffer);
        int reason = buffer.getInt();
        require(reason == 1 || reason == 2);
        return new Reject(id, reason);
    }

    @Override
    public FileChunk decodeChunk(byte[] payload) throws IOException {
        require(payload.length > 36);
        ByteBuffer buffer = ByteBuffer.wrap(payload);
        UUID id = readId(buffer);
        int index = buffer.getInt();
        return new FileChunk(id, index, Arrays.copyOfRange(payload, 20, payload.length));
    }

    @Override
    public TransferError decodeError(byte[] payload) throws IOException {
        require(payload.length >= 24);
        ByteBuffer buffer = ByteBuffer.wrap(payload);
        UUID id = readId(buffer);
        int code = buffer.getInt();
        require(code >= 1 && code <= 4 && buffer.getInt() == buffer.remaining());
        return new TransferError(id, code);
    }

    private static UUID decodeOnlyId(byte[] payload) throws IOException {
        require(payload.length == 16);
        return readId(ByteBuffer.wrap(payload));
    }

    private static UUID readId(ByteBuffer buffer) {
        return new UUID(buffer.getLong(), buffer.getLong());
    }

    private static void require(boolean valid) throws IOException {
        if (!valid) {
            throw new IOException("Invalid payload");
        }
    }
}
