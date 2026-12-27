package com.encryptedlan.crypto;

import javax.crypto.SecretKey;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class CryptoServiceImpl implements CryptoService {

    private static final int TAG_SIZE = 16;
    private final AesGcmChunkCipher cipher = new AesGcmChunkCipher();
    private final Map<UUID, TransferState> contexts = new ConcurrentHashMap<>();

    private static final class TransferState {
        private final CryptoContext context;
        private final Set<Integer> encryptedIndexes = new HashSet<>();
        private boolean closed;
        private TransferState(CryptoContext context) { this.context = context;}
    }

    @Override
    public void initContext( UUID transferId, SecretKey key, byte[] noncePrefix, long fileSize, int chunkSize
    ) throws CryptoException {

        if (transferId == null || key == null) {
            throw new CryptoException("Missing transfer ID or AES key");
        }

        byte[] encodedKey = key.getEncoded();
        if (!"AES".equalsIgnoreCase(key.getAlgorithm()) || encodedKey == null  || encodedKey.length != 32) {
            throw new CryptoException( "AES-256 key required");
        }

        try {
            CryptoContext context = new CryptoContext(
                    key, noncePrefix, fileSize, chunkSize );

            if (contexts.putIfAbsent( transferId, new TransferState(context)) != null) {

                throw new CryptoException(
                        "Context already exists");
            }

        } catch (IllegalArgumentException e) {
            throw new CryptoException( "Invalid cryptographic context", e);
        }
    }

    @Override
    public byte[] encryptChunk( UUID transferId, int chunkIndex, byte[] plain
    ) throws CryptoException {

        TransferState state = requireState(transferId);
        synchronized (state) {
            ensureOpen(state);
            CryptoContext context = state.context;
            int expectedSize = expectedSize(context, chunkIndex);
            if (plain == null || plain.length != expectedSize) {
                throw new CryptoException(
                        "Invalid plaintext chunk size");
            }

            byte[] nonce = ChunkMetadata.buildNonce( context.getNoncePrefix(), chunkIndex );

            byte[] aad = ChunkMetadata.buildAAD(
                    transferId,
                    chunkIndex,
                    context.isLast(chunkIndex)
            );

            if (!state.encryptedIndexes.add(chunkIndex)) {
                throw new CryptoException(
                        "Nonce reuse is forbidden");
            }

            return cipher.encryptChunk( context.getKey(), nonce, aad, plain);} }

    @Override
    public byte[] decryptChunk(
            UUID transferId,
            int chunkIndex,
            byte[] encrypted
    ) throws CryptoException {

        TransferState state = requireState(transferId);

        synchronized (state) {
            ensureOpen(state);
            CryptoContext context = state.context;
            int expectedSize = expectedSize(context, chunkIndex);
            if (encrypted == null
                    || encrypted.length != (long) expectedSize + TAG_SIZE) {

                throw new CryptoException(
                        "Invalid encrypted chunk size");
            }

            byte[] nonce = ChunkMetadata.buildNonce(
                    context.getNoncePrefix(),
                    chunkIndex
            );

            byte[] aad = ChunkMetadata.buildAAD(
                    transferId,
                    chunkIndex,
                    context.isLast(chunkIndex)
            );

            return cipher.decryptChunk(
                    context.getKey(),
                    nonce,
                    aad,
                    encrypted
            );
        }
    }

    @Override
    public void removeContext(UUID transferId) {
        if (transferId == null) {
            return;
        }

        TransferState state = contexts.get(transferId);

        if (state != null) {
            synchronized (state) {
                state.closed = true;
                contexts.remove(transferId, state);
                state.encryptedIndexes.clear();
            }
        }
    }

    private TransferState requireState(UUID transferId)
            throws CryptoException {

        if (transferId == null) {
            throw new CryptoException(
                    "Missing transfer ID");
        }
        TransferState state = contexts.get(transferId);
        if (state == null) {
            throw new CryptoException(
                    "Unknown transfer: " + transferId);
        }

        return state;
    }

    private void ensureOpen(TransferState state)
            throws CryptoException {

        if (state.closed) {
            throw new CryptoException("Transfer context is closed");}
    }

    private int expectedSize(
            CryptoContext context,
            int chunkIndex
    ) throws CryptoException {

        try {
            return context.expectedChunkSize(chunkIndex);

        } catch (IllegalArgumentException e) {
            throw new CryptoException(
                    "Invalid chunk index", e);
        }
    }
}