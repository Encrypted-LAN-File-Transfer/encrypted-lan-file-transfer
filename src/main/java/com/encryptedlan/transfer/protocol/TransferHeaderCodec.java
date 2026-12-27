package com.encryptedlan.transfer.protocol;

import com.encryptedlan.crypto.CryptoException;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;

/** Strict, bounded codec for the approved v1 payload; M2 production wiring remains separate. */
public final class TransferHeaderCodec {
    private static final byte[] SIGNING_DOMAIN = "ELAN-OFFER\0".getBytes(StandardCharsets.US_ASCII);
    // UUID16 + nameLength4 + size8 + chunkSize4 + version1 + fingerprints64
    // + timestamp8 + noncePrefix4 + wrappedKey384 = 493, excluding the name.
    private static final int UNSIGNED_FIXED_SIZE = 493;
    public static final int MIN_PAYLOAD_SIZE = UNSIGNED_FIXED_SIZE + 1 + TransferHeader.RSA_BYTES;
    public static final int MAX_PAYLOAD_SIZE = UNSIGNED_FIXED_SIZE + 255 + TransferHeader.RSA_BYTES;

    private TransferHeaderCodec() { }

    public static byte[] signingBytes(TransferHeader header) {
        byte[] fields = unsignedBytes(header);
        return ByteBuffer.allocate(SIGNING_DOMAIN.length + fields.length)
                .put(SIGNING_DOMAIN).put(fields).array();
    }

    public static byte[] encode(TransferHeader header, byte[] signature) {
        Objects.requireNonNull(signature, "Signature is required.");
        if (signature.length != TransferHeader.RSA_BYTES) {
            throw new IllegalArgumentException("RSA-3072 signature must contain 384 bytes.");
        }
        byte[] fields = unsignedBytes(header);
        return ByteBuffer.allocate(fields.length + signature.length)
                .put(fields).put(signature).array();
    }

    private static byte[] unsignedBytes(TransferHeader header) {
        Objects.requireNonNull(header, "Header is required.");
        byte[] name = header.fileName().getBytes(StandardCharsets.UTF_8);
        return ByteBuffer.allocate(UNSIGNED_FIXED_SIZE + name.length)
                .putLong(header.transferId().getMostSignificantBits())
                .putLong(header.transferId().getLeastSignificantBits())
                .putInt(name.length).put(name)
                .putLong(header.fileSize()).putInt(header.chunkSize())
                .put((byte) TransferHeader.VERSION)
                .put(HexFormat.of().parseHex(header.senderFingerprint()))
                .put(HexFormat.of().parseHex(header.recipientFingerprint()))
                .putLong(header.signedAt().toEpochMilli())
                .put(header.noncePrefix()).put(header.wrappedKey()).array();
    }

    /** Decoding alone is not verification. All lengths are checked before allocation. */
    public static Decoded decode(byte[] payload) throws CryptoException {
        if (payload == null || payload.length < MIN_PAYLOAD_SIZE || payload.length > MAX_PAYLOAD_SIZE) {
            throw new CryptoException("Invalid signed-offer payload length.");
        }
        // Snapshot caller-owned bytes before parsing and signature verification.
        ByteBuffer buffer = ByteBuffer.wrap(payload.clone());
        UUID id = new UUID(buffer.getLong(), buffer.getLong());
        int nameLength = buffer.getInt();
        if (nameLength < 1 || nameLength > 255
                || payload.length != UNSIGNED_FIXED_SIZE + nameLength + TransferHeader.RSA_BYTES) {
            throw new CryptoException("Invalid signed-offer name length.");
        }
        byte[] nameBytes = new byte[nameLength];
        buffer.get(nameBytes);
        try {
            String name = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(nameBytes)).toString();
            long size = buffer.getLong();
            int chunkSize = buffer.getInt();
            if (Byte.toUnsignedInt(buffer.get()) != TransferHeader.VERSION) {
                throw new CryptoException("Unsupported signed-offer version.");
            }
            byte[] sender = new byte[32];
            byte[] recipient = new byte[32];
            buffer.get(sender).get(recipient);
            Instant signedAt = Instant.ofEpochMilli(buffer.getLong());
            byte[] prefix = new byte[4];
            byte[] wrappedKey = new byte[TransferHeader.RSA_BYTES];
            byte[] signature = new byte[TransferHeader.RSA_BYTES];
            buffer.get(prefix).get(wrappedKey).get(signature);
            TransferHeader header = new TransferHeader(id, name, size, chunkSize, signedAt,
                    HexFormat.of().formatHex(sender), HexFormat.of().formatHex(recipient), prefix, wrappedKey);
            return new Decoded(header, signature);
        } catch (CharacterCodingException | IllegalArgumentException e) {
            throw new CryptoException("Invalid signed-offer metadata.", e);
        }
    }

    public record Decoded(TransferHeader header, byte[] signature) {
        public Decoded {
            Objects.requireNonNull(header, "Header is required.");
            Objects.requireNonNull(signature, "Signature is required.");
            if (signature.length != TransferHeader.RSA_BYTES) {
                throw new IllegalArgumentException("Invalid signature length.");
            }
            signature = signature.clone();
        }

        @Override
        public byte[] signature() { return signature.clone(); }

        @Override
        public String toString() { return "Decoded[header=" + header + "]"; }
    }
}
