
package com.encryptedlan.contact;

import com.encryptedlan.crypto.Fingerprint;
import com.encryptedlan.crypto.KeyPairManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.security.PublicKey;

import static org.junit.jupiter.api.Assertions.*;

class ContactValidatorTest {

    private PublicKey publicKey;
    private String fingerprint;

    @BeforeEach
    void setUp() throws Exception {
        publicKey = new KeyPairManager()
                .generate()
                .getPublic();

        fingerprint = Fingerprint.of(publicKey);
    }

    private Contact createContact(
            String alias, String host, int port, String fp) {

        return new Contact(
                0,
                alias,
                publicKey,
                fp,
                host,
                port);
    }

    @Test
    void shouldAcceptValidContact() {
        Contact contact = createContact(
                "Alice", "192.168.1.10", 8080, fingerprint);

        assertDoesNotThrow(
                () -> ContactValidator.validate(contact));
    }

    @Test
    void shouldRejectBlankAlias() {
        Contact contact = createContact(
                "   ", "192.168.1.10", 8080, fingerprint);

        assertThrows(
                IllegalArgumentException.class,
                () -> ContactValidator.validate(contact));
    }

    @Test
    void shouldRejectTooLongAlias() {
        Contact contact = createContact(
                "A".repeat(101), "192.168.1.10", 8080, fingerprint);

        assertThrows(
                IllegalArgumentException.class,
                () -> ContactValidator.validate(contact));
    }

    @Test
    void shouldRejectBlankHost() {
        Contact contact = createContact(
                "Alice", " ", 8080, fingerprint);

        assertThrows(
                IllegalArgumentException.class,
                () -> ContactValidator.validate(contact));
    }

    @Test
    void shouldRejectTooLongHost() {
        Contact contact = createContact(
                "Alice", "a".repeat(254), 8080, fingerprint);

        assertThrows(
                IllegalArgumentException.class,
                () -> ContactValidator.validate(contact));
    }

    @Test
    void shouldRejectPortZero() {
        Contact contact = createContact(
                "Alice", "192.168.1.10", 0, fingerprint);

        assertThrows(
                IllegalArgumentException.class,
                () -> ContactValidator.validate(contact));
    }

    @Test
    void shouldRejectPortAbove65535() {
        Contact contact = createContact(
                "Alice", "192.168.1.10", 65536, fingerprint);

        assertThrows(
                IllegalArgumentException.class,
                () -> ContactValidator.validate(contact));
    }

    @Test
    void shouldRejectInvalidFingerprint() {
        Contact contact = createContact(
                "Alice", "192.168.1.10", 8080, "invalid");

        assertThrows(
                IllegalArgumentException.class,
                () -> ContactValidator.validate(contact));
    }

    @Test
    void shouldRejectNullContact() {
        assertThrows(
                NullPointerException.class,
                () -> ContactValidator.validate(null));
    }

    @Test
    void shouldAcceptBoundaryPorts() {
        Contact low = createContact(
                "Alice", "localhost", 1, fingerprint);

        Contact high = createContact(
                "Bob", "localhost", 65535, fingerprint);

        assertAll(
                () -> assertDoesNotThrow(
                        () -> ContactValidator.validate(low)),
                () -> assertDoesNotThrow(
                        () -> ContactValidator.validate(high)));
    }

    @Test
    void shouldRejectFingerprintNotMatchingPublicKey()
            throws Exception {

        PublicKey anotherKey = new KeyPairManager()
                .generate()
                .getPublic();

        String anotherFingerprint = Fingerprint.of(anotherKey);

        Contact contact = createContact(
                "Alice",
                "192.168.1.10",
                8080,
                anotherFingerprint);

        assertThrows(
                IllegalArgumentException.class,
                () -> ContactValidator.validate(contact));
    }

}
