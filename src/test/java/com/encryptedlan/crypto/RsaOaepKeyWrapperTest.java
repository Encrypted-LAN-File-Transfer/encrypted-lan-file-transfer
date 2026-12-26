package com.encryptedlan.crypto;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.spec.MGF1ParameterSpec;
import java.util.Arrays;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RsaOaepKeyWrapperTest {
    // Explicit test profile only; the shared handshake profile remains a team decision.
    private static final OAEPParameterSpec TEST_PARAMETERS = new OAEPParameterSpec(
            "SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT);
    private static KeyPair recipient;
    private static KeyPair wrongRecipient;
    private final RsaOaepKeyWrapper wrapper = new RsaOaepKeyWrapper(TEST_PARAMETERS);

    @BeforeAll
    static void generateIdentities() throws CryptoException {
        KeyPairManager manager = new KeyPairManager();
        recipient = manager.generate();
        wrongRecipient = manager.generate();
    }

    @Test
    void roundTripsAndInteroperatesWithJavaCipherInBothDirections() throws Exception {
        SecretKey original = new SessionKey().getKey();
        byte[] wrapped = wrapper.wrapKey(original, recipient.getPublic());
        assertEquals(384, wrapped.length);
        assertSameKey(original, wrapper.unwrapKey(wrapped, recipient.getPrivate()));

        Cipher javaCipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding");
        javaCipher.init(Cipher.UNWRAP_MODE, recipient.getPrivate(), TEST_PARAMETERS);
        assertSameKey(original, (SecretKey) javaCipher.unwrap(wrapped, "AES", Cipher.SECRET_KEY));

        javaCipher.init(Cipher.WRAP_MODE, recipient.getPublic(), TEST_PARAMETERS);
        assertSameKey(original, wrapper.unwrapKey(javaCipher.wrap(original), recipient.getPrivate()));
        assertFalse(MessageDigest.isEqual(wrapped, wrapper.wrapKey(original, recipient.getPublic())),
                "OAEP wrapping must use randomized padding.");
    }

    @Test
    void rejectsWrongRecipientAndModifiedWrappedKey() throws Exception {
        byte[] wrapped = wrapper.wrapKey(new SessionKey().getKey(), recipient.getPublic());
        assertUnwrapFailure(wrapper, wrapped, wrongRecipient);
        byte[] modified = wrapped.clone();
        modified[modified.length / 2] ^= 1;
        assertUnwrapFailure(wrapper, modified, recipient);
    }

    @Test
    void rejectsMismatchedMgfDigestAndLabelWithoutFallback() throws Exception {
        byte[] wrapped = wrapper.wrapKey(new SessionKey().getKey(), recipient.getPublic());
        RsaOaepKeyWrapper otherMgf = new RsaOaepKeyWrapper(new OAEPParameterSpec(
                "SHA-256", "MGF1", MGF1ParameterSpec.SHA384, PSource.PSpecified.DEFAULT));
        RsaOaepKeyWrapper otherLabel = new RsaOaepKeyWrapper(new OAEPParameterSpec(
                "SHA-256", "MGF1", MGF1ParameterSpec.SHA256,
                new PSource.PSpecified(new byte[] {1})));
        assertUnwrapFailure(otherMgf, wrapped, recipient);
        assertUnwrapFailure(otherLabel, wrapped, recipient);
    }

    @Test
    void rejectsMalformedCiphertextAndValidOaepContainingWrongAesSize() throws Exception {
        byte[] wrapped = wrapper.wrapKey(new SessionKey().getKey(), recipient.getPublic());
        for (byte[] malformed : new byte[][] {
                new byte[0], Arrays.copyOf(wrapped, 383), Arrays.copyOf(wrapped, 385), new byte[384]}) {
            assertUnwrapFailure(wrapper, malformed, recipient);
        }
        Cipher javaCipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding");
        javaCipher.init(Cipher.WRAP_MODE, recipient.getPublic(), TEST_PARAMETERS);
        byte[] aes128 = javaCipher.wrap(new SecretKeySpec(new byte[16], "AES"));
        assertUnwrapFailure(wrapper, aes128, recipient);
    }

    @Test
    void rejectsInvalidKeysAndNullArguments() throws Exception {
        SecretKey aes = new SessionKey().getKey();
        assertThrows(NullPointerException.class, () -> wrapper.wrapKey(null, recipient.getPublic()));
        assertThrows(NullPointerException.class, () -> wrapper.wrapKey(aes, null));
        assertThrows(NullPointerException.class, () -> wrapper.unwrapKey(null, recipient.getPrivate()));
        assertThrows(NullPointerException.class, () -> wrapper.unwrapKey(new byte[384], null));
        assertThrows(IllegalArgumentException.class,
                () -> wrapper.wrapKey(new SecretKeySpec(new byte[16], "AES"), recipient.getPublic()));
        assertThrows(IllegalArgumentException.class, () -> wrapper.wrapKey(
                new SecretKeySpec(new byte[32], "HmacSHA256"), recipient.getPublic()));

        KeyPair ec = KeyPairGenerator.getInstance("EC").generateKeyPair();
        KeyPairGenerator rsa = KeyPairGenerator.getInstance("RSA");
        rsa.initialize(2048);
        for (KeyPair invalid : new KeyPair[] {ec, rsa.generateKeyPair()}) {
            assertThrows(IllegalArgumentException.class, () -> wrapper.wrapKey(aes, invalid.getPublic()));
            assertThrows(IllegalArgumentException.class,
                    () -> wrapper.unwrapKey(new byte[384], invalid.getPrivate()));
        }
    }

    @Test
    void requiresExplicitSha256Mgf1AndLabelParameters() {
        assertThrows(NullPointerException.class, () -> new RsaOaepKeyWrapper(null));
        assertThrows(IllegalArgumentException.class, () -> new RsaOaepKeyWrapper(new OAEPParameterSpec(
                "SHA-1", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT)));
        assertThrows(IllegalArgumentException.class, () -> new RsaOaepKeyWrapper(new OAEPParameterSpec(
                "SHA-256", "MGF2", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT)));
        assertThrows(IllegalArgumentException.class, () -> new RsaOaepKeyWrapper(new OAEPParameterSpec(
                "SHA-256", "MGF1", null, PSource.PSpecified.DEFAULT)));
        assertThrows(IllegalArgumentException.class, () -> new RsaOaepKeyWrapper(new OAEPParameterSpec(
                "SHA-256", "MGF1", MGF1ParameterSpec.SHA256, new PSource("other") { })));
    }

    @Test
    void safelyUsesSameWrapperFromConcurrentTransfers() throws Exception {
        try (var executor = Executors.newFixedThreadPool(2)) {
            Callable<Boolean> exchange = () -> {
                SecretKey original = new SessionKey().getKey();
                SecretKey recovered = wrapper.unwrapKey(
                        wrapper.wrapKey(original, recipient.getPublic()), recipient.getPrivate());
                return MessageDigest.isEqual(original.getEncoded(), recovered.getEncoded());
            };
            var first = executor.submit(exchange);
            var second = executor.submit(exchange);
            assertTrue(first.get(10, TimeUnit.SECONDS), "Recovered session key must match.");
            assertTrue(second.get(10, TimeUnit.SECONDS), "Recovered session key must match.");
        }
    }

    private static void assertSameKey(SecretKey expected, SecretKey actual) {
        assertEquals("AES", actual.getAlgorithm());
        // Boolean assertions keep key bytes out of failure diagnostics.
        assertTrue(MessageDigest.isEqual(expected.getEncoded(), actual.getEncoded()),
                "Recovered session key must match.");
    }

    private static void assertUnwrapFailure(RsaOaepKeyWrapper wrapper, byte[] wrapped, KeyPair keys) {
        CryptoException failure = assertThrows(CryptoException.class,
                () -> wrapper.unwrapKey(wrapped, keys.getPrivate()));
        assertEquals("Unable to unwrap AES session key.", failure.getMessage());
        assertNotNull(failure.getCause());
    }
}
