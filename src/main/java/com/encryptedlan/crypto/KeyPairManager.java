package com.encryptedlan.crypto;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;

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
    
}
