
package com.encryptedlan.crypto;

import org.junit.jupiter.api.Test;

import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

import static org.junit.jupiter.api.Assertions.*;

class CryptoContextTest {

    private SecretKey generateKey() throws Exception {
        KeyGenerator generator = KeyGenerator.getInstance("AES");
        generator.init(256);
        return generator.generateKey();
    }

    private CryptoContext createContext(
            long fileSize, int chunkSize) throws Exception {

        return new CryptoContext(
                generateKey(),
                new byte[]{1, 2, 3, 4},
                fileSize,
                chunkSize
        );
    }

    @Test
    void shouldCreateContextSuccessfully() throws Exception {
        CryptoContext context = createContext(1000, 100);
        assertNotNull(context);
        assertEquals(1000, context.getFileSize());
        assertEquals(100, context.getChunkSize());
    }

    @Test
    void shouldCalculateChunkCount() throws Exception {
        CryptoContext context = createContext(1000, 100);

        assertEquals(10, context.getChunkCount());
    }

    @Test
    void shouldCalculateChunkCountWithRemainingBytes()
            throws Exception {
        CryptoContext context = createContext(1050, 100);
        assertEquals(11, context.getChunkCount());
    }

    @Test
    void shouldReturnTrueForLastChunk() throws Exception {
        CryptoContext context = createContext(1050, 100);

        assertTrue(context.isLast(10));
        assertFalse(context.isLast(9));
    }

    @Test
    void shouldCalculateExpectedChunkSize() throws Exception {
        CryptoContext context = createContext(1050, 100);

        assertEquals(100, context.expectedChunkSize(0));
        assertEquals(100, context.expectedChunkSize(9));
        assertEquals(50, context.expectedChunkSize(10));
    }

    @Test
    void shouldRejectInvalidChunkIndex() throws Exception {
        CryptoContext context = createContext(1000, 100);

        assertThrows(
                IllegalArgumentException.class,
                () -> context.validateIndex(-1)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> context.validateIndex(10)
        );
    }

    @Test
    void shouldRejectInvalidFileSize() throws Exception {
        assertThrows(
                IllegalArgumentException.class,
                () -> createContext(-1, 100)
        );
    }

    @Test
    void shouldRejectInvalidChunkSize() throws Exception {
        assertThrows(
                IllegalArgumentException.class,
                () -> createContext(1000, 0)
        );
    }

    @Test
    void shouldRejectInvalidNoncePrefix() throws Exception {
        assertThrows(
                IllegalArgumentException.class,
                () -> new CryptoContext(
                        generateKey(),
                        new byte[]{1, 2},
                        1000,
                        100
                )
        );
    }

    @Test
    void shouldReturnDefensiveCopyOfNoncePrefix()
            throws Exception {

        byte[] prefix = {1, 2, 3, 4};

        CryptoContext context = new CryptoContext(
                generateKey(), prefix, 1000, 100
        );

        prefix[0] = 99;

        assertArrayEquals(
                new byte[]{1, 2, 3, 4},
                context.getNoncePrefix()
        );

        byte[] returnedPrefix = context.getNoncePrefix();
        returnedPrefix[0] = 99;

        assertArrayEquals(
                new byte[]{1, 2, 3, 4},
                context.getNoncePrefix()
        );
    }

    @Test
    void shouldHandleEmptyFile() throws Exception {
        CryptoContext context = createContext(0, 100);
        assertEquals(0, context.getChunkCount());
    }
}
