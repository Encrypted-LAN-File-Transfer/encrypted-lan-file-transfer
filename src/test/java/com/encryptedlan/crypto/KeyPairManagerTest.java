package com.encryptedlan.crypto;

import java.nio.file.Path;
import java.nio.file.Files;
import java.nio.file.FileAlreadyExistsException;
import java.nio.charset.StandardCharsets;
import java.io.IOException;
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

    @Test
    void refusesToOverwriteExistingFile(@TempDir Path directory) throws Exception {
        KeyPairManager manager = new KeyPairManager();
        Path file = directory.resolve("existing.pub");
        Files.writeString(file, "existing content", StandardCharsets.UTF_8);
        PublicKey publicKey = manager.generate().getPublic();

        CryptoException failure = assertThrows(CryptoException.class,
                () -> manager.savePublicKey(publicKey, file));

        assertInstanceOf(FileAlreadyExistsException.class, failure.getCause());
        assertEquals("existing content", Files.readString(file, StandardCharsets.UTF_8));
    }

    @Test
    void reportsFileReadAndWriteFailures(@TempDir Path directory) throws Exception {
        KeyPairManager manager = new KeyPairManager();
        CryptoException readFailure = assertThrows(CryptoException.class,
                () -> manager.loadPublicKey(directory.resolve("missing.pub")));
        assertInstanceOf(IOException.class, readFailure.getCause());

        PublicKey publicKey = manager.generate().getPublic();
        CryptoException writeFailure = assertThrows(CryptoException.class,
                () -> manager.savePublicKey(publicKey, directory.resolve("missing/identity.pub")));
        assertInstanceOf(IOException.class, writeFailure.getCause());
    }

    @Test
    void loadsCommentedMultilinePublicKeyAndVerifiesSignature(@TempDir Path directory)
            throws Exception {
        KeyPairManager manager = new KeyPairManager();
        KeyPair identity = manager.generate();
        String base64 = manager.exportPublicKey(identity.getPublic());
        Path file = directory.resolve("shared.pub");
        Files.writeString(file, "# Public identity\r\n\r\n  "
                + base64.substring(0, 64) + "  \r\n" + base64.substring(64) + "\r\n",
                StandardCharsets.UTF_8);

        PublicKey loaded = manager.loadPublicKey(file);
        assertArrayEquals(identity.getPublic().getEncoded(), loaded.getEncoded());
        byte[] data = new byte[] {0, 1, 127, (byte) 128, (byte) 255};
        org.junit.jupiter.api.Assertions.assertTrue(SignatureUtil.verify(data,
                SignatureUtil.sign(data, identity.getPrivate()), loaded));
    }

    @Test
    void rejectsEmptyAndMalformedPublicKeyFiles(@TempDir Path directory) throws Exception {
        KeyPairManager manager = new KeyPairManager();
        Path file = directory.resolve("invalid.pub");
        for (String content : new String[] {"", "# no key\n\n", "%%%", "aGVsbG8="}) {
            Files.writeString(file, content, StandardCharsets.UTF_8);
            assertThrows(CryptoException.class, () -> manager.loadPublicKey(file));
        }
    }

}
