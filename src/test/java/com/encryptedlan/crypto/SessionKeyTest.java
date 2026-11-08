
package com.encryptedlan.crypto;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

import java.security.NoSuchAlgorithmException;
import java.util.Arrays;

public class SessionKeyTest {

    @Test
    void testKeyGeneration() throws NoSuchAlgorithmException {
        SessionKey session = new SessionKey();
        assertNotNull(session.getKey());
        assertEquals("AES", session.getKey().getAlgorithm());
        assertEquals(32, session.getKey().getEncoded().length);
    }

    @Test
    void testDifferentKeys() throws NoSuchAlgorithmException {
        SessionKey session1 = new SessionKey();
        SessionKey session2 = new SessionKey();
        byte[] key1 = session1.getKey().getEncoded();
        byte[] key2 = session2.getKey().getEncoded();
        System.out.println("Key 1 : " + Arrays.toString(key1));
        System.out.println("Key 2 : " + Arrays.toString(key2));
        assertFalse(Arrays.equals(key1, key2));
    }
}
