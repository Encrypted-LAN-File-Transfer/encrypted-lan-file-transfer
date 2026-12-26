package com.encryptedlan.crypto;

import javax.crypto.SecretKey;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
/** TESTS UNIQUEMENT : aucun chiffrement, les données restent en clair. */
public final class StubCryptoService implements CryptoService {
    private static final int TAG_SIZE = 16;
    private final Map<UUID, CryptoContext> contexts = new ConcurrentHashMap<>();

    @Override
    public void initContext(UUID id, SecretKey key, byte[] prefix, long fileSize, int chunkSize)
            throws CryptoException {
        if (id == null) throw new CryptoException("Missing transfer ID");
        CryptoContext context;
        try {
            context = new CryptoContext(key, prefix, fileSize, chunkSize);
        } catch (IllegalArgumentException e) {
            throw new CryptoException("Invalid cryptographic context", e);
        }
        if (contexts.putIfAbsent(id, context) != null) {
            throw new CryptoException("Context already exists");
        }
    }

    @Override
    public byte[] encryptChunk(UUID id, int index, byte[] plain) throws CryptoException {
        check(id, index, plain, 0);
        byte[] out = new byte[plain.length + TAG_SIZE]; // faux tag rempli de zéros
        System.arraycopy(plain, 0, out, 0, plain.length);
        return out;
    }

    @Override
    public byte[] decryptChunk(UUID id, int index, byte[] encrypted) throws CryptoException {
        check(id, index, encrypted, TAG_SIZE);
        byte[] out = new byte[encrypted.length - TAG_SIZE];
        System.arraycopy(encrypted, 0, out, 0, out.length);
        return out;
    }

    @Override
    public void removeContext(UUID id) {
        if (id != null) contexts.remove(id);
    }

    private void check(UUID id, int index, byte[] data, int overhead) throws CryptoException {
        CryptoContext c = id == null ? null : contexts.get(id);
        if (c == null) throw new CryptoException("Unknown transfer");
        if (index < 0 || index >= c.getChunkCount() || data == null
                || data.length != c.expectedChunkSize(index) + overhead) {
            throw new CryptoException("Invalid chunk");
        }
    }
}