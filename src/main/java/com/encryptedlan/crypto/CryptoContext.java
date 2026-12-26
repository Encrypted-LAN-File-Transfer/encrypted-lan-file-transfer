package com.encryptedlan.crypto;

import javax.crypto.SecretKey;
import java.util.Objects;

public final class CryptoContext {

    private final SecretKey key;
    private final byte[] noncePrefix;
    private final long fileSize;
    private final int chunkSize;
    public CryptoContext( SecretKey key, byte[] noncePrefix, long fileSize, int chunkSize) {
        this.key = Objects.requireNonNull(key);
        if (noncePrefix == null || noncePrefix.length != 4) {
            throw new IllegalArgumentException("Nonce prefix must contain 4 bytes");
        }

        if (fileSize < 0 || chunkSize <= 0) {
            throw new IllegalArgumentException("Invalid file or chunk size");
        }

        this.noncePrefix = noncePrefix.clone();
        this.fileSize = fileSize;
        this.chunkSize = chunkSize;

        if (getChunkCount() > (long) Integer.MAX_VALUE + 1) {
            throw new IllegalArgumentException("Too many chunks");
        }
    }

    public SecretKey getKey() {
        return key;
    }

    public byte[] getNoncePrefix() {
        return noncePrefix.clone();
    }

    public long getFileSize() {
        return fileSize;
    }

    public int getChunkSize() {
        return chunkSize;
    }

    public long getChunkCount() {
        return fileSize / chunkSize
                + (fileSize % chunkSize == 0 ? 0 : 1);
    }

    public void validateIndex(int chunkIndex) {
        if (chunkIndex < 0 || chunkIndex >= getChunkCount()) {
            throw new IllegalArgumentException("Invalid chunk index");}
    }

    public boolean isLast(int chunkIndex) {
        validateIndex(chunkIndex);
        return chunkIndex == getChunkCount() - 1;
    }

    public int expectedChunkSize(int chunkIndex) {
        validateIndex(chunkIndex);
        long offset = (long) chunkIndex * chunkSize;
        return (int) Math.min(chunkSize, fileSize - offset);
    }
}