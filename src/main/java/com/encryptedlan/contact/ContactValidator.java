
package com.encryptedlan.contact;

import java.util.Objects;
import com.encryptedlan.crypto.Fingerprint;
import com.encryptedlan.crypto.CryptoException;

public final class ContactValidator {

    private ContactValidator() {
        // Utility class
    }

    public static void validate(Contact contact) {
        Objects.requireNonNull(contact, "Contact must not be null");

        validateAlias(contact.alias());
        validateHost(contact.host());
        validatePort(contact.port());
        validateFingerprint(contact.fingerprint());
        validateFingerprintMatchesKey(contact.publicKey(),contact.fingerprint());

        Objects.requireNonNull(
                contact.publicKey(),
                "Public key must not be null");
    }

    public static void validateAlias(String alias) {
        if (alias == null || alias.isBlank()) {
            throw new IllegalArgumentException(
                    "Contact alias must not be empty");
        }

        if (alias.length() > 100) {
            throw new IllegalArgumentException(
                    "Contact alias must not exceed 100 characters");
        }
    }

    public static void validateHost(String host) {
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException(
                    "Contact host must not be empty");
        }

        if (host.length() > 253) {
            throw new IllegalArgumentException(
                    "Contact host must not exceed 253 characters");
        }
    }

    public static void validatePort(int port) {
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException(
                    "Port must be between 1 and 65535");
        }
    }

    public static void validateFingerprint(String fingerprint) {
        if (fingerprint == null ||
                !fingerprint.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException(
                    "Fingerprint must contain 64 lowercase hexadecimal characters");
        }
    }


    public static void validateFingerprintMatchesKey(
        java.security.PublicKey publicKey,
        String fingerprint) {

        Objects.requireNonNull(publicKey, "Public key must not be null");

    validateFingerprint(fingerprint);

    try {
        String expectedFingerprint = Fingerprint.of(publicKey);

        if (!expectedFingerprint.equals(fingerprint)) {
            throw new IllegalArgumentException(
                "Fingerprint does not match the public key"
            );
        }
    } catch (CryptoException e) {
        throw new IllegalArgumentException(
            "Unable to calculate public key fingerprint", e
        );
    }
}
}
