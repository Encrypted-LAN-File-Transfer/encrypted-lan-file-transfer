package com.encryptedlan.crypto;
import java.security.GeneralSecurityException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.SignatureException;
import java.util.Objects;
/**
 * Creates and verifies RSA signatures using SHA-256.
 */

public final class SignatureUtil {
    private SignatureUtil() {
    }
    public static byte[] sign(byte[] data, PrivateKey privateKey)
        throws CryptoException {
        Objects.requireNonNull(data, "Data must not be null.");
        Objects.requireNonNull(privateKey, "Private key must not be null.");

        try {
            Signature signer = Signature.getInstance("SHA256withRSA");
            signer.initSign(privateKey);
            signer.update(data);
            return signer.sign();
        } catch (GeneralSecurityException e) {
            throw new CryptoException("Unable to sign data.", e);
        }
    }

    /**
     * Returns false for a mismatched or malformed signature. Key/setup failures
     * throw CryptoException; null arguments throw NullPointerException.
     * The caller must establish trust in the public key separately.
     */
    public static boolean verify(byte[] data, byte[] signature, PublicKey publicKey)
            throws CryptoException {
        Objects.requireNonNull(data, "Data must not be null.");
        Objects.requireNonNull(signature, "Signature must not be null.");
        Objects.requireNonNull(publicKey, "Public key must not be null.");

        try {
            Signature verifier = Signature.getInstance("SHA256withRSA");
            verifier.initVerify(publicKey);
            verifier.update(data);
            try {
                return verifier.verify(signature);
            } catch (SignatureException e) {
                // Untrusted input, including the wrong RSA signature length.
                return false;
            }
        } catch (GeneralSecurityException e) {
            throw new CryptoException("Unable to verify signature.", e);
        }
    }
}
