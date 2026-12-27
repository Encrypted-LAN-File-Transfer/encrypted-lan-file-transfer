package com.encryptedlan.transfer.protocol;

import com.encryptedlan.transfer.SafeFileName;
import com.encryptedlan.transfer.TransferException;

import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable metadata for the signed-offer v1 byte contract approved in issue #63.
 * See docs/integration/m3-crypto-contract-proposal.md for approvals and integration status.
 * Constructing or decoding this object does not authenticate it.
 */
public final class TransferHeader {
    public static final int VERSION = 1;
    public static final int CHUNK_SIZE = 65_536;
    public static final int RSA_BYTES = 384;

    private final UUID transferId;
    private final String fileName;
    private final long fileSize;
    private final Instant signedAt;
    private final String senderFingerprint;
    private final String recipientFingerprint;
    private final byte[] noncePrefix;
    private final byte[] wrappedKey;

    public TransferHeader(UUID transferId, String fileName, long fileSize, int chunkSize,
                          Instant signedAt, String senderFingerprint,
                          String recipientFingerprint, byte[] noncePrefix, byte[] wrappedKey) {
        this.transferId = Objects.requireNonNull(transferId, "Transfer ID is required.");
        Objects.requireNonNull(fileName, "File name is required.");
        try {
            // Reject rather than silently normalize: the signed bytes must have one representation.
            if (!SafeFileName.validate(fileName).equals(fileName)) {
                throw new IllegalArgumentException("File name must already be NFC normalized.");
            }
            StandardCharsets.UTF_8.newEncoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .encode(CharBuffer.wrap(fileName));
        } catch (TransferException | CharacterCodingException e) {
            throw new IllegalArgumentException("Invalid signed file name.", e);
        }
        if (fileSize < 0 || chunkSize != CHUNK_SIZE) {
            throw new IllegalArgumentException("Nonnegative file size and 65536-byte chunks required.");
        }
        long chunks = fileSize / CHUNK_SIZE + (fileSize % CHUNK_SIZE == 0 ? 0 : 1);
        if (chunks > (long) Integer.MAX_VALUE + 1) {
            throw new IllegalArgumentException("File exceeds the nonnegative int chunk-index range.");
        }
        this.signedAt = Objects.requireNonNull(signedAt, "Signed timestamp is required.");
        if (signedAt.getNano() % 1_000_000 != 0) {
            throw new IllegalArgumentException("Signed timestamp must have millisecond precision.");
        }
        try {
            signedAt.toEpochMilli();
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("Signed timestamp is out of wire range.", e);
        }
        this.senderFingerprint = fingerprint(senderFingerprint);
        this.recipientFingerprint = fingerprint(recipientFingerprint);
        this.noncePrefix = fixedCopy(noncePrefix, 4);
        this.wrappedKey = fixedCopy(wrappedKey, RSA_BYTES);
        this.fileName = fileName;
        this.fileSize = fileSize;
    }

    private static String fingerprint(String value) {
        if (value == null || !value.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("Fingerprint must be 64 lowercase hexadecimal characters.");
        }
        return value;
    }

    private static byte[] fixedCopy(byte[] value, int size) {
        if (value == null || value.length != size) {
            throw new IllegalArgumentException("Invalid cryptographic field length.");
        }
        return value.clone();
    }

    public UUID transferId() { return transferId; }
    public String fileName() { return fileName; }
    public long fileSize() { return fileSize; }
    public int chunkSize() { return CHUNK_SIZE; }
    public long chunkCount() {
        return fileSize / CHUNK_SIZE + (fileSize % CHUNK_SIZE == 0 ? 0 : 1);
    }
    public Instant signedAt() { return signedAt; }
    public String senderFingerprint() { return senderFingerprint; }
    public String recipientFingerprint() { return recipientFingerprint; }
    public byte[] noncePrefix() { return noncePrefix.clone(); }
    public byte[] wrappedKey() { return wrappedKey.clone(); }

    /**
     * Returns a fresh array of the canonical bytes to sign, including the offer
     * domain prefix and excluding the signature, using the approved v1 format.
     * Obtaining these bytes is not evidence of peer authentication.
     */
    public byte[] toSignedBytes() {
        return TransferHeaderCodec.signingBytes(this);
    }

    @Override
    public String toString() {
        return "TransferHeader[version=" + VERSION + ", transferId=" + transferId + "]";
    }
}
