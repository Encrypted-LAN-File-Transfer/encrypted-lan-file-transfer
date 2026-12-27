package com.encryptedlan.crypto;

import static org.junit.jupiter.api.Assertions.*;

import java.io.InputStream;
import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPublicKey;
import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class IdentityCreationTest {
    private final KeyPairManager manager = new KeyPairManager();

    @Test
    void createsReloadableIdentityWithSelfSignedNonCaCertificate(@TempDir Path directory)
            throws Exception {
        Path file = directory.resolve("identity.p12");
        char[] password = UUID.randomUUID().toString().toCharArray();
        char[] original = password.clone();
        try {
            Identity created = manager.createIdentity(file, password);
            assertTrue(Arrays.equals(original, password), "Caller passphrase must remain unchanged.");
            Identity reloaded = manager.loadIdentity(file, password);
            assertEquals(created.fingerprint(), reloaded.fingerprint());
            byte[] message = new byte[] {0, 1, (byte) 255};
            assertTrue(SignatureUtil.verify(message,
                    SignatureUtil.sign(message, reloaded.privateKey()), created.publicKey()));

            // Read using the JDK's PKCS12 implementation, independently of the builder.
            KeyStore store = KeyStore.getInstance("PKCS12");
            try (InputStream input = Files.newInputStream(file)) {
                store.load(input, password);
            }
            assertEquals(1, store.size());
            assertTrue(store.isKeyEntry("identity"));
            X509Certificate certificate = (X509Certificate) store.getCertificate("identity");
            certificate.checkValidity();
            certificate.verify(created.publicKey());
            assertEquals(certificate.getIssuerX500Principal(), certificate.getSubjectX500Principal());
            assertEquals("CN=Encrypted LAN File Transfer", certificate.getSubjectX500Principal().getName());
            assertEquals(3, certificate.getVersion());
            assertEquals("SHA256withRSA", certificate.getSigAlgName());
            assertEquals(-1, certificate.getBasicConstraints());
            assertTrue(certificate.getSerialNumber().signum() > 0);
            assertTrue(certificate.getSerialNumber().bitLength() <= 160);
            boolean[] usage = certificate.getKeyUsage();
            assertNotNull(usage);
            assertTrue(usage[0]); // digitalSignature
            assertTrue(usage[2]); // keyEncipherment
            assertFalse(usage[5]); // keyCertSign
            assertEquals(3072, ((RSAPublicKey) certificate.getPublicKey()).getModulus().bitLength());
            assertArrayEquals(created.publicKey().getEncoded(), certificate.getPublicKey().getEncoded());
        } finally {
            Arrays.fill(password, '\0');
            Arrays.fill(original, '\0');
        }
    }

    @Test
    void neverReplacesExistingIdentityOrDamagedFile(@TempDir Path directory) throws Exception {
        Path file = directory.resolve("identity.p12");
        char[] password = UUID.randomUUID().toString().toCharArray();
        try {
            Identity original = manager.createIdentity(file, password);
            byte[] before = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file));
            CryptoException existing = assertThrows(CryptoException.class,
                    () -> manager.createIdentity(file, password));
            assertInstanceOf(FileAlreadyExistsException.class, existing.getCause());
            assertArrayEquals(before, MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
            assertEquals(original.fingerprint(), manager.loadIdentity(file, password).fingerprint());

            Path damaged = directory.resolve("damaged.p12");
            byte[] damagedBytes = new byte[] {1, 2, 3};
            Files.write(damaged, damagedBytes);
            assertThrows(CryptoException.class, () -> manager.createIdentity(damaged, password));
            assertArrayEquals(damagedBytes, Files.readAllBytes(damaged));
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    @Test
    void rejectsInvalidArgumentsAndReportsStorageFailure(@TempDir Path directory) {
        Path file = directory.resolve("identity.p12");
        char[] password = UUID.randomUUID().toString().toCharArray();
        try {
            assertThrows(NullPointerException.class, () -> manager.createIdentity(null, password));
            assertThrows(NullPointerException.class, () -> manager.createIdentity(file, null));
            assertThrows(IllegalArgumentException.class,
                    () -> manager.createIdentity(file, new char[0]));
            assertFalse(Files.exists(file));
            Path missingParent = directory.resolve("missing/identity.p12");
            CryptoException failure = assertThrows(CryptoException.class,
                    () -> manager.createIdentity(missingParent, password));
            assertInstanceOf(IOException.class, failure.getCause());
            assertFalse(Files.exists(missingParent));
        } finally {
            Arrays.fill(password, '\0');
        }
    }
}
