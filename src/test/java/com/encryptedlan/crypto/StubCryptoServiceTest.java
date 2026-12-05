package com.encryptedlan.crypto;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.util.Arrays;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class StubCryptoServiceTest {
    private final SecretKey key = new SecretKeySpec(new byte[32], "AES");
    private final byte[] prefix = {1, 2, 3, 4};
    private final UUID id = UUID.randomUUID();
    private CryptoService crypto;

    @BeforeEach
    void setUp() throws CryptoException {
        crypto = new StubCryptoService();
        crypto.initContext(id, key, prefix, 10, 8); // 2 chunks : 8 et 2 octets
    }

    @Test
    void roundTrip() throws CryptoException {
        byte[] plain = {1, 2, 3, 4, 5, 6, 7, 8};
        byte[] sent = crypto.encryptChunk(id, 0, plain);
        assertArrayEquals(plain, crypto.decryptChunk(id, 0, sent));
    }

    @Test
    void addsFakeTagAndDoesNotEncrypt() throws CryptoException {
        byte[] out = crypto.encryptChunk(id, 1, new byte[]{9, 10});
        assertEquals(18, out.length);
        assertArrayEquals(new byte[]{9, 10}, Arrays.copyOf(out, 2));
        assertArrayEquals(new byte[16], Arrays.copyOfRange(out, 2, 18));
    }

    @Test
    void rejectsInvalidIndex() {
        assertThrows(CryptoException.class, () -> crypto.encryptChunk(id, -1, new byte[8]));
        assertThrows(CryptoException.class, () -> crypto.encryptChunk(id, 2, new byte[8]));
    }

    @Test
    void rejectsInvalidSize() {
        assertThrows(CryptoException.class, () -> crypto.encryptChunk(id, 0, new byte[7]));
        assertThrows(CryptoException.class, () -> crypto.decryptChunk(id, 0, new byte[8]));
        assertThrows(CryptoException.class, () -> crypto.encryptChunk(id, 0, null));
    }

    @Test
    void rejectsDuplicateContext() {
        assertThrows(CryptoException.class, () -> crypto.initContext(id, key, prefix, 10, 8));
    }

    @Test
    void rejectsUnknownOrRemovedTransfer() {
        assertThrows(CryptoException.class,
                () -> crypto.encryptChunk(UUID.randomUUID(), 0, new byte[8]));
        crypto.removeContext(id);
        assertThrows(CryptoException.class, () -> crypto.encryptChunk(id, 0, new byte[8]));
    }
}