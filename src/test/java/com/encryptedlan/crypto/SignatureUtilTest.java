package com.encryptedlan.crypto;

import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.Arrays;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SignatureUtilTest {
    private static KeyPair identity;
    private static KeyPair otherIdentity;
    private static final byte[] DATA = "Transfer metadata".getBytes(StandardCharsets.UTF_8);

    @BeforeAll
    static void generateIdentities() throws CryptoException {
        KeyPairManager manager = new KeyPairManager();
        identity = manager.generate();
        otherIdentity = manager.generate();
    }

    @Test
    void interoperatesWithJavaSignatureApi() throws Exception {
        byte[] signature = SignatureUtil.sign(DATA, identity.getPrivate());
        assertEquals(384, signature.length); // RSA-3072 signature: 3072 / 8 bytes.
        assertTrue(SignatureUtil.verify(DATA, signature, identity.getPublic()));

        Signature javaSignature = Signature.getInstance("SHA256withRSA");
        javaSignature.initVerify(identity.getPublic());
        javaSignature.update(DATA);
        assertTrue(javaSignature.verify(signature));

        javaSignature.initSign(identity.getPrivate());
        javaSignature.update(DATA);
        assertTrue(SignatureUtil.verify(DATA, javaSignature.sign(), identity.getPublic()));
    }

    @Test
    void rejectsChangedDataSignatureAndWrongIdentity() throws CryptoException {
        byte[] signature = SignatureUtil.sign(DATA, identity.getPrivate());
        byte[] changedData = DATA.clone();
        changedData[0] ^= 1;
        assertFalse(SignatureUtil.verify(changedData, signature, identity.getPublic()));
        assertFalse(SignatureUtil.verify(DATA, signature, otherIdentity.getPublic()));

        byte[] changedSignature = signature.clone();
        changedSignature[0] ^= 1;
        assertFalse(SignatureUtil.verify(DATA, changedSignature, identity.getPublic()));
    }

    @Test
    void rejectsMalformedSignatures() throws CryptoException {
        byte[] signature = SignatureUtil.sign(DATA, identity.getPrivate());
        for (byte[] malformed : new byte[][] {
                new byte[0], Arrays.copyOf(signature, signature.length - 1),
                Arrays.copyOf(signature, signature.length + 1), new byte[384]}) {
            assertFalse(SignatureUtil.verify(DATA, malformed, identity.getPublic()));
        }
    }

    @Test
    void supportsEmptyData() throws CryptoException {
        byte[] empty = new byte[0];
        byte[] signature = SignatureUtil.sign(empty, identity.getPrivate());
        assertTrue(SignatureUtil.verify(empty, signature, identity.getPublic()));
        assertFalse(SignatureUtil.verify(DATA, signature, identity.getPublic()));
    }

    @Test
    void reportsIncompatibleKeysWithOriginalCause() throws Exception {
        KeyPair ec = KeyPairGenerator.getInstance("EC").generateKeyPair();
        CryptoException signing = assertThrows(CryptoException.class,
                () -> SignatureUtil.sign(DATA, ec.getPrivate()));
        assertInstanceOf(InvalidKeyException.class, signing.getCause());

        byte[] signature = SignatureUtil.sign(DATA, identity.getPrivate());
        CryptoException verification = assertThrows(CryptoException.class,
                () -> SignatureUtil.verify(DATA, signature, ec.getPublic()));
        assertInstanceOf(InvalidKeyException.class, verification.getCause());
    }

    @Test
    void rejectsNullArguments() {
        assertThrows(NullPointerException.class,
                () -> SignatureUtil.sign(null, identity.getPrivate()));
        assertThrows(NullPointerException.class, () -> SignatureUtil.sign(DATA, null));
        assertThrows(NullPointerException.class,
                () -> SignatureUtil.verify(null, new byte[0], identity.getPublic()));
        assertThrows(NullPointerException.class,
                () -> SignatureUtil.verify(DATA, null, identity.getPublic()));
        assertThrows(NullPointerException.class,
                () -> SignatureUtil.verify(DATA, new byte[0], null));
    }
}
