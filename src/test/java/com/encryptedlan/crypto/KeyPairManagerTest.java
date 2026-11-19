package com.encryptedlan.crypto;

import java.nio.file.Path;
import java.security.KeyPair;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.PublicKey;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class KeyPairManagerTest {
    @Test
    void generatesMatchingRsa3072Keys() throws CryptoException {
        KeyPair pair = new KeyPairManager().generate();

        RSAPublicKey publicKey =
                assertInstanceOf(RSAPublicKey.class, pair.getPublic());

        RSAPrivateKey privateKey =
                assertInstanceOf(RSAPrivateKey.class, pair.getPrivate());

        assertEquals(3072, publicKey.getModulus().bitLength());
        assertEquals(publicKey.getModulus(), privateKey.getModulus());
    }
    @Test
    void exportAndImportPreservePublicKey() throws CryptoException {
        KeyPairManager manager = new KeyPairManager();
        PublicKey original = manager.generate().getPublic();
        String exported = manager.exportPublicKey(original);
        PublicKey imported = manager.importPublicKey(exported);
        assertArrayEquals(original.getEncoded(), imported.getEncoded());
        assertEquals(Fingerprint.of(original), Fingerprint.of(imported));
        }
    @Test
    void saveAndLoadPreservePublicKey(@TempDir Path directory)
            throws CryptoException {
        KeyPairManager manager = new KeyPairManager();
        PublicKey original = manager.generate().getPublic();

        Path file = directory.resolve("identity.pub");

        manager.savePublicKey(original, file);
        PublicKey loaded = manager.loadPublicKey(file);

        assertArrayEquals(original.getEncoded(), loaded.getEncoded());
        assertEquals(Fingerprint.of(original), Fingerprint.of(loaded));
    }

    @Test void rejectsInvalidPublicKeyText() {
        KeyPairManager manager = new KeyPairManager();
        assertThrows(
            CryptoException.class,
            () -> manager.importPublicKey("%%%")
        );

        assertThrows(
            CryptoException.class,
            () -> manager.importPublicKey("aGVsbG8=")
        );
    }

}
