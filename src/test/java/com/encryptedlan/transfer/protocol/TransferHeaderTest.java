package com.encryptedlan.transfer.protocol;

import com.encryptedlan.crypto.CryptoException;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class TransferHeaderTest {
    private static final UUID ID = UUID.fromString("00112233-4455-6677-8899-aabbccddeeff");

    @Test
    void canonicalBytesMatchDocumentedFieldOrderAndDefensiveRoundTrip() throws Exception {
        byte[] prefix = {0x10, 0x20, 0x30, 0x40};
        byte[] wrappedKey = new byte[384];
        byte[] signature = new byte[384];
        TransferHeader header = new TransferHeader(ID, "a", 10, 65536,
                Instant.ofEpochMilli(1), "11".repeat(32), "22".repeat(32), prefix, wrappedKey);
        byte[] payload = TransferHeaderCodec.encode(header, signature);
        String unsignedHex = "00112233445566778899aabbccddeeff0000000161"
                + "000000000000000a0001000001"
                + "11".repeat(32) + "22".repeat(32)
                + "000000000000000110203040" + "00".repeat(384);
        assertEquals(unsignedHex + "00".repeat(384), HexFormat.of().formatHex(payload));
        byte[] signedBytes = header.toSignedBytes();
        assertEquals("454c414e2d4f4646455200" + unsignedHex,
                HexFormat.of().formatHex(signedBytes));
        signedBytes[0] ^= 1;
        assertEquals("454c414e2d4f4646455200" + unsignedHex,
                HexFormat.of().formatHex(header.toSignedBytes()));
        assertEquals(878, payload.length);
        prefix[0] = 0;
        wrappedKey[0] = 1;
        header.noncePrefix()[0] = 0;
        header.wrappedKey()[0] = 1;
        TransferHeaderCodec.Decoded decoded = TransferHeaderCodec.decode(payload);
        decoded.signature()[0] = 1;
        signature[0] = 1;
        payload[0] = 0x7f;
        assertArrayEquals(TransferHeaderCodec.encode(header, new byte[384]),
                TransferHeaderCodec.encode(decoded.header(), decoded.signature()));
        assertEquals(1, decoded.header().chunkCount());
    }

    @Test
    void rejectsLengthsVersionsTruncationAndTrailingBytesBeforeParsing() {
        byte[] valid = TransferHeaderCodec.encode(header("a", 10, Instant.EPOCH), new byte[384]);
        for (int length : new int[] {0, -1, 256, Integer.MAX_VALUE}) {
            byte[] changed = valid.clone();
            ByteBuffer.wrap(changed).putInt(16, length);
            assertThrows(CryptoException.class, () -> TransferHeaderCodec.decode(changed));
        }
        assertThrows(CryptoException.class,
                () -> TransferHeaderCodec.decode(Arrays.copyOf(valid, valid.length - 1)));
        assertThrows(CryptoException.class,
                () -> TransferHeaderCodec.decode(Arrays.copyOf(valid, valid.length + 1)));
        valid[33] = 2; // Version follows UUID, name length/name, file size and chunk size.
        assertThrows(CryptoException.class, () -> TransferHeaderCodec.decode(valid));
    }

    @Test
    void rejectsInvalidUtf8UnsafeNamesAndNoncanonicalUnicode() {
        byte[] malformed = TransferHeaderCodec.encode(header("a", 10, Instant.EPOCH), new byte[384]);
        malformed[20] = (byte) 0xff;
        assertThrows(CryptoException.class, () -> TransferHeaderCodec.decode(malformed));
        for (String invalid : new String[] {"", "../a", "CON", "a\uD800", "e\u0301.txt", "a".repeat(256)}) {
            assertThrows(IllegalArgumentException.class, () -> header(invalid, 0, Instant.EPOCH));
        }
        TransferHeader unicode = header("é.txt", 0, Instant.EPOCH);
        assertDoesNotThrow(() -> TransferHeaderCodec.decode(
                TransferHeaderCodec.encode(unicode, new byte[384])));
        // A well-formed but non-NFC wire name must be rejected, not silently re-encoded.
        byte[] decomposed = "e\u0301.txt".getBytes(StandardCharsets.UTF_8);
        byte[] fields = TransferHeaderCodec.encode(unicode, new byte[384]);
        int originalLength = unicode.fileName().getBytes(StandardCharsets.UTF_8).length;
        byte[] wire = ByteBuffer.allocate(fields.length - originalLength + decomposed.length)
                .put(fields, 0, 16).putInt(decomposed.length).put(decomposed)
                .put(fields, 20 + originalLength, fields.length - 20 - originalLength).array();
        assertThrows(CryptoException.class, () -> TransferHeaderCodec.decode(wire));
    }

    @Test
    void enforcesTimestampSizeAndIndexLimits() {
        assertThrows(IllegalArgumentException.class, () -> header("a", -1, Instant.EPOCH));
        assertThrows(IllegalArgumentException.class,
                () -> header("a", 0, Instant.EPOCH.plusNanos(1)));
        assertThrows(IllegalArgumentException.class, () -> header("a", 0, Instant.MAX));
        long maxSize = ((long) Integer.MAX_VALUE + 1) * 65536;
        assertEquals((long) Integer.MAX_VALUE + 1, header("a", maxSize, Instant.EPOCH).chunkCount());
        assertThrows(IllegalArgumentException.class, () -> header("a", maxSize + 1, Instant.EPOCH));
        assertEquals(0, header("a", 0, Instant.EPOCH).chunkCount());
        assertEquals(1, header("a", 65536, Instant.EPOCH).chunkCount());
        assertEquals(2, header("a", 65537, Instant.EPOCH).chunkCount());
        assertThrows(IllegalArgumentException.class, () -> new TransferHeader(ID, "a", 10, 8,
                Instant.EPOCH, "11".repeat(32), "22".repeat(32), new byte[4], new byte[384]));
    }

    private static TransferHeader header(String name, long size, Instant signedAt) {
        return new TransferHeader(ID, name, size, 65536, signedAt,
                "11".repeat(32), "22".repeat(32), new byte[4], new byte[384]);
    }
}
