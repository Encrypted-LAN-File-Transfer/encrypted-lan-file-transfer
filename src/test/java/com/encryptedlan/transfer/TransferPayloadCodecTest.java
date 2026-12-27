package com.encryptedlan.transfer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TransferPayloadCodecTest {

    private static final UUID ID =
            UUID.fromString("00112233-4455-6677-8899-aabbccddeeff");

    private final TransferPayloadCodec codec = new TransferPayloadCodec();

    @Test
    void acceptAndCompleteUseExactlyOneUuid() throws Exception {
        byte[] expected = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN)
                .putLong(ID.getMostSignificantBits())
                .putLong(ID.getLeastSignificantBits())
                .array();

        assertArrayEquals(expected, codec.encodeAccept(ID));
        assertArrayEquals(expected, codec.encodeComplete(ID));
        assertEquals(ID, codec.decodeAccept(expected));
        assertEquals(ID, codec.decodeComplete(expected));
    }

    @Test
    void acceptAndCompleteRejectTruncatedAndTrailingBytes() {
        assertThrows(IOException.class, () -> codec.decodeAccept(new byte[15]));
        assertThrows(IOException.class, () -> codec.decodeAccept(new byte[17]));
        assertThrows(IOException.class, () -> codec.decodeComplete(new byte[0]));
        assertThrows(IOException.class, () -> codec.decodeComplete(new byte[20]));
        assertThrows(IOException.class, () -> codec.decodeAccept(null));
    }

    @Test
    void rejectRoundTripsBothKnownReasonCodes() throws Exception {
        for (int reason : new int[] {
                ReceivePayloadCodec.REJECT_BY_USER,
                ReceivePayloadCodec.REJECT_INVALID_OFFER}) {
            byte[] payload = codec.encodeReject(ID, reason);
            assertEquals(20, payload.length);
            SendPayloadCodec.Reject decoded = codec.decodeReject(payload);
            assertEquals(ID, decoded.transferId());
            assertEquals(reason, decoded.reasonCode());
        }
    }

    @Test
    void rejectRefusesUnknownCodesAndWrongLengths() {
        assertThrows(IllegalArgumentException.class, () -> codec.encodeReject(ID, 0));
        assertThrows(IllegalArgumentException.class, () -> codec.encodeReject(ID, 3));
        assertThrows(IOException.class, () -> codec.decodeReject(new byte[19]));
        assertThrows(IOException.class, () -> codec.decodeReject(new byte[21]));

        byte[] unknown = codec.encodeReject(ID, ReceivePayloadCodec.REJECT_BY_USER);
        ByteBuffer.wrap(unknown).order(ByteOrder.BIG_ENDIAN).putInt(16, 99);
        assertThrows(IOException.class, () -> codec.decodeReject(unknown));
    }

    @Test
    void chunkRoundTripsUuidIndexAndEncryptedBytes() throws Exception {
        byte[] encrypted = new byte[17];
        for (int i = 0; i < encrypted.length; i++) {
            encrypted[i] = (byte) (i + 1);
        }

        byte[] payload = codec.encodeChunk(ID, 12, encrypted);
        assertEquals(37, payload.length);

        ReceivePayloadCodec.FileChunk decoded = codec.decodeChunk(payload);
        assertEquals(ID, decoded.transferId());
        assertEquals(12, decoded.index());
        assertArrayEquals(encrypted, decoded.encrypted());

        payload[20] = 99;
        assertEquals(1, decoded.encrypted()[0],
                "Decoded chunk data must not share the input payload array");
    }

    @Test
    void chunkRejectsNegativeIndexAndInvalidEncryptedLengths() {
        assertThrows(IllegalArgumentException.class,
                () -> codec.encodeChunk(ID, -1, new byte[17]));
        assertThrows(IllegalArgumentException.class,
                () -> codec.encodeChunk(ID, 0, new byte[16]));
        assertThrows(IllegalArgumentException.class,
                () -> codec.encodeChunk(ID, 0, null));
        assertThrows(IOException.class, () -> codec.decodeChunk(new byte[36]));

        byte[] negativeIndex = codec.encodeChunk(ID, 0, new byte[17]);
        ByteBuffer.wrap(negativeIndex).order(ByteOrder.BIG_ENDIAN).putInt(16, -1);
        assertThrows(IOException.class, () -> codec.decodeChunk(negativeIndex));
    }

    @Test
    void chunkEnforcesTheOneMibFramePayloadLimitIncludingItsPrefix() throws Exception {
        byte[] maximumEncrypted = new byte[1_048_576 - 20];
        byte[] maximumPayload = codec.encodeChunk(ID, 0, maximumEncrypted);
        assertEquals(1_048_576, maximumPayload.length);
        assertEquals(maximumEncrypted.length, codec.decodeChunk(maximumPayload).encrypted().length);

        assertThrows(IllegalArgumentException.class,
                () -> codec.encodeChunk(ID, 0, new byte[1_048_576 - 19]));

        byte[] tooLarge = Arrays.copyOf(maximumPayload, maximumPayload.length + 1);
        assertThrows(IOException.class, () -> codec.decodeChunk(tooLarge));
    }

    @Test
    void errorRoundTripsEmptyAndUtf8Messages() throws Exception {
        byte[] empty = codec.encodeError(ID, ReceivePayloadCodec.ERROR_FILE, "");
        assertEquals(24, empty.length);
        assertEquals(new ReceivePayloadCodec.TransferError(
                ID, ReceivePayloadCodec.ERROR_FILE), codec.decodeError(empty));

        String message = "Échec du transfert – 文件";
        byte[] payload = codec.encodeError(ID, ReceivePayloadCodec.ERROR_DECRYPTION, message);
        assertEquals(new ReceivePayloadCodec.TransferError(
                ID, ReceivePayloadCodec.ERROR_DECRYPTION), codec.decodeError(payload));
        assertArrayEquals(message.getBytes(StandardCharsets.UTF_8),
                Arrays.copyOfRange(payload, 24, payload.length));
    }

    @Test
    void errorRejectsUnknownCodesInvalidLengthsAndTrailingBytes() {
        assertThrows(IllegalArgumentException.class, () -> codec.encodeError(ID, 0, "x"));
        assertThrows(IllegalArgumentException.class, () -> codec.encodeError(ID, 5, "x"));
        assertThrows(IOException.class, () -> codec.decodeError(new byte[23]));

        byte[] wrongLength = codec.encodeError(ID, ReceivePayloadCodec.ERROR_FILE, "abc");
        ByteBuffer.wrap(wrongLength).order(ByteOrder.BIG_ENDIAN).putInt(20, 2);
        assertThrows(IOException.class, () -> codec.decodeError(wrongLength));

        byte[] negativeLength = codec.encodeError(ID, ReceivePayloadCodec.ERROR_FILE, "");
        ByteBuffer.wrap(negativeLength).order(ByteOrder.BIG_ENDIAN).putInt(20, -1);
        assertThrows(IOException.class, () -> codec.decodeError(negativeLength));

        byte[] unknownCode = codec.encodeError(ID, ReceivePayloadCodec.ERROR_FILE, "");
        ByteBuffer.wrap(unknownCode).order(ByteOrder.BIG_ENDIAN).putInt(16, 99);
        assertThrows(IOException.class, () -> codec.decodeError(unknownCode));

        byte[] trailing = Arrays.copyOf(codec.encodeError(ID, ReceivePayloadCodec.ERROR_FILE, ""), 25);
        assertThrows(IOException.class, () -> codec.decodeError(trailing));
    }

    @Test
    void errorRejectsMalformedUtf8AndMessagesOver1024Bytes() {
        assertThrows(IllegalArgumentException.class,
                () -> codec.encodeError(ID, ReceivePayloadCodec.ERROR_FILE, "x".repeat(1025)));
        assertThrows(IllegalArgumentException.class,
                () -> codec.encodeError(ID, ReceivePayloadCodec.ERROR_FILE, "\uD800"));

        byte[] malformed = codec.encodeError(ID, ReceivePayloadCodec.ERROR_FILE, "x");
        malformed[24] = (byte) 0xC3; // Incomplete two-byte UTF-8 sequence.
        assertThrows(IOException.class, () -> codec.decodeError(malformed));
    }

    @Test
    void encodersRejectNullRequiredValues() {
        assertThrows(IllegalArgumentException.class, () -> codec.encodeAccept(null));
        assertThrows(IllegalArgumentException.class, () -> codec.encodeComplete(null));
        assertThrows(IllegalArgumentException.class, () -> codec.encodeReject(null, 1));
        assertThrows(IllegalArgumentException.class, () -> codec.encodeChunk(null, 0, new byte[17]));
        assertThrows(IllegalArgumentException.class, () -> codec.encodeError(null, 1, ""));
        assertThrows(IllegalArgumentException.class, () -> codec.encodeError(ID, 1, null));
        assertTrue(true); // Keeps this test focused on the no-exception contract above.
    }
}
