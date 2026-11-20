package com.encryptedlan.crypto;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Objects;
import java.util.UUID;

/**
 * PROPOSED chunk format for M2/M3/M4/M7 review, not an approved wire contract.
 * Matches M4's proposal in issue #38: nonce = 4-byte transfer prefix followed
 * by an 8-byte big-endian index. AAD = UUID (16 bytes), index (8 bytes), then
 * last-chunk flag (1 byte, 0 or 1). A nonnegative 4-byte network index is widened
 * to a long for the cryptographic encoding; FILE_CHUNK keeps its existing layout.
 *
 * <p>The sender generates the prefix once per transfer using SecureRandom and
 * conveys it in authenticated session metadata. A fresh AES key per transfer
 * is still REQUIRED; a random prefix does not make key/nonce reuse safe.
 * ACKs need a separately agreed nonce/domain. This M3 draft helper can be
 * replaced by M4's planned ChunkMetadata once its API is available.
 */
public final class ChunkCryptoFormat {
    public static final int NONCE_PREFIX_BYTES = 4;
    public static final int NONCE_BYTES = 12;
    public static final int AAD_BYTES = 25;
    public static final int TAG_BYTES = 16;
    // Current M2 payload limit minus UUID + int index + GCM tag.
    public static final int MAX_PLAINTEXT_CHUNK_BYTES = 1024 * 1024 - 20 - TAG_BYTES;

    private ChunkCryptoFormat() {
    }

    public static byte[] nonce(byte[] noncePrefix, int chunkIndex) {
        Objects.requireNonNull(noncePrefix, "Nonce prefix must not be null.");
        if (noncePrefix.length != NONCE_PREFIX_BYTES) {
            throw new IllegalArgumentException("Nonce prefix must contain exactly 4 bytes.");
        }
        requireNonnegativeIndex(chunkIndex);
        return ByteBuffer.allocate(NONCE_BYTES).order(ByteOrder.BIG_ENDIAN)
                .put(noncePrefix).putLong(chunkIndex).array();
    }

    public static byte[] aad(UUID transferId, int chunkIndex, boolean lastChunk) {
        Objects.requireNonNull(transferId, "Transfer ID must not be null.");
        requireNonnegativeIndex(chunkIndex);
        return ByteBuffer.allocate(AAD_BYTES).order(ByteOrder.BIG_ENDIAN)
                .putLong(transferId.getMostSignificantBits())
                .putLong(transferId.getLeastSignificantBits())
                .putLong(chunkIndex).put((byte) (lastChunk ? 1 : 0)).array();
    }

    private static void requireNonnegativeIndex(int chunkIndex) {
        if (chunkIndex < 0) {
            throw new IllegalArgumentException("Chunk index must be nonnegative.");
        }
    }
}
