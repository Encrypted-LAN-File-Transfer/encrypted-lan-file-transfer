package com.encryptedlan.crypto;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.crypto.SecretKey;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CryptoServiceImplTest {

    private CryptoService alice;
    private CryptoService bob;

    private UUID transferId;
    private SecretKey key;
    private byte[] prefix;

    private final byte[] chunk0 =
            {1, 2, 3, 4, 5, 6, 7, 8};

    private final byte[] chunk1 =
            {9, 10};

    @BeforeEach
    void setup() throws Exception {

        alice = new CryptoServiceImpl();
        bob = new CryptoServiceImpl();

        transferId = UUID.randomUUID();
        key = new SessionKey().getKey();
        prefix = ChunkMetadata.generatePrefix();

        alice.initContext(
                transferId, key, prefix, 10, 8);

        bob.initContext(
                transferId, key, prefix, 10, 8);
    }

    @Test
    void normalChunk() throws Exception {

        byte[] encrypted =
                alice.encryptChunk(transferId, 0, chunk0);

        assertEquals(24, encrypted.length);

        assertArrayEquals(
                chunk0,
                bob.decryptChunk(transferId, 0, encrypted)
        );
    }

    @Test
    void lastChunk() throws Exception {

        byte[] encrypted =
                alice.encryptChunk(transferId, 1, chunk1);

        assertEquals(18, encrypted.length);

        assertArrayEquals(
                chunk1,
                bob.decryptChunk(transferId, 1, encrypted)
        );
    }

    @Test
    void modifiedCiphertext() throws Exception {

        byte[] encrypted =
                alice.encryptChunk(transferId, 0, chunk0);

        encrypted[0] ^= 1;

        assertThrows(
                CryptoException.class,
                () -> bob.decryptChunk(
                        transferId, 0, encrypted)
        );
    }

    @Test
    void modifiedTag() throws Exception {

        byte[] encrypted =
                alice.encryptChunk(transferId, 0, chunk0);

        encrypted[encrypted.length - 1] ^= 1;

        assertThrows(
                CryptoException.class,
                () -> bob.decryptChunk(
                        transferId, 0, encrypted)
        );
    }

    @Test
    void wrongTransferId() throws Exception {

        byte[] encrypted =
                alice.encryptChunk(transferId, 0, chunk0);

        UUID wrongId = UUID.randomUUID();

        bob.initContext(
                wrongId, key, prefix, 10, 8);

        assertThrows(
                CryptoException.class,
                () -> bob.decryptChunk(
                        wrongId, 0, encrypted)
        );
    }

    @Test
    void wrongIndex() throws Exception {

        UUID id = UUID.randomUUID();

        SecretKey testKey = new SessionKey().getKey();

        alice.initContext(id, testKey, prefix, 16, 8);
        bob.initContext(id, testKey, prefix, 16, 8);

        byte[] encrypted =
                alice.encryptChunk(id, 0, chunk0);

        assertThrows(
                CryptoException.class,
                () -> bob.decryptChunk(id, 1, encrypted)
        );
    }

    @Test
    void wrongKey() throws Exception {

        byte[] encrypted =
                alice.encryptChunk(transferId, 0, chunk0);

        CryptoService wrongReceiver =
                new CryptoServiceImpl();

        SecretKey wrongKey = new SessionKey().getKey();

        wrongReceiver.initContext(
                transferId, wrongKey, prefix, 10, 8);

        assertThrows(
                CryptoException.class,
                () -> wrongReceiver.decryptChunk(
                        transferId, 0, encrypted)
        );
    }

    @Test
    void wrongPrefix() throws Exception {

        byte[] encrypted =
                alice.encryptChunk(transferId, 0, chunk0);

        byte[] wrongPrefix = prefix.clone();
        wrongPrefix[0] ^= 1;

        CryptoService receiver =
                new CryptoServiceImpl();

        receiver.initContext(
                transferId, key, wrongPrefix, 10, 8);

        assertThrows(
                CryptoException.class,
                () -> receiver.decryptChunk(
                        transferId, 0, encrypted)
        );
    }

    @Test
    void nonceReuseRejected() throws Exception {

        alice.encryptChunk(transferId, 0, chunk0);

        assertThrows(
                CryptoException.class,
                () -> alice.encryptChunk(
                        transferId, 0, chunk0)
        );
    }

    @Test
    void removedContext() throws Exception {

        byte[] encrypted =
                alice.encryptChunk(transferId, 0, chunk0);

        bob.removeContext(transferId);

        assertThrows(
                CryptoException.class,
                () -> bob.decryptChunk(
                        transferId, 0, encrypted)
        );
    }
}