package com.encryptedlan.crypto;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

/**
 * Local receiving-side integration PROPOSAL for M4/M7 review.
 * This is not the agreed CryptoService interface and is not wired to transport.
 *
 * <p>The caller must authenticate the sender and transfer metadata, unwrap a
 * fresh per-transfer AES key, and perform offer replay checks BEFORE registering.
 * This class does not implement that handshake, peer lookup or offer replay cache.
 * Sessions are looked up by transfer UUID, not a peer-wide reused AES key.
 *
 * <p>Only fully authenticated plaintext is returned. A bad chunk invalidates its
 * session; the caller must fail/close the M7 transfer and remove the session.
 * There is no retry/resume policy. Methods are synchronized to serialize state
 * changes; the underlying M4 cipher creates a local Cipher per operation.
 */
public final class IncomingChunkCrypto implements AutoCloseable {
    private final Map<UUID, Session> sessions = new HashMap<>();
    private final int maxSessions;
    private final AesGcmChunkCipher cipher = new AesGcmChunkCipher();
    private boolean closed;

    /** The application supplies its session quota; no global default is assumed. */
    public IncomingChunkCrypto(int maxSessions) {
        if (maxSessions <= 0) {
            throw new IllegalArgumentException("Session limit must be positive.");
        }
        this.maxSessions = maxSessions;
    }

    /**
     * Installs an already authenticated transfer's key, 4-byte nonce prefix and
     * signed file metadata. The sender generates the prefix once per transfer;
     * both peers use the SAME authenticated prefix. Its transport location still
     * needs M2/M3/M4/M7 agreement. Key material and prefix are copied; caller-owned
     * inputs are not modified. The sender must use fixed-size chunks except the
     * last, with the proposed ChunkCryptoFormat.
     */
    public synchronized void registerSession(UUID transferId, SecretKey key,
            byte[] noncePrefix, long fileSize, int chunkSize) throws CryptoException {
        requireOpen();
        Objects.requireNonNull(transferId, "Transfer ID must not be null.");
        Objects.requireNonNull(key, "Session key must not be null.");
        Objects.requireNonNull(noncePrefix, "Nonce prefix must not be null.");
        if (noncePrefix.length != ChunkCryptoFormat.NONCE_PREFIX_BYTES) {
            throw new IllegalArgumentException("Nonce prefix must contain exactly 4 bytes.");
        }
        if (fileSize < 0 || chunkSize <= 0
                || chunkSize > ChunkCryptoFormat.MAX_PLAINTEXT_CHUNK_BYTES) {
            throw new IllegalArgumentException("Invalid file or chunk size.");
        }
        long chunkCount = fileSize / chunkSize + (fileSize % chunkSize == 0 ? 0 : 1);
        if (chunkCount > (long) Integer.MAX_VALUE + 1) {
            throw new IllegalArgumentException("Too many chunks for a nonnegative int index.");
        }
        if (sessions.containsKey(transferId)) {
            throw new CryptoException("A crypto session already exists for this transfer.");
        }
        if (sessions.size() >= maxSessions) {
            throw new CryptoException("Incoming crypto session limit reached.");
        }
        byte[] encoded = key.getEncoded();
        if (!"AES".equalsIgnoreCase(key.getAlgorithm()) || encoded == null || encoded.length != 32) {
            throw new IllegalArgumentException("An encodable AES-256 session key is required.");
        }
        sessions.put(transferId, new Session(encoded.clone(), noncePrefix.clone(),
                fileSize, chunkSize, chunkCount));
    }

    /**
     * Authenticates/decrypts a ciphertext-with-tag before returning plaintext.
     * M7 may call receiveChunk only after this method returns successfully.
     * Invalid indices, lengths, tags and repeated/out-of-order chunks fail closed.
     */
    public synchronized byte[] decryptChunk(UUID transferId, int chunkIndex,
            byte[] encrypted) throws CryptoException {
        Session session = requireSession(transferId);
        Objects.requireNonNull(encrypted, "Encrypted chunk must not be null.");
        if (session.failed) {
            throw new CryptoException("Crypto session has failed.");
        }
        try {
            if (chunkIndex < 0 || chunkIndex != session.nextChunk
                    || session.nextChunk >= session.chunkCount) {
                throw new CryptoException("Unexpected or repeated chunk index.");
            }
            int expectedBytes = (int) Math.min(session.chunkSize,
                    session.fileSize - session.nextChunk * session.chunkSize);
            if (encrypted.length != expectedBytes + ChunkCryptoFormat.TAG_BYTES) {
                throw new CryptoException("Encrypted chunk has an invalid length.");
            }
            boolean last = session.nextChunk == session.chunkCount - 1;
            byte[] plaintext = cipher.decryptChunk(new SecretKeySpec(session.key, "AES"),
                    ChunkCryptoFormat.nonce(session.noncePrefix, chunkIndex),
                    ChunkCryptoFormat.aad(transferId, chunkIndex, last), encrypted);
            if (plaintext.length != expectedBytes) {
                Arrays.fill(plaintext, (byte) 0);
                throw new CryptoException("Decrypted chunk has an invalid length.");
            }
            session.nextChunk++;
            return plaintext;
        } catch (CryptoException failure) {
            session.invalidate();
            throw failure;
        }
    }

    /** Counts authenticated chunks only; file publication/final ACK belong to M7. */
    public synchronized boolean isComplete(UUID transferId) throws CryptoException {
        Session session = requireSession(transferId);
        return !session.failed && session.nextChunk == session.chunkCount;
    }

    public synchronized void removeSession(UUID transferId) {
        Objects.requireNonNull(transferId, "Transfer ID must not be null.");
        Session removed = sessions.remove(transferId);
        if (removed != null) {
            removed.invalidate();
        }
    }

    /** Clears owned key arrays; JVM/provider temporary copies cannot be guaranteed erased. */
    @Override
    public synchronized void close() {
        sessions.values().forEach(Session::invalidate);
        sessions.clear();
        closed = true;
    }

    private Session requireSession(UUID transferId) throws CryptoException {
        requireOpen();
        Objects.requireNonNull(transferId, "Transfer ID must not be null.");
        Session session = sessions.get(transferId);
        if (session == null) {
            throw new CryptoException("No crypto session for this transfer.");
        }
        return session;
    }

    private void requireOpen() throws CryptoException {
        if (closed) {
            throw new CryptoException("Incoming chunk crypto is closed.");
        }
    }

    private static final class Session {
        private final byte[] key;
        private final byte[] noncePrefix;
        private final long fileSize;
        private final int chunkSize;
        private final long chunkCount;
        private long nextChunk;
        private boolean failed;

        private Session(byte[] key, byte[] noncePrefix, long fileSize, int chunkSize, long chunkCount) {
            this.key = key;
            this.noncePrefix = noncePrefix;
            this.fileSize = fileSize;
            this.chunkSize = chunkSize;
            this.chunkCount = chunkCount;
        }

        private void invalidate() {
            Arrays.fill(key, (byte) 0);
            failed = true;
        }
    }
}
