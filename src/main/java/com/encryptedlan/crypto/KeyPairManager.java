package com.encryptedlan.crypto;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.util.Base64;
import java.util.Objects;
import java.util.stream.Collectors;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.spec.X509EncodedKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

public final class KeyPairManager {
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
    public String exportPublicKey(PublicKey publicKey) {
    Objects.requireNonNull(publicKey, "Public key must not be null.");

    byte[] encodedKey = publicKey.getEncoded();

    return Base64.getEncoder().encodeToString(encodedKey);
    }
    
    public PublicKey importPublicKey(String base64) throws CryptoException {
    Objects.requireNonNull(base64, "Public key text must not be null.");

    try {
        byte[] encodedKey = Base64.getDecoder().decode(base64);

        X509EncodedKeySpec specification =
                new X509EncodedKeySpec(encodedKey);

        return KeyFactory.getInstance("RSA")
                .generatePublic(specification);
    } catch (IllegalArgumentException | GeneralSecurityException e) {
        throw new CryptoException("Invalid RSA public key.", e);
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
    public PublicKey loadPublicKey(Path source) throws CryptoException {
        Objects.requireNonNull(source, "Source must not be null.");
        try {
            String text = Files.readString(source, StandardCharsets.UTF_8);
            String base64 = text.lines()
                        .map(String::strip)
                        .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                        .collect(Collectors.joining());
            return importPublicKey(base64);
        }catch (IOException e) {
            throw new CryptoException("Unable to read the public key file.", e);
        }
    }

}
