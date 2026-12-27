package com.encryptedlan.crypto;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.Key;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.interfaces.RSAPublicKey;
import java.math.BigInteger;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Base64;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.spec.X509EncodedKeySpec;
import java.io.IOException;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.nio.file.attribute.UserPrincipal;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x509.BasicConstraints;
import org.bouncycastle.asn1.x509.Extension;
import org.bouncycastle.asn1.x509.KeyUsage;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.OperatorCreationException;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;

public final class KeyPairManager {
    // Local import limit, including comments/whitespace; not a network frame limit.
    private static final int MAX_PUBLIC_KEY_INPUT = 16 * 1024;

    /**
     * First-launch operation: generates RSA-3072 keys, creates a self-signed X.509
     * storage certificate, and saves a NEW private PKCS12 file before returning.
     * Uses the same permissions and passphrase rules as {@link #saveIdentity}.
     * Never loads, replaces or repairs an existing identity; use loadIdentity on
     * later launches and surface load failures to the user.
     *
     * <p>The certificate is a local container, not a CA-issued identity or a trust
     * decision. Its fixed subject contains no username or other personal data.
     * It is valid from five minutes before creation through 3650 days afterwards;
     * this local certificate profile does not change transfer timestamp rules.
     * RSA generation and disk I/O must run off the JavaFX application thread.
     * The destination parent must already exist and be controlled by the user.
     */
    public Identity createIdentity(Path destination, char[] passphrase) throws CryptoException {
        Objects.requireNonNull(destination, "Destination must not be null.");
        Objects.requireNonNull(passphrase, "Passphrase must not be null.");
        if (passphrase.length == 0) {
            throw new IllegalArgumentException("Passphrase must not be empty.");
        }
        char[] passwordCopy = passphrase.clone();
        try {
            Identity identity = new Identity(generate());
            X509Certificate certificate = createStorageCertificate(identity);
            saveIdentity(identity, certificate, destination, passwordCopy);
            return identity;
        } finally {
            Arrays.fill(passwordCopy, '\0');
        }
    }

    private static X509Certificate createStorageCertificate(Identity identity) throws CryptoException {
        Instant now = Instant.now();
        X500Name subject = new X500Name("CN=Encrypted LAN File Transfer");
        BigInteger serial = new BigInteger(159, new SecureRandom()).add(BigInteger.ONE);
        try {
            var builder = new JcaX509v3CertificateBuilder(subject, serial,
                    Date.from(now.minus(Duration.ofMinutes(5))),
                    Date.from(now.plus(Duration.ofDays(3650))), subject, identity.publicKey());
            builder.addExtension(Extension.basicConstraints, true, new BasicConstraints(false));
            builder.addExtension(Extension.keyUsage, true,
                    new KeyUsage(KeyUsage.digitalSignature | KeyUsage.keyEncipherment));
            var signer = new JcaContentSignerBuilder("SHA256withRSA").build(identity.privateKey());
            // JCA performs signing and conversion; no global BC provider is registered.
            return new JcaX509CertificateConverter().getCertificate(builder.build(signer));
        } catch (GeneralSecurityException | OperatorCreationException | IOException e) {
            throw new CryptoException("Unable to create the local identity certificate.", e);
        }
    }

    public KeyPair generate() throws CryptoException {
        try {
            KeyPairGenerator generator =
                    KeyPairGenerator.getInstance("RSA");

            generator.initialize(3072);

            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException e) {
            throw new CryptoException("RSA is unavailable.", e);
        }
    }
    /**
     * Exports an RSA-3072 public key as Base64 X.509 SubjectPublicKeyInfo.
     * Unsupported local keys or non-exportable encodings are configuration
     * errors, reported before savePublicKey creates a destination file.
     */
    public String exportPublicKey(PublicKey publicKey) {
        Objects.requireNonNull(publicKey, "Public key must not be null.");
        requireRsa3072PublicKey(publicKey);
        byte[] encodedKey = publicKey.getEncoded();
        if (!"X.509".equalsIgnoreCase(publicKey.getFormat())
                || encodedKey == null || encodedKey.length == 0) {
            throw new IllegalArgumentException("Public key must support X.509 encoding.");
        }
        return Base64.getEncoder().encodeToString(encodedKey);
    }

    /** Rejects malformed input and keys outside the project's RSA-3072 profile. */
    public PublicKey importPublicKey(String base64) throws CryptoException {
        Objects.requireNonNull(base64, "Public key text must not be null.");
        if (base64.length() > MAX_PUBLIC_KEY_INPUT) {
            throw new CryptoException("Public key text exceeds the 16 KiB limit.");
        }
        try {
            byte[] encodedKey = Base64.getDecoder().decode(base64);
            X509EncodedKeySpec specification = new X509EncodedKeySpec(encodedKey);
            PublicKey publicKey = KeyFactory.getInstance("RSA").generatePublic(specification);
            requireRsa3072PublicKey(publicKey);
            return publicKey;
        } catch (IllegalArgumentException | GeneralSecurityException e) {
            throw new CryptoException("Invalid RSA-3072 public key.", e);
        }
    }

    private static void requireRsa3072PublicKey(PublicKey publicKey) {
        if (!(publicKey instanceof RSAPublicKey rsa)
                || !"RSA".equalsIgnoreCase(publicKey.getAlgorithm())
                || rsa.getModulus().bitLength() != 3072) {
            throw new IllegalArgumentException("Public key must be RSA-3072.");
        }
    }
    public void savePublicKey(PublicKey publicKey, Path destination)
            throws CryptoException {
        Objects.requireNonNull(destination, "Destination must not be null.");
        String text = exportPublicKey(publicKey) + "\n";
        try {
            Files.writeString(
                destination,
                text,
                StandardCharsets.UTF_8,
                StandardOpenOption.CREATE_NEW
            );
        } catch (IOException e) {
            throw new CryptoException("Unable to save the public key.", e);
        }
    }
    /** Loads at most 16 KiB of strict UTF-8, including comments and whitespace. */
    public PublicKey loadPublicKey(Path source) throws CryptoException {
        Objects.requireNonNull(source, "Source must not be null.");
        try (InputStream input = Files.newInputStream(source)) {
            // Reading one extra byte detects oversize files without loading the remainder.
            // A size pre-check alone would not bound a file that grows during the read.
            byte[] bytes = input.readNBytes(MAX_PUBLIC_KEY_INPUT + 1);
            if (bytes.length > MAX_PUBLIC_KEY_INPUT) {
                throw new IOException("Public key file exceeds the 16 KiB limit.");
            }
            String text = StandardCharsets.UTF_8.newDecoder()
                    .decode(ByteBuffer.wrap(bytes)).toString();
            String base64 = text.lines()
                        .map(String::strip)
                        .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                        .collect(Collectors.joining());
            return importPublicKey(base64);
        }catch (IOException e) {
            throw new CryptoException("Unable to read the public key file.", e);
        }
    }

    /**
     * Loads an existing PKCS12 identity with exactly one private-key entry.
     * The same nonempty passphrase must protect the store and the key entry.
     * Its certificate supplies the public key; it is not a peer trust decision.
     * The caller's passphrase is not modified or retained. Callers should clear
     * their own array once it is no longer needed.
     *
     * @throws NullPointerException if source or passphrase is null
     * @throws IllegalArgumentException if passphrase is empty
     * @throws CryptoException if the file cannot be unlocked or has no unique,
     *         valid RSA-3072 identity
     */
    public Identity loadIdentity(Path source, char[] passphrase) throws CryptoException {
        Objects.requireNonNull(source, "Source must not be null.");
        Objects.requireNonNull(passphrase, "Passphrase must not be null.");
        if (passphrase.length == 0) {
            throw new IllegalArgumentException("Passphrase must not be empty.");
        }

        char[] passwordCopy = passphrase.clone();
        try (InputStream input = Files.newInputStream(source)) {
            KeyStore store = KeyStore.getInstance("PKCS12");
            store.load(input, passwordCopy);

            String identityAlias = null;
            Enumeration<String> aliases = store.aliases();
            while (aliases.hasMoreElements()) {
                String alias = aliases.nextElement();
                if (store.isKeyEntry(alias)) {
                    if (identityAlias != null) {
                        throw new CryptoException("Identity file contains multiple key entries.");
                    }
                    identityAlias = alias;
                }
            }
            if (identityAlias == null) {
                throw new CryptoException("Identity file contains no private-key entry.");
            }

            Key key = store.getKey(identityAlias, passwordCopy);
            Certificate certificate = store.getCertificate(identityAlias);
            if (!(key instanceof PrivateKey privateKey) || certificate == null) {
                throw new CryptoException("Identity entry requires a private key and certificate.");
            }
            return new Identity(new KeyPair(certificate.getPublicKey(), privateKey));
        } catch (IOException | GeneralSecurityException | IllegalArgumentException e) {
            // Wrong passwords and damaged files can have similar provider errors.
            throw new CryptoException(
                    "Unable to load identity. Check the file and passphrase.", e);
        } finally {
            Arrays.fill(passwordCopy, '\0');
        }
    }

    /**
     * Saves an identity with its supplied matching X.509 certificate to a NEW
     * PKCS12 file. The same nonempty passphrase protects the store and key.
     * Does not create a certificate or establish trust in one.
     * Permissions are restricted at creation: POSIX 0600 or a Windows-style ACL
     * granting access only to the current account. Unsupported filesystems fail
     * without falling back to broader permissions. Existing files are never replaced.
     * The destination directory must already exist and be controlled by the user.
     * A process crash or power loss can still leave an incomplete new file.
     *
     * @throws NullPointerException if any argument is null
     * @throws IllegalArgumentException if the passphrase is empty or certificate
     *         does not contain this identity's public key
     * @throws CryptoException if protection or file creation/writing fails
     */
    public void saveIdentity(Identity identity, X509Certificate certificate,
            Path destination, char[] passphrase) throws CryptoException {
        Objects.requireNonNull(identity, "Identity must not be null.");
        Objects.requireNonNull(certificate, "Certificate must not be null.");
        Objects.requireNonNull(destination, "Destination must not be null.");
        Objects.requireNonNull(passphrase, "Passphrase must not be null.");
        if (passphrase.length == 0) {
            throw new IllegalArgumentException("Passphrase must not be empty.");
        }
        if (!Arrays.equals(identity.publicKey().getEncoded(),
                certificate.getPublicKey().getEncoded())) {
            throw new IllegalArgumentException("Certificate does not match the identity.");
        }

        char[] passwordCopy = passphrase.clone();
        try {
            KeyStore store = KeyStore.getInstance("PKCS12");
            store.load(null, passwordCopy);
            store.setKeyEntry("identity", identity.privateKey(), passwordCopy,
                    new Certificate[] {certificate});
            ByteArrayOutputStream encrypted = new ByteArrayOutputStream();
            store.store(encrypted, passwordCopy);
            writePrivateIdentity(destination, encrypted.toByteArray());
        } catch (IOException | GeneralSecurityException
                | UnsupportedOperationException | SecurityException e) {
            throw new CryptoException("Unable to save the protected identity.", e);
        } finally {
            Arrays.fill(passwordCopy, '\0');
        }
    }

    private static void writePrivateIdentity(Path destination, byte[] encrypted)
            throws IOException {
        Path absolute = destination.toAbsolutePath();
        if (absolute.getParent() == null) {
            throw new IOException("Identity destination must be a file within a directory.");
        }
        FileAttribute<?> permissions = privateFilePermissions(absolute.getParent());
        boolean created = false;
        try {
            try (SeekableByteChannel output = Files.newByteChannel(absolute,
                    EnumSet.of(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE),
                    permissions)) {
                created = true;
                ByteBuffer bytes = ByteBuffer.wrap(encrypted);
                while (bytes.hasRemaining()) {
                    output.write(bytes);
                }
            }
        } catch (IOException | RuntimeException failure) {
            if (created) {
                try {
                    Files.deleteIfExists(absolute);
                } catch (IOException | SecurityException cleanupFailure) {
                    failure.addSuppressed(cleanupFailure);
                }
            }
            throw failure;
        }
    }

    private static FileAttribute<?> privateFilePermissions(Path directory) throws IOException {
        if (Files.getFileStore(directory).supportsFileAttributeView(PosixFileAttributeView.class)) {
            return PosixFilePermissions.asFileAttribute(
                    PosixFilePermissions.fromString("rw-------"));
        }
        if (Files.getFileStore(directory).supportsFileAttributeView(AclFileAttributeView.class)) {
            String account = System.getProperty("user.name");
            if (System.getProperty("os.name").startsWith("Windows")) {
                String domain = System.getenv("USERDOMAIN");
                if (domain == null || domain.isBlank()) {
                    throw new IOException("Cannot resolve the current Windows account domain.");
                }
                // A bare username can resolve to a domain when the PC has the same name.
                if (!account.contains("\\")) {
                    account = domain + "\\" + account;
                }
            }
            UserPrincipal currentUser = directory.getFileSystem().getUserPrincipalLookupService()
                    .lookupPrincipalByName(account);
            List<AclEntry> acl = List.of(AclEntry.newBuilder()
                    .setType(AclEntryType.ALLOW)
                    .setPrincipal(currentUser)
                    .setPermissions(EnumSet.allOf(AclEntryPermission.class))
                    .build());
            return new FileAttribute<List<AclEntry>>() {
                @Override
                public String name() {
                    return "acl:acl";
                }

                @Override
                public List<AclEntry> value() {
                    return acl;
                }
            };
        }
        throw new IOException("Filesystem cannot enforce private identity-file permissions.");
    }

}
