package com.encryptedlan.crypto;

import java.nio.file.Path;
import java.nio.file.Files;
import java.nio.file.FileAlreadyExistsException;
import java.nio.charset.StandardCharsets;
import java.io.IOException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.PublicKey;
import java.util.Base64;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertFalse;

class KeyPairManagerTest {
    private static KeyPair identity;

    @BeforeAll
    static void generateIdentity() throws CryptoException {
        identity = new KeyPairManager().generate();
    }

    @Test
    void generatesMatchingRsa3072Keys() {
        RSAPublicKey publicKey =
                assertInstanceOf(RSAPublicKey.class, identity.getPublic());

        RSAPrivateKey privateKey =
                assertInstanceOf(RSAPrivateKey.class, identity.getPrivate());

        assertEquals(3072, publicKey.getModulus().bitLength());
        assertEquals(publicKey.getModulus(), privateKey.getModulus());
    }
    @Test
    void saveAndLoadPreservePublicKey(@TempDir Path directory)
            throws CryptoException {
        KeyPairManager manager = new KeyPairManager();
        PublicKey original = identity.getPublic();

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
        PublicKey publicKey = identity.getPublic();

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

        PublicKey publicKey = identity.getPublic();
        CryptoException writeFailure = assertThrows(CryptoException.class,
                () -> manager.savePublicKey(publicKey, directory.resolve("missing/identity.pub")));
        assertInstanceOf(IOException.class, writeFailure.getCause());
    }

    @Test
    void loadsCommentedMultilinePublicKeyAndVerifiesSignature(@TempDir Path directory)
            throws Exception {
        KeyPairManager manager = new KeyPairManager();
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
        Files.write(file, new byte[] {(byte) 0xc3, 0x28}); // Invalid UTF-8 sequence.
        CryptoException malformedUtf8 = assertThrows(CryptoException.class,
                () -> manager.loadPublicKey(file));
        assertInstanceOf(java.nio.charset.CharacterCodingException.class, malformedUtf8.getCause());
    }

    @Test
    void acceptsPublicKeyFileAtSizeLimit(@TempDir Path directory) throws Exception {
        KeyPairManager manager = new KeyPairManager();
        String key = manager.exportPublicKey(identity.getPublic());
        String content = "#" + "x".repeat(16 * 1024 - key.length() - 2) + "\n" + key;
        Path file = directory.resolve("boundary.pub");
        Files.writeString(file, content, StandardCharsets.UTF_8);
        assertEquals(16 * 1024, Files.size(file));
        assertArrayEquals(identity.getPublic().getEncoded(),
                manager.loadPublicKey(file).getEncoded());
    }

    @Test
    void rejectsOversizedPublicKeyFileAndText(@TempDir Path directory) throws Exception {
        KeyPairManager manager = new KeyPairManager();
        String key = manager.exportPublicKey(identity.getPublic());
        // Otherwise valid input, including a real key, exceeds the file limit by one byte.
        String content = "#" + "x".repeat(16 * 1024 - key.length() - 1) + "\n" + key;
        Path file = directory.resolve("oversized.pub");
        Files.writeString(file, content, StandardCharsets.UTF_8);
        assertEquals(16 * 1024 + 1, Files.size(file));
        CryptoException fileFailure = assertThrows(CryptoException.class,
                () -> manager.loadPublicKey(file));
        assertInstanceOf(IOException.class, fileFailure.getCause());
        assertEquals(content, Files.readString(file));

        CryptoException textFailure = assertThrows(CryptoException.class,
                () -> manager.importPublicKey("A".repeat(16 * 1024 + 1)));
        assertEquals("Public key text exceeds the 16 KiB limit.", textFailure.getMessage());
    }

    @Test
    void rejectsUnsupportedPublicKeysBeforeWritingFile(@TempDir Path directory) throws Exception {
        KeyPairManager manager = new KeyPairManager();
        KeyPairGenerator smallerRsa = KeyPairGenerator.getInstance("RSA");
        smallerRsa.initialize(2048);
        KeyPairGenerator ec = KeyPairGenerator.getInstance("EC");
        ec.initialize(256);
        Path destination = directory.resolve("unsupported.pub");

        for (PublicKey unsupported : new PublicKey[] {
                smallerRsa.generateKeyPair().getPublic(), ec.generateKeyPair().getPublic()}) {
            String text = Base64.getEncoder().encodeToString(unsupported.getEncoded());
            assertThrows(CryptoException.class, () -> manager.importPublicKey(text));
            assertThrows(IllegalArgumentException.class, () -> manager.exportPublicKey(unsupported));
            assertThrows(IllegalArgumentException.class,
                    () -> manager.savePublicKey(unsupported, destination));
            assertFalse(Files.exists(destination));

            Path source = directory.resolve("unsupported-input.pub");
            Files.writeString(source, text, StandardCharsets.UTF_8);
            assertThrows(CryptoException.class, () -> manager.loadPublicKey(source));
        }
    }

    @Test
    void rejectsUnencodablePublicKeyBeforeWritingFile(@TempDir Path directory) {
        RSAPublicKey original = (RSAPublicKey) identity.getPublic();
        RSAPublicKey unencodable = new RSAPublicKey() {
            @Override public java.math.BigInteger getModulus() { return original.getModulus(); }
            @Override public java.math.BigInteger getPublicExponent() { return original.getPublicExponent(); }
            @Override public String getAlgorithm() { return "RSA"; }
            @Override public String getFormat() { return null; }
            @Override public byte[] getEncoded() { return null; }
        };
        KeyPairManager manager = new KeyPairManager();
        Path file = directory.resolve("unencodable.pub");
        assertThrows(IllegalArgumentException.class, () -> manager.exportPublicKey(unencodable));
        assertThrows(IllegalArgumentException.class, () -> manager.savePublicKey(unencodable, file));
        assertFalse(Files.exists(file));
    }

}
