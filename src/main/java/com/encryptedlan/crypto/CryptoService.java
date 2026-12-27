package com.encryptedlan.crypto;

import javax.crypto.SecretKey;
import java.util.UUID;

public interface CryptoService {
    void initContext( UUID transferId, SecretKey key, byte[] noncePrefix, long fileSize, int chunkSize
    ) throws CryptoException;

    byte[] encryptChunk( UUID transferId, int chunkIndex, byte[] plain ) throws CryptoException;

    byte[] decryptChunk(
            UUID transferId,
            int chunkIndex,
            byte[] encrypted
    ) throws CryptoException;

    void removeContext(UUID transferId);
}