package com.encryptedlan.crypto;
import static org.junit.jupiter.api.Assertions.assertThrows;
import org.junit.jupiter.api.Test;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import java.security.SecureRandom;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

public class AesGcmChunkCipherTest {

    @Test
    void testEncryptDecrypt() throws Exception {
        KeyGenerator generator = KeyGenerator.getInstance("AES");
        generator.init(256);
        SecretKey key = generator.generateKey();
        byte[] nonce = new byte[12];
        new SecureRandom().nextBytes(nonce);

        byte[] aad = "transfer1-chunk0".getBytes(StandardCharsets.UTF_8);
        byte[] plain = "Hello World".getBytes(StandardCharsets.UTF_8);

        AesGcmChunkCipher aes = new AesGcmChunkCipher();
        byte[] encrypted = aes.encryptChunk(key, nonce, aad, plain);
        byte[] decrypted = aes.decryptChunk(key, nonce, aad, encrypted);
        assertArrayEquals(plain, decrypted);
    }

    @Test
    void testModifiedCiphertext() throws Exception {

        KeyGenerator generator = KeyGenerator.getInstance("AES");
        generator.init(256);
        SecretKey key = generator.generateKey();

        byte[] nonce = new byte[12];
        new SecureRandom().nextBytes(nonce);

        byte[] aad = "transfer1-chunk0".getBytes(StandardCharsets.UTF_8);
        byte[] plain = "Hello World".getBytes(StandardCharsets.UTF_8);

        AesGcmChunkCipher aes = new AesGcmChunkCipher();
        byte[] encrypted = aes.encryptChunk(key, nonce, aad, plain);

        encrypted[0] ^= 1;
        CryptoException exception = assertThrows(
                CryptoException.class,
                () -> aes.decryptChunk(key, nonce, aad, encrypted)
        );

        System.out.println("Exception détectée : " + exception.getMessage());
}}