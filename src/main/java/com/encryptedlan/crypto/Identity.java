package com.encryptedlan.crypto;

import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.util.Objects;

/**
 * An unlocked, in-memory RSA-3072 identity and its public-key fingerprint.
 * This class does not save keys or retain a passphrase. Callers must never log
 * or transmit the private key returned by {@link #privateKey()}.
 */
public final class Identity {
    private final PublicKey publicKey;
    private final PrivateKey privateKey;
    private final String fingerprint;

    /**
     * @throws NullPointerException if the pair or either key is null
     * @throws IllegalArgumentException if the keys are not matching RSA-3072 keys
     * @throws CryptoException if a cryptographic operation fails
     */
    public Identity(KeyPair keyPair) throws CryptoException {
        Objects.requireNonNull(keyPair, "Key pair must not be null.");
        PublicKey publicKey = Objects.requireNonNull(
                keyPair.getPublic(), "Public key must not be null.");
        PrivateKey privateKey = Objects.requireNonNull(
                keyPair.getPrivate(), "Private key must not be null.");

        if (!(publicKey instanceof RSAPublicKey rsaPublic)
                || !(privateKey instanceof RSAPrivateKey rsaPrivate)) {
            throw new IllegalArgumentException("Identity requires RSA keys.");
        }
        if (rsaPublic.getModulus().bitLength() != 3072
                || rsaPrivate.getModulus().bitLength() != 3072) {
            throw new IllegalArgumentException("Identity requires RSA-3072 keys.");
        }
        if (!rsaPublic.getModulus().equals(rsaPrivate.getModulus())) {
            throw new IllegalArgumentException("Identity keys do not match.");
        }

        // A local consistency check, never a protocol message or saved signature.
        // Equal moduli alone do not prove that the key exponents correspond.
        byte[] checkData = publicKey.getEncoded();
        byte[] signature = SignatureUtil.sign(checkData, privateKey);
        if (!SignatureUtil.verify(checkData, signature, publicKey)) {
            throw new IllegalArgumentException("Identity keys do not match.");
        }

        this.publicKey = publicKey;
        this.privateKey = privateKey;
        this.fingerprint = Fingerprint.of(publicKey);
    }

    public PublicKey publicKey() {
        return publicKey;
    }

    public PrivateKey privateKey() {
        return privateKey;
    }

    /** Returns the 64-character lowercase hexadecimal storage fingerprint. */
    public String fingerprint() {
        return fingerprint;
    }

    /** Includes only the public fingerprint, never key material. */
    @Override
    public String toString() {
        return "Identity[fingerprint=" + fingerprint + "]";
    }
}
