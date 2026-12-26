package com.encryptedlan.crypto;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.SecureRandom;
import java.util.Objects;
import java.util.UUID;

public final class ChunkMetadata {
    private static final int PREFIX_SIZE = 4;
    private static final int NONCE_SIZE = 12;
    private static final int AAD_SIZE = 25;

    private static final SecureRandom RANDOM = new SecureRandom();
    private ChunkMetadata() {}

    public static byte[] generatePrefix() {
        byte[] prefix = new byte[PREFIX_SIZE];
        RANDOM.nextBytes(prefix);
        return prefix; }
    public static byte[] buildNonce( byte[] prefix, int chunkIndex) {

        if (prefix == null || prefix.length != PREFIX_SIZE) {
            throw new IllegalArgumentException("Invalid nonce prefix"); }

        if (chunkIndex < 0) {
            throw new IllegalArgumentException( "Invalid chunk index");}

        return ByteBuffer.allocate(NONCE_SIZE)
                .order(ByteOrder.BIG_ENDIAN)
                .put(prefix)
                .putLong(chunkIndex)
                .array(); }

    public static byte[] buildAAD( UUID transferId, int chunkIndex, boolean isLast) {
        Objects.requireNonNull(transferId);

        if (chunkIndex < 0) { throw new IllegalArgumentException("Invalid chunk index");}

        return ByteBuffer.allocate(AAD_SIZE)
                .order(ByteOrder.BIG_ENDIAN)
                .putLong(transferId.getMostSignificantBits())
                .putLong(transferId.getLeastSignificantBits())
                .putLong(chunkIndex)
                .put((byte) (isLast ? 1 : 0))
                .array();
    }
}