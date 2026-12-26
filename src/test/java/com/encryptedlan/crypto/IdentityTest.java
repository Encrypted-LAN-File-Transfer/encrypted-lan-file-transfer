package com.encryptedlan.crypto;

import java.math.BigInteger;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.RSAPublicKeySpec;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class IdentityTest {
    private static KeyPair pair;
    private static KeyPair otherPair;

    @BeforeAll
    static void generateKeys() throws CryptoException {
        KeyPairManager manager = new KeyPairManager();
        pair = manager.generate();
        otherPair = manager.generate();
    }

    @Test
    void retainsMatchingKeysFingerprintAndSafeDescription() throws CryptoException {
        Identity identity = new Identity(pair);

        assertSame(pair.getPublic(), identity.publicKey());
        assertSame(pair.getPrivate(), identity.privateKey());
        assertEquals(Fingerprint.of(pair.getPublic()), identity.fingerprint());
        assertEquals("Identity[fingerprint=" + identity.fingerprint() + "]",
                identity.toString());

        byte[] data = new byte[] {0, 1, (byte) 255};
        byte[] signature = SignatureUtil.sign(data, identity.privateKey());
        assertTrue(SignatureUtil.verify(data, signature, identity.publicKey()));
    }

    @Test
    void rejectsKeysFromDifferentIdentities() {
        assertThrows(IllegalArgumentException.class,
                () -> new Identity(new KeyPair(pair.getPublic(), otherPair.getPrivate())));
    }

    @Test
    void rejectsMismatchedExponentsEvenWithSameModulus() throws Exception {
        RSAPublicKey original = (RSAPublicKey) pair.getPublic();
        PublicKey altered = KeyFactory.getInstance("RSA").generatePublic(
                new RSAPublicKeySpec(original.getModulus(), BigInteger.valueOf(3)));

        assertThrows(IllegalArgumentException.class,
                () -> new Identity(new KeyPair(altered, pair.getPrivate())));
    }

    @Test
    void rejectsOtherAlgorithmsAndWrongRsaSize() throws Exception {
        KeyPair ec = KeyPairGenerator.getInstance("EC").generateKeyPair();
        assertThrows(IllegalArgumentException.class, () -> new Identity(ec));

        KeyPairGenerator rsa = KeyPairGenerator.getInstance("RSA");
        rsa.initialize(2048);
        KeyPair smaller = rsa.generateKeyPair();
        assertThrows(IllegalArgumentException.class, () -> new Identity(smaller));
    }

    @Test
    void rejectsMissingKeys() {
        assertThrows(NullPointerException.class, () -> new Identity(null));
        assertThrows(NullPointerException.class,
                () -> new Identity(new KeyPair(null, pair.getPrivate())));
        assertThrows(NullPointerException.class,
                () -> new Identity(new KeyPair(pair.getPublic(), null)));
    }
}
