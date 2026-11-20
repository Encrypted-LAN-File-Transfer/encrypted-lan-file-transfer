package com.encryptedlan.crypto;

import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import javax.crypto.AEADBadTagException;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class IncomingChunkCryptoTest {
    private static final byte[] PREFIX = {0x10, 0x20, 0x30, 0x40};
    private static final UUID ID = UUID.fromString("00112233-4455-6677-8899-aabbccddeeff");

    @Test
    void proposedNonceAndAadHaveExactGoldenBytes() {
        assertEquals("102030400000000001020304",
                HexFormat.of().formatHex(ChunkCryptoFormat.nonce(PREFIX, 0x01020304)));
        assertEquals("00112233445566778899aabbccddeeff000000000102030401",
                HexFormat.of().formatHex(ChunkCryptoFormat.aad(ID, 0x01020304, true)));
        assertEquals("00112233445566778899aabbccddeeff000000000000000000",
                HexFormat.of().formatHex(ChunkCryptoFormat.aad(ID, 0, false)));
        assertEquals("10203040000000007fffffff",
                HexFormat.of().formatHex(ChunkCryptoFormat.nonce(PREFIX, Integer.MAX_VALUE)));
    }

    @Test
    void authenticatesSequentialChunksAndInfersFinalFlagFromFileSize() throws Exception {
        SecretKey key = new SessionKey().getKey();
        try (IncomingChunkCrypto crypto = new IncomingChunkCrypto(1)) {
            crypto.registerSession(ID, key, PREFIX, 10, 8);
            assertFalse(crypto.isComplete(ID));
            byte[] first = encrypt(key, ID, 0, false, new byte[] {0, 1, 2, 3, 4, 5, 6, 7});
            byte[] last = encrypt(key, ID, 1, true, new byte[] {8, 9});
            assertArrayEquals(new byte[] {0, 1, 2, 3, 4, 5, 6, 7},
                    crypto.decryptChunk(ID, 0, first));
            assertFalse(crypto.isComplete(ID));
            assertArrayEquals(new byte[] {8, 9}, crypto.decryptChunk(ID, 1, last));
            assertTrue(crypto.isComplete(ID));
            crypto.removeSession(ID);
            assertThrows(CryptoException.class, () -> crypto.decryptChunk(ID, 1, last));
        }
    }

    @Test
    void rejectsChangedUuidIndexFinalFlagCounterKeyCiphertextTagAndPrefix() throws Exception {
        for (int variant = 0; variant < 8; variant++) {
            // A fresh key for each independently encrypted test case avoids nonce reuse.
            SecretKey key = new SessionKey().getKey();
            UUID aadId = variant == 0 ? UUID.randomUUID() : ID;
            int aadIndex = variant == 1 ? 1 : 0;
            boolean last = variant != 2;
            byte[] senderPrefix = PREFIX.clone();
            if (variant == 7) {
                senderPrefix[0] ^= 1;
            }
            byte[] nonce = ChunkCryptoFormat.nonce(senderPrefix, variant == 3 ? 1 : 0);
            SecretKey encryptingKey = variant == 4 ? new SessionKey().getKey() : key;
            byte[] encrypted = new AesGcmChunkCipher().encryptChunk(encryptingKey, nonce,
                    ChunkCryptoFormat.aad(aadId, aadIndex, last), new byte[] {1, 2});
            if (variant == 5) {
                encrypted[0] ^= 1;
            } else if (variant == 6) {
                encrypted[encrypted.length - 1] ^= 1;
            }

            try (IncomingChunkCrypto crypto = new IncomingChunkCrypto(1)) {
                crypto.registerSession(ID, key, PREFIX, 2, 2);
                CryptoException failure = assertThrows(CryptoException.class,
                        () -> crypto.decryptChunk(ID, 0, encrypted));
                assertInstanceOf(AEADBadTagException.class, failure.getCause());
                assertFalse(crypto.isComplete(ID));
                CryptoException retry = assertThrows(CryptoException.class,
                        () -> crypto.decryptChunk(ID, 0, encrypted));
                assertEquals("Crypto session has failed.", retry.getMessage());
            }
        }
    }

    @Test
    void rejectsRepeatedOutOfOrderNegativeAndMalformedChunks() throws Exception {
        for (int variant = 0; variant < 4; variant++) {
            SecretKey key = new SessionKey().getKey();
            try (IncomingChunkCrypto crypto = new IncomingChunkCrypto(1)) {
                crypto.registerSession(ID, key, PREFIX, 4, 2);
                byte[] first = encrypt(key, ID, 0, false, new byte[] {1, 2});
                if (variant == 0) {
                    crypto.decryptChunk(ID, 0, first);
                    assertThrows(CryptoException.class, () -> crypto.decryptChunk(ID, 0, first));
                } else if (variant == 1) {
                    assertThrows(CryptoException.class, () -> crypto.decryptChunk(ID, 1, first));
                } else if (variant == 2) {
                    assertThrows(CryptoException.class, () -> crypto.decryptChunk(ID, -1, first));
                } else {
                    assertThrows(CryptoException.class,
                            () -> crypto.decryptChunk(ID, 0, new byte[first.length - 1]));
                }
                assertFalse(crypto.isComplete(ID));
            }
        }
    }

    @Test
    void concurrentDeliveryCannotReturnPlaintextTwiceForSameIndex() throws Exception {
        SecretKey key = new SessionKey().getKey();
        byte[] encrypted = encrypt(key, ID, 0, false, new byte[] {1, 2});
        try (IncomingChunkCrypto crypto = new IncomingChunkCrypto(1);
             var executor = Executors.newFixedThreadPool(2)) {
            crypto.registerSession(ID, key, PREFIX, 4, 2);
            CountDownLatch start = new CountDownLatch(1);
            Callable<Boolean> decrypt = () -> {
                start.await();
                try {
                    crypto.decryptChunk(ID, 0, encrypted);
                    return true;
                } catch (CryptoException expected) {
                    return false;
                }
            };
            var first = executor.submit(decrypt);
            var second = executor.submit(decrypt);
            start.countDown();
            assertNotEquals(first.get(), second.get(), "Exactly one call may return plaintext.");
        }
    }

    @Test
    void enforcesSessionQuotaDuplicateIdsUnknownIdsAndClose() throws Exception {
        SecretKey key = new SessionKey().getKey();
        try (IncomingChunkCrypto crypto = new IncomingChunkCrypto(1)) {
            crypto.registerSession(ID, key, PREFIX, 0, 2);
            assertTrue(crypto.isComplete(ID)); // No FILE_CHUNK is expected for an empty file.
            assertThrows(CryptoException.class, () -> crypto.registerSession(ID, key, PREFIX, 0, 2));
            UUID unknown = UUID.randomUUID();
            assertThrows(CryptoException.class, () -> crypto.registerSession(unknown, key, PREFIX, 0, 2));
            assertThrows(CryptoException.class, () -> crypto.decryptChunk(unknown, 0, new byte[16]));
            assertThrows(CryptoException.class, () -> crypto.decryptChunk(ID, 0, new byte[16]));
            assertFalse(crypto.isComplete(ID));
            crypto.removeSession(ID);
            crypto.registerSession(unknown, key, PREFIX, 0, 2);
            crypto.close();
            assertThrows(CryptoException.class, () -> crypto.isComplete(unknown));
            assertThrows(CryptoException.class, () -> crypto.registerSession(ID, key, PREFIX, 0, 2));
        }
    }

    @Test
    void rejectsInvalidSetupAndBoundsWithoutAllocatingFileSizedMemory() throws Exception {
        SecretKey key = new SessionKey().getKey();
        assertThrows(IllegalArgumentException.class, () -> new IncomingChunkCrypto(0));
        assertThrows(IllegalArgumentException.class, () -> ChunkCryptoFormat.nonce(PREFIX, -1));
        assertThrows(NullPointerException.class, () -> ChunkCryptoFormat.nonce(null, 0));
        assertThrows(NullPointerException.class, () -> ChunkCryptoFormat.aad(null, 0, false));
        assertThrows(IllegalArgumentException.class, () -> ChunkCryptoFormat.aad(ID, -1, false));
        try (IncomingChunkCrypto crypto = new IncomingChunkCrypto(1)) {
            assertThrows(NullPointerException.class,
                    () -> crypto.registerSession(ID, key, null, 0, 2));
            for (int length : new int[] {0, 3, 5}) {
                assertThrows(IllegalArgumentException.class,
                        () -> ChunkCryptoFormat.nonce(new byte[length], 0));
                assertThrows(IllegalArgumentException.class,
                        () -> crypto.registerSession(ID, key, new byte[length], 0, 2));
            }
            assertThrows(NullPointerException.class, () -> crypto.registerSession(null, key, PREFIX, 0, 2));
            assertThrows(NullPointerException.class, () -> crypto.registerSession(ID, null, PREFIX, 0, 2));
            assertThrows(IllegalArgumentException.class, () -> crypto.registerSession(ID, key, PREFIX, -1, 2));
            assertThrows(IllegalArgumentException.class, () -> crypto.registerSession(ID, key, PREFIX, 1, 0));
            assertThrows(IllegalArgumentException.class, () -> crypto.registerSession(ID, key, PREFIX, 1,
                    ChunkCryptoFormat.MAX_PLAINTEXT_CHUNK_BYTES + 1));
            assertThrows(IllegalArgumentException.class,
                    () -> crypto.registerSession(ID, key, PREFIX, Long.MAX_VALUE, 1));
            assertThrows(IllegalArgumentException.class, () -> crypto.registerSession(ID,
                    new SecretKeySpec(new byte[16], "AES"), PREFIX, 0, 2));
            assertThrows(IllegalArgumentException.class, () -> crypto.registerSession(ID,
                    new SecretKeySpec(new byte[32], "HmacSHA256"), PREFIX, 0, 2));

            crypto.registerSession(ID, key, PREFIX, (long) Integer.MAX_VALUE + 1, 1);
            assertFalse(crypto.isComplete(ID));
            assertThrows(NullPointerException.class, () -> crypto.decryptChunk(ID, 0, null));
        }
    }

    @Test
    void sessionCopiesPrefixAndNeverChangesCallerOwnedPrefix() throws Exception {
        SecretKey key = new SessionKey().getKey();
        byte[] callerPrefix = PREFIX.clone();
        byte[] encrypted = encrypt(key, ID, 0, true, new byte[] {1, 2});
        try (IncomingChunkCrypto crypto = new IncomingChunkCrypto(1)) {
            crypto.registerSession(ID, key, callerPrefix, 2, 2);
            callerPrefix[0] ^= 1;
            assertArrayEquals(new byte[] {1, 2}, crypto.decryptChunk(ID, 0, encrypted));
            crypto.removeSession(ID);
        }
        byte[] expectedCallerPrefix = PREFIX.clone();
        expectedCallerPrefix[0] ^= 1;
        assertArrayEquals(expectedCallerPrefix, callerPrefix);
    }

    @Test
    void largestAllowedChunkFitsM2PayloadIncludingHeaderAndTag() throws Exception {
        SecretKey key = new SessionKey().getKey();
        byte[] data = new byte[ChunkCryptoFormat.MAX_PLAINTEXT_CHUNK_BYTES];
        byte[] encrypted = encrypt(key, ID, 0, true, data);
        assertEquals(1024 * 1024, 20 + encrypted.length);
        try (IncomingChunkCrypto crypto = new IncomingChunkCrypto(1)) {
            crypto.registerSession(ID, key, PREFIX, data.length, data.length);
            assertTrue(MessageDigest.isEqual(data, crypto.decryptChunk(ID, 0, encrypted)));
        }
    }

    private static byte[] encrypt(SecretKey key, UUID id, int index, boolean last, byte[] data)
            throws CryptoException {
        return new AesGcmChunkCipher().encryptChunk(key, ChunkCryptoFormat.nonce(PREFIX, index),
                ChunkCryptoFormat.aad(id, index, last), data);
    }
}
