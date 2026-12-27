package com.encryptedlan.crypto;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Locale;
/**
 * Calculates SHA-256 fingerprints of encoded public keys.
 */

public final class Fingerprint {
    private Fingerprint() {
        
}
/** Fails explicitly if the provider cannot supply bytes to fingerprint. */
public static String of(PublicKey key) throws CryptoException {
    Objects.requireNonNull(key, "Public key must not be null.");

    try {
        byte[] encodedKey = key.getEncoded();
        if (encodedKey == null || encodedKey.length == 0) {
            throw new CryptoException("Public key has no encoded representation.");
        }
        byte[] hash = MessageDigest.getInstance("SHA-256")
                .digest(encodedKey);

        return HexFormat.of().formatHex(hash);
    } catch (NoSuchAlgorithmException e) {
        throw new CryptoException("SHA-256 is unavailable.", e);
    }
}
public static String formatForDisplay(String fingerprint) {
    Objects.requireNonNull(fingerprint, "Fingerprint must not be null.");

    if (!fingerprint.matches("[0-9a-f]{64}")) {
        throw new IllegalArgumentException(
                "Fingerprint must contain exactly 64 lowercase hexadecimal characters."
        );
    }

    String uppercase = fingerprint.toUpperCase(Locale.ROOT);
    StringBuilder result = new StringBuilder();

    for (int i = 0; i < uppercase.length(); i += 4) {
        if (i > 0) {
            result.append(' ');
        }

        result.append(uppercase, i, i + 4);
    }

    return result.toString();
}

}


    

