package com.encryptedlan.transfer.protocol;

import com.encryptedlan.crypto.CryptoException;
import org.junit.jupiter.api.Test;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.time.Instant;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class FinalAckAuthenticatorTest {
    // Public, synthetic test fixture only. Never used for a real transfer.
    private static final SecretKey KEY = new SecretKeySpec(new byte[32], "AES");
    private static final UUID ID = UUID.fromString("00112233-4455-6677-8899-aabbccddeeff");

    @Test
    void ackMatchesIndependentPythonCryptographyGoldenVectorAndCachesRetries() throws Exception {
        TransferHeader header = header(10, new byte[] {0x10, 0x20, 0x30, 0x40}, new byte[384]);
        try (FinalAckAuthenticator receiver = FinalAckAuthenticator.forReceiver(header, KEY);
             FinalAckAuthenticator sender = FinalAckAuthenticator.forSender(header, KEY)) {
            // Computed independently with cryptography.hazmat.primitives.ciphers.aead.AESGCM.
            byte[] expected = HexFormat.of().parseHex(
                    "00112233445566778899aabbccddeeff0000000000000001"
                            + "a8807e8868ebbafa34d5831eac9e460b");
            byte[] first = receiver.createAfterPublication();
            assertArrayEquals(expected, first);
            first[0] ^= 1;
            assertArrayEquals(expected, receiver.createAfterPublication());
            assertTrue(sender.verify(expected));
            assertFalse(sender.verify(expected));
        }
    }

    @Test
    void rejectsEveryTamperedAckByteWithoutPreventingTheValidAck() throws Exception {
        TransferHeader header = header(10, new byte[4], new byte[384]);
        try (FinalAckAuthenticator receiver = FinalAckAuthenticator.forReceiver(header, KEY);
             FinalAckAuthenticator sender = FinalAckAuthenticator.forSender(header, KEY)) {
            byte[] valid = receiver.createAfterPublication();
            for (int index = 0; index < valid.length; index++) {
                byte[] changed = valid.clone();
                changed[index] ^= 1;
                assertThrows(CryptoException.class, () -> sender.verify(changed));
            }
            assertThrows(CryptoException.class, () -> sender.verify(Arrays.copyOf(valid, 39)));
            assertThrows(CryptoException.class, () -> sender.verify(Arrays.copyOf(valid, 41)));
            assertTrue(sender.verify(valid));
            byte[] changed = valid.clone();
            changed[39] ^= 1;
            assertThrows(CryptoException.class, () -> sender.verify(changed));
            assertFalse(sender.verify(valid));
        }
    }

    @Test
    void rejectsWrongKeyNonceOrSignedHeaderEvenWhenUuidAndChunkCountMatch() throws Exception {
        TransferHeader original = header(10, new byte[4], new byte[384]);
        byte[] wrongWrapped = new byte[384];
        wrongWrapped[0] = 1;
        byte[] otherKey = new byte[32];
        otherKey[0] = 1;
        try (FinalAckAuthenticator receiver = FinalAckAuthenticator.forReceiver(original, KEY)) {
            byte[] ack = receiver.createAfterPublication();
            for (TransferHeader wrong : new TransferHeader[] {
                    header(11, new byte[4], new byte[384]),
                    header(10, new byte[] {1, 0, 0, 0}, new byte[384]),
                    header(10, new byte[4], wrongWrapped)}) {
                try (FinalAckAuthenticator sender = FinalAckAuthenticator.forSender(wrong, KEY)) {
                    assertThrows(CryptoException.class, () -> sender.verify(ack));
                }
            }
            try (FinalAckAuthenticator sender = FinalAckAuthenticator.forSender(original,
                    new SecretKeySpec(otherKey, "AES"))) {
                assertThrows(CryptoException.class, () -> sender.verify(ack));
            }
        }
    }

    @Test
    void enforcesRolesAndCleanup() throws Exception {
        TransferHeader header = header(0, new byte[4], new byte[384]);
        FinalAckAuthenticator receiver = FinalAckAuthenticator.forReceiver(header, KEY);
        FinalAckAuthenticator sender = FinalAckAuthenticator.forSender(header, KEY);
        try {
            assertThrows(CryptoException.class, sender::createAfterPublication);
            assertThrows(CryptoException.class, () -> receiver.verify(new byte[40]));
            byte[] ack = receiver.createAfterPublication();
            receiver.close();
            assertThrows(CryptoException.class, receiver::createAfterPublication);
            assertTrue(sender.verify(ack));
            sender.close();
            assertThrows(CryptoException.class, () -> sender.verify(ack));
        } finally {
            receiver.close();
            sender.close();
        }
    }

    private static TransferHeader header(long size, byte[] prefix, byte[] wrapped) {
        return new TransferHeader(ID, "a", size, 65536, Instant.ofEpochMilli(1),
                "11".repeat(32), "22".repeat(32), prefix, wrapped);
    }
}
