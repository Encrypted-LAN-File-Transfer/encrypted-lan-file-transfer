package com.encryptedlan.crypto;

import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;

public class SessionKey {

    private static final int KEY_SIZE = 256;
    private final SecretKey key;
    public SessionKey() throws NoSuchAlgorithmException {
        KeyGenerator generator = KeyGenerator.getInstance("AES");
        generator.init(KEY_SIZE, new SecureRandom());
        this.key = generator.generateKey();
    }

    public SecretKey getKey() {
        return key;
    }
}