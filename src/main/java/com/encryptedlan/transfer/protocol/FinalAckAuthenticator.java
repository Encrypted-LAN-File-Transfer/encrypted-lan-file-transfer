package com.encryptedlan.transfer.protocol;

import com.encryptedlan.crypto.AesGcmChunkCipher;
import com.encryptedlan.crypto.CryptoException;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Objects;

/**
 * Per-transfer ACK authenticator for the PROPOSED v1 contract, not a session manager.
 * Keep exactly one instance per transfer and direction. The application owns its
 * lifetime and MUST use a fresh AES key for every transfer.
 * Receiver creation is permitted only for an already authenticated header.
 */
public final class FinalAckAuthenticator implements AutoCloseable {
    public static final int PAYLOAD_SIZE = 16 + 8 + 16;
    private static final byte[] ACK_DOMAIN = "ELAN-ACK\0".getBytes(StandardCharsets.US_ASCII);

    private final boolean receiver;
    private final byte[] nonce;
    private final byte[] metadata;
    private final byte[] aad;
    private SecretKey key;
    private byte[] cachedAck;
    private boolean verified;

    private FinalAckAuthenticator(TransferHeader header, SecretKey sessionKey, boolean receiver)
            throws CryptoException {
        Objects.requireNonNull(header, "Authenticated header is required.");
        Objects.requireNonNull(sessionKey, "Session key is required.");
        byte[] encoded = sessionKey.getEncoded();
        if (!"AES".equalsIgnoreCase(sessionKey.getAlgorithm()) || encoded == null || encoded.length != 32) {
            throw new IllegalArgumentException("AES-256 session key is required.");
        }
        byte[] copy = encoded.clone();
        try {
            this.key = new SecretKeySpec(copy, "AES");
        } finally {
            Arrays.fill(copy, (byte) 0);
        }
        this.receiver = receiver;
        // Chunks use nonnegative int indices expanded to long. This reserved counter is disjoint.
        this.nonce = ByteBuffer.allocate(12).put(header.noncePrefix()).putLong(Long.MIN_VALUE).array();
        this.metadata = ByteBuffer.allocate(24)
                .putLong(header.transferId().getMostSignificantBits())
                .putLong(header.transferId().getLeastSignificantBits())
                .putLong(header.chunkCount()).array();
        try {
            byte[] headerHash = MessageDigest.getInstance("SHA-256")
                    .digest(TransferHeaderCodec.signingBytes(header));
            this.aad = ByteBuffer.allocate(ACK_DOMAIN.length + 1 + metadata.length + headerHash.length)
                    .put(ACK_DOMAIN).put((byte) TransferHeader.VERSION).put(metadata).put(headerHash).array();
        } catch (NoSuchAlgorithmException e) {
            this.key = null;
            throw new CryptoException("Unable to initialize final ACK authentication.", e);
        }
    }

    public static FinalAckAuthenticator forReceiver(TransferHeader authenticatedHeader, SecretKey key)
            throws CryptoException {
        return new FinalAckAuthenticator(authenticatedHeader, key, true);
    }

    public static FinalAckAuthenticator forSender(TransferHeader sentHeader, SecretKey key)
            throws CryptoException {
        return new FinalAckAuthenticator(sentHeader, key, false);
    }

    /**
     * M7 MUST call only AFTER its publication operation succeeds, including for an empty file.
     * This class cannot prove filesystem publication. It never opens or republishes files.
     * Retries return the same cached bytes; they do not run GCM encryption again.
     */
    public synchronized byte[] createAfterPublication() throws CryptoException {
        requireOpen();
        if (!receiver) {
            throw new CryptoException("Only the receiver can create a final ACK.");
        }
        if (cachedAck == null) {
            try {
                byte[] tag = new AesGcmChunkCipher().encryptChunk(key, nonce, aad, new byte[0]);
                cachedAck = ByteBuffer.allocate(PAYLOAD_SIZE).put(metadata).put(tag).array();
            } catch (CryptoException e) {
                // Do not retry encryption with a nonce whose operation has already been attempted.
                close();
                throw e;
            }
        }
        return cachedAck.clone();
    }

    /**
     * Returns true for the first valid ACK, false for an identical authenticated duplicate.
     * M7 may transition the sender to COMPLETED only on true. Invalid ACKs throw and
     * never change the success flag. Timeouts/retry limits belong to the coordinator.
     */
    public synchronized boolean verify(byte[] payload) throws CryptoException {
        requireOpen();
        if (receiver) {
            throw new CryptoException("Only the sender can verify a final ACK.");
        }
        if (payload == null || payload.length != PAYLOAD_SIZE) {
            throw new CryptoException("Invalid final ACK length.");
        }
        byte[] snapshot = payload.clone();
        if (!MessageDigest.isEqual(metadata, Arrays.copyOf(snapshot, metadata.length))) {
            throw new CryptoException("Final ACK does not match the transfer.");
        }
        if (verified) {
            if (!MessageDigest.isEqual(cachedAck, snapshot)) {
                throw new CryptoException("Conflicting final ACK.");
            }
            return false;
        }
        new AesGcmChunkCipher().decryptChunk(key, nonce, aad,
                Arrays.copyOfRange(snapshot, metadata.length, snapshot.length));
        verified = true;
        cachedAck = snapshot;
        return true;
    }

    private void requireOpen() throws CryptoException {
        if (key == null) {
            throw new CryptoException("Final ACK context is closed.");
        }
    }

    /** Releases this object's key reference; Java/provider memory wiping is not guaranteed. */
    @Override
    public synchronized void close() {
        key = null;
        cachedAck = null;
    }
}
