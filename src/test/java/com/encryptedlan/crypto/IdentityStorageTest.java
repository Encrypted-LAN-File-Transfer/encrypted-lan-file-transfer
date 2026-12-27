package com.encryptedlan.crypto;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystems;
import java.nio.file.FileSystem;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.net.URI;
import java.security.cert.X509Certificate;
import java.util.Map;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class IdentityStorageTest {
    @TempDir
    static Path fixtures;
    private static Path validFile;
    private static Path smallerKeyFile;
    private static char[] passphrase;
    private final KeyPairManager manager = new KeyPairManager();

    @BeforeAll
    static void createTemporaryFixtures() throws Exception {
        passphrase = UUID.randomUUID().toString().toCharArray();
        validFile = fixtures.resolve("identity.p12");
        smallerKeyFile = fixtures.resolve("smaller.p12");
        generateFixture(validFile, 3072);
        generateFixture(smallerKeyFile, 2048);
    }

    @AfterAll
    static void clearTestPassphrase() {
        if (passphrase != null) {
            Arrays.fill(passphrase, '\0');
        }
    }

    @Test
    void loadsUsableIdentityWithoutChangingFileOrCallerPassphrase() throws Exception {
        char[] originalPassphrase = passphrase.clone();
        byte[] originalDigest = MessageDigest.getInstance("SHA-256")
                .digest(Files.readAllBytes(validFile));
        Identity identity = manager.loadIdentity(validFile, passphrase);
        KeyStore fixture = readFixture();

        assertArrayEquals(fixture.getCertificate("test-identity").getPublicKey().getEncoded(),
                identity.publicKey().getEncoded());
        assertEquals(Fingerprint.of(identity.publicKey()), identity.fingerprint());
        byte[] data = new byte[] {0, 1, (byte) 255};
        assertTrue(SignatureUtil.verify(data,
                SignatureUtil.sign(data, identity.privateKey()), identity.publicKey()));
        assertTrue(Arrays.equals(originalPassphrase, passphrase),
                "The caller's passphrase must remain unchanged.");
        assertArrayEquals(originalDigest, MessageDigest.getInstance("SHA-256")
                .digest(Files.readAllBytes(validFile)));
        Arrays.fill(originalPassphrase, '\0');
    }

    @Test
    void rejectsWrongPassphraseWithPreservedCause() {
        char[] wrong = UUID.randomUUID().toString().toCharArray();
        try {
            CryptoException failure = assertThrows(CryptoException.class,
                    () -> manager.loadIdentity(validFile, wrong));
            assertNotNull(failure.getCause());
            assertEquals("Unable to load identity. Check the file and passphrase.",
                    failure.getMessage());
        } finally {
            Arrays.fill(wrong, '\0');
        }
    }

    @Test
    void rejectsMissingMalformedTruncatedAndTamperedFiles(@TempDir Path directory)
            throws Exception {
        assertThrows(CryptoException.class,
                () -> manager.loadIdentity(directory.resolve("missing.p12"), passphrase));
        byte[] encoded = Files.readAllBytes(validFile);
        byte[] tampered = encoded.clone();
        tampered[tampered.length - 1] ^= 1;
        Path file = directory.resolve("damaged.p12");
        for (byte[] invalid : new byte[][] {
                new byte[0], new byte[] {1, 2, 3},
                Arrays.copyOf(encoded, encoded.length / 2), tampered}) {
            Files.write(file, invalid);
            assertThrows(CryptoException.class, () -> manager.loadIdentity(file, passphrase));
        }
    }

    @Test
    void rejectsEmptyCertificateOnlyAndSecretKeyStores(@TempDir Path directory)
            throws Exception {
        KeyStore empty = KeyStore.getInstance("PKCS12");
        empty.load(null, passphrase);
        Path emptyFile = directory.resolve("empty.p12");
        writeStore(empty, emptyFile);
        assertThrows(CryptoException.class, () -> manager.loadIdentity(emptyFile, passphrase));

        empty.setCertificateEntry("public-only", readFixture().getCertificate("test-identity"));
        Path certificateOnly = directory.resolve("certificate-only.p12");
        writeStore(empty, certificateOnly);
        assertThrows(CryptoException.class,
                () -> manager.loadIdentity(certificateOnly, passphrase));

        KeyStore secret = KeyStore.getInstance("PKCS12");
        secret.load(null, passphrase);
        secret.setKeyEntry("aes-only", new SecretKeySpec(new byte[32], "AES"), passphrase, null);
        Path secretOnly = directory.resolve("secret-only.p12");
        writeStore(secret, secretOnly);
        assertThrows(CryptoException.class, () -> manager.loadIdentity(secretOnly, passphrase));
    }

    @Test
    void rejectsMultipleKeyEntriesInsteadOfGuessing(@TempDir Path directory) throws Exception {
        KeyStore store = readFixture();
        store.setKeyEntry("second-identity", store.getKey("test-identity", passphrase),
                passphrase, store.getCertificateChain("test-identity"));
        Path file = directory.resolve("ambiguous.p12");
        writeStore(store, file);

        CryptoException failure = assertThrows(CryptoException.class,
                () -> manager.loadIdentity(file, passphrase));
        assertEquals("Identity file contains multiple key entries.", failure.getMessage());
    }

    @Test
    void rejectsIdentityThatViolatesRsa3072Requirement() {
        CryptoException failure = assertThrows(CryptoException.class,
                () -> manager.loadIdentity(smallerKeyFile, passphrase));
        assertInstanceOf(IllegalArgumentException.class, failure.getCause());
    }

    @Test
    void rejectsDifferentPrivateKeyPassphrase(@TempDir Path directory) throws Exception {
        KeyStore store = readFixture();
        char[] different = UUID.randomUUID().toString().toCharArray();
        try {
            store.setKeyEntry("test-identity", store.getKey("test-identity", passphrase),
                    different, store.getCertificateChain("test-identity"));
            Path file = directory.resolve("different-password.p12");
            writeStore(store, file);
            CryptoException failure = assertThrows(CryptoException.class,
                    () -> manager.loadIdentity(file, passphrase));
            assertNotNull(failure.getCause());
        } finally {
            Arrays.fill(different, '\0');
        }
    }

    @Test
    void rejectsNullAndEmptyArguments() {
        assertThrows(NullPointerException.class, () -> manager.loadIdentity(null, passphrase));
        assertThrows(NullPointerException.class, () -> manager.loadIdentity(validFile, null));
        assertThrows(IllegalArgumentException.class,
                () -> manager.loadIdentity(validFile, new char[0]));
    }

    @Test
    void savesReloadableIdentityWithPrivatePermissions(@TempDir Path directory) throws Exception {
        Identity original = manager.loadIdentity(validFile, passphrase);
        X509Certificate certificate = fixtureCertificate();
        Path saved = directory.resolve("saved.p12");
        char[] savingPassphrase = UUID.randomUUID().toString().toCharArray();
        char[] originalPassphrase = savingPassphrase.clone();
        try {
            manager.saveIdentity(original, certificate, saved, savingPassphrase);
            assertTrue(Arrays.equals(originalPassphrase, savingPassphrase),
                    "Saving must not modify the caller's passphrase.");
            Identity reloaded = manager.loadIdentity(saved, savingPassphrase);
            assertEquals(original.fingerprint(), reloaded.fingerprint());
            byte[] data = new byte[] {0, 1, (byte) 255};
            assertTrue(SignatureUtil.verify(data,
                    SignatureUtil.sign(data, reloaded.privateKey()), original.publicKey()));
            assertThrows(CryptoException.class, () -> manager.loadIdentity(saved, passphrase));

            if (Files.getFileAttributeView(saved, PosixFileAttributeView.class) != null) {
                assertEquals(PosixFilePermissions.fromString("rw-------"),
                        Files.getPosixFilePermissions(saved));
            } else {
                AclFileAttributeView view = Files.getFileAttributeView(saved, AclFileAttributeView.class);
                assertNotNull(view, "Private identity files require POSIX permissions or ACLs.");
                String account = System.getProperty("user.name");
                if (System.getProperty("os.name").startsWith("Windows") && !account.contains("\\")) {
                    account = System.getenv("USERDOMAIN") + "\\" + account;
                }
                var expectedUser = saved.getFileSystem().getUserPrincipalLookupService()
                        .lookupPrincipalByName(account);
                var acl = view.getAcl();
                assertFalse(acl.isEmpty());
                assertTrue(acl.stream().allMatch(entry -> entry.type() == AclEntryType.ALLOW
                        && entry.principal().equals(expectedUser)),
                        "The file ACL must grant access only to the current account.");
            }
        } finally {
            Arrays.fill(savingPassphrase, '\0');
            Arrays.fill(originalPassphrase, '\0');
        }
    }

    @Test
    void savingRefusesToOverwriteExistingFile(@TempDir Path directory) throws Exception {
        Identity identity = manager.loadIdentity(validFile, passphrase);
        X509Certificate certificate = fixtureCertificate();
        Path existing = directory.resolve("existing.p12");
        Files.writeString(existing, "existing file");

        CryptoException failure = assertThrows(CryptoException.class,
                () -> manager.saveIdentity(identity, certificate, existing, passphrase));
        assertInstanceOf(FileAlreadyExistsException.class, failure.getCause());
        assertEquals("existing file", Files.readString(existing));
    }

    @Test
    void savingRejectsCertificateForAnotherIdentityBeforeCreatingFile(@TempDir Path directory)
            throws Exception {
        Identity identity = manager.loadIdentity(validFile, passphrase);
        KeyStore smaller = KeyStore.getInstance("PKCS12");
        try (InputStream input = Files.newInputStream(smallerKeyFile)) {
            smaller.load(input, passphrase);
        }
        X509Certificate wrong = (X509Certificate) smaller.getCertificate("test-identity");
        Path file = directory.resolve("mismatched.p12");
        assertThrows(IllegalArgumentException.class,
                () -> manager.saveIdentity(identity, wrong, file, passphrase));
        assertFalse(Files.exists(file));
    }

    @Test
    void savingReportsMissingParentAndUnsupportedPermissions(@TempDir Path directory)
            throws Exception {
        Identity identity = manager.loadIdentity(validFile, passphrase);
        X509Certificate certificate = fixtureCertificate();
        Path missingParent = directory.resolve("missing/identity.p12");
        assertThrows(CryptoException.class,
                () -> manager.saveIdentity(identity, certificate, missingParent, passphrase));
        assertFalse(Files.exists(missingParent));
        assertThrows(CryptoException.class,
                () -> manager.saveIdentity(identity, certificate, directory.getRoot(), passphrase));

        // ZIP filesystems offer neither POSIX permissions nor Windows-style ACLs.
        URI zip = URI.create("jar:" + directory.resolve("unsupported.zip").toUri());
        try (FileSystem filesystem = FileSystems.newFileSystem(zip, Map.of("create", "true"))) {
            Path insideZip = filesystem.getPath("/identity.p12");
            assertThrows(CryptoException.class,
                    () -> manager.saveIdentity(identity, certificate, insideZip, passphrase));
            assertFalse(Files.exists(insideZip));
        }
    }

    @Test
    void savingRejectsMissingArgumentsAndEmptyPassphrase(@TempDir Path directory) throws Exception {
        Identity identity = manager.loadIdentity(validFile, passphrase);
        X509Certificate certificate = fixtureCertificate();
        Path file = directory.resolve("identity.p12");
        assertThrows(NullPointerException.class,
                () -> manager.saveIdentity(null, certificate, file, passphrase));
        assertThrows(NullPointerException.class,
                () -> manager.saveIdentity(identity, null, file, passphrase));
        assertThrows(NullPointerException.class,
                () -> manager.saveIdentity(identity, certificate, null, passphrase));
        assertThrows(NullPointerException.class,
                () -> manager.saveIdentity(identity, certificate, file, null));
        assertThrows(IllegalArgumentException.class,
                () -> manager.saveIdentity(identity, certificate, file, new char[0]));
        assertFalse(Files.exists(file));
    }

    private static X509Certificate fixtureCertificate() throws Exception {
        return (X509Certificate) readFixture().getCertificate("test-identity");
    }

    private static KeyStore readFixture() throws Exception {
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (InputStream input = Files.newInputStream(validFile)) {
            store.load(input, passphrase);
        }
        return store;
    }

    private static void writeStore(KeyStore store, Path file) throws Exception {
        try (OutputStream output = Files.newOutputStream(file)) {
            store.store(output, passphrase);
        }
    }

    private static void generateFixture(Path file, int keySize) throws Exception {
        String executable = System.getProperty("os.name").startsWith("Windows")
                ? "keytool.exe" : "keytool";
        Path keytool = Path.of(System.getProperty("java.home"), "bin", executable);
        assertTrue(Files.isRegularFile(keytool), "Tests require the JDK keytool executable.");
        ProcessBuilder builder = new ProcessBuilder(keytool.toString(), "-genkeypair",
                "-alias", "test-identity", "-keyalg", "RSA", "-keysize", Integer.toString(keySize),
                "-sigalg", "SHA256withRSA", "-dname", "CN=Temporary test identity",
                "-validity", "2", "-storetype", "PKCS12", "-keystore", file.toString(),
                "-storepass:env", "ELAN_TEST_STORE_PASSWORD", "-noprompt");
        // Temporary test credential only; never put a passphrase in process arguments or logs.
        builder.environment().put("ELAN_TEST_STORE_PASSWORD", new String(passphrase));
        builder.redirectOutput(ProcessBuilder.Redirect.DISCARD);
        builder.redirectError(ProcessBuilder.Redirect.DISCARD);
        Process process = builder.start();
        try {
            process.getOutputStream().close();
            assertTrue(process.waitFor(45, TimeUnit.SECONDS), "keytool fixture generation timed out.");
            assertEquals(0, process.exitValue(), "keytool fixture generation failed.");
        } finally {
            builder.environment().remove("ELAN_TEST_STORE_PASSWORD");
            if (process.isAlive()) {
                process.destroyForcibly();
                process.waitFor(5, TimeUnit.SECONDS);
            }
        }
    }
}
