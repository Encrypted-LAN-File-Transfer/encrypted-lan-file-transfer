package com.encryptedlan.crypto;


import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;

import java.security.KeyPairGenerator;
import java.security.PublicKey;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import java.nio.charset.StandardCharsets;

public class FingerprintTest {
    @Test
    void rejectsNullPublicKey() {
        assertThrows(
                NullPointerException.class,
                () -> Fingerprint.of(null)
        );
    }
    @Test
    void produces64LowercaseHexCharacters() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(3072);

        PublicKey publicKey = generator.generateKeyPair().getPublic();

        String fingerprint = Fingerprint.of(publicKey);

        assertTrue(fingerprint.matches("[0-9a-f]{64}"));
    }
    @Test
    void samePublicKeyProducesSameFingerprint() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(3072);

        PublicKey publicKey = generator.generateKeyPair().getPublic();

        String first = Fingerprint.of(publicKey);
        String second = Fingerprint.of(publicKey);

        assertEquals(first, second);
    }
    @Test

    void formatsFingerprintForDisplay() {

        String fingerprint =
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

        String expected =
            "0123 4567 89AB CDEF 0123 4567 89AB CDEF "
            + "0123 4567 89AB CDEF 0123 4567 89AB CDEF";

        assertEquals(expected, Fingerprint.formatForDisplay(fingerprint));
    }
    @Test
    void rejectsNullFingerprintForDisplay() {
        assertThrows(
             NullPointerException.class,
            () -> Fingerprint.formatForDisplay(null)
        );
    }
    @Test
    void rejectsMalformedFingerprintForDisplay() {
        for (String invalid : new String[] {
                "", "a".repeat(63), "a".repeat(65), "g".repeat(64),
                "A".repeat(64), " ".repeat(64)}) {
            assertThrows(IllegalArgumentException.class,
                    () -> Fingerprint.formatForDisplay(invalid));
        }
    }
    @Test
    void hashesEncodedBytesCorrectly() throws Exception {
        PublicKey testKey = new PublicKey() {

            @Override
            public String getAlgorithm() {
            return "TEST";
            }

            @Override
            public String getFormat() {
            return "TEST";
            }

            @Override
            public byte[] getEncoded() {
                return "hello".getBytes(StandardCharsets.UTF_8);
            }
        };

    String expected =
            "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824";

    assertEquals(expected, Fingerprint.of(testKey));
    }
}
