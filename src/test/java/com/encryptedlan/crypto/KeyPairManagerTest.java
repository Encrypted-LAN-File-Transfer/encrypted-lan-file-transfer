package com.encryptedlan.crypto;

import java.security.KeyPair;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

class KeyPairManagerTest {
    @Test
    void generatesMatchingRsa3072Keys() throws CryptoException {
        KeyPair pair = new KeyPairManager().generate();

        RSAPublicKey publicKey =
                assertInstanceOf(RSAPublicKey.class, pair.getPublic());

        RSAPrivateKey privateKey =
                assertInstanceOf(RSAPrivateKey.class, pair.getPrivate());

        assertEquals(3072, publicKey.getModulus().bitLength());
        assertEquals(publicKey.getModulus(), privateKey.getModulus());
    }

    
}
