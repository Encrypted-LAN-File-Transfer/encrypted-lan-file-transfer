package com.encryptedlan.crypto;

import java.security.GeneralSecurityException;
import java.security.InvalidKeyException;
import java.security.Key;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.MGF1ParameterSpec;
import java.util.Arrays;
import java.util.Objects;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;
import javax.crypto.spec.SecretKeySpec;

/**
 * Wraps AES-256 session keys using RSA-3072 OAEP with SHA-256.
 * The caller must explicitly supply the jointly agreed MGF1 digest and label;
 * this primitive defines no handshake profile and performs no peer authentication.
 * OAEP parameters must be pinned by the application, not accepted from an
 * unauthenticated incoming message. Each operation creates its own Cipher.
 */
public final class RsaOaepKeyWrapper {
    private static final String TRANSFORMATION = "RSA/ECB/OAEPWithSHA-256AndMGF1Padding";
    private static final int WRAPPED_KEY_BYTES = 3072 / 8;
    private final OAEPParameterSpec parameters;

    /**
     * Requires explicit SHA-256, MGF1 parameters and a PSpecified label.
     * No provider defaults or automatic retries with other profiles are used.
     * Unsupported provider parameters fail as CryptoException during use.
     */
    public RsaOaepKeyWrapper(OAEPParameterSpec parameters) {
        Objects.requireNonNull(parameters, "OAEP parameters must not be null.");
        if (!"SHA-256".equalsIgnoreCase(parameters.getDigestAlgorithm())
                || !"MGF1".equalsIgnoreCase(parameters.getMGFAlgorithm())
                || !(parameters.getMGFParameters() instanceof MGF1ParameterSpec mgf)
                || !(parameters.getPSource() instanceof PSource.PSpecified label)) {
            throw new IllegalArgumentException(
                    "Explicit SHA-256 OAEP, MGF1 digest and PSpecified label are required.");
        }
        this.parameters = new OAEPParameterSpec("SHA-256", "MGF1",
                new MGF1ParameterSpec(mgf.getDigestAlgorithm()),
                new PSource.PSpecified(label.getValue()));
    }

    /** Invalid local keys are programming/configuration errors (IllegalArgumentException). */
    public byte[] wrapKey(SecretKey sessionKey, PublicKey recipient) throws CryptoException {
        Objects.requireNonNull(sessionKey, "Session key must not be null.");
        Objects.requireNonNull(recipient, "Recipient public key must not be null.");
        if (!(recipient instanceof RSAPublicKey rsa) || rsa.getModulus().bitLength() != 3072) {
            throw new IllegalArgumentException("Recipient public key must be RSA-3072.");
        }
        byte[] encoded = sessionKey.getEncoded();
        if (!"AES".equalsIgnoreCase(sessionKey.getAlgorithm())
                || encoded == null || encoded.length != 32) {
            throw new IllegalArgumentException("An encodable AES-256 session key is required.");
        }

        byte[] material = encoded.clone();
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.WRAP_MODE, recipient, parameters);
            return cipher.wrap(new SecretKeySpec(material, "AES"));
        } catch (GeneralSecurityException e) {
            throw new CryptoException("Unable to wrap AES session key.", e);
        } finally {
            Arrays.fill(material, (byte) 0);
        }
    }

    /**
     * Rejects malformed/tampered ciphertext, wrong recipients/profiles and keys
     * that do not decode to exactly 32 AES bytes. Failure never returns a key.
     * This does not verify the sender: signed-header verification belongs upstream.
     */
    public SecretKey unwrapKey(byte[] wrappedKey, PrivateKey recipient) throws CryptoException {
        Objects.requireNonNull(wrappedKey, "Wrapped key must not be null.");
        Objects.requireNonNull(recipient, "Recipient private key must not be null.");
        if (!(recipient instanceof RSAPrivateKey rsa) || rsa.getModulus().bitLength() != 3072) {
            throw new IllegalArgumentException("Recipient private key must be RSA-3072.");
        }

        byte[] material = null;
        try {
            if (wrappedKey.length != WRAPPED_KEY_BYTES) {
                throw new InvalidKeyException("Invalid wrapped-key length.");
            }
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.UNWRAP_MODE, recipient, parameters);
            Key unwrapped = cipher.unwrap(wrappedKey, "AES", Cipher.SECRET_KEY);
            material = unwrapped.getEncoded();
            if (!(unwrapped instanceof SecretKey) || material == null || material.length != 32) {
                throw new InvalidKeyException("Unwrapped key must contain 32 AES bytes.");
            }
            return new SecretKeySpec(material, "AES");
        } catch (GeneralSecurityException e) {
            throw new CryptoException("Unable to unwrap AES session key.", e);
        } finally {
            if (material != null) {
                Arrays.fill(material, (byte) 0);
            }
        }
    }
}
