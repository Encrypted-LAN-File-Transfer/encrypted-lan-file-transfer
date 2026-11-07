package com.encryptedlan.contact;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.util.Base64;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class InMemoryContactServiceTest {

    private InMemoryContactService service;

    @BeforeEach
    void setUp() {
        service = new InMemoryContactService();
    }

    private static PublicKey newKey() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        return gen.generateKeyPair().getPublic();
    }

    @Test
    void addThenListAndFind() throws Exception {
        Contact c = service.add("Bob", newKey(), "192.168.1.115", 5050);

        assertEquals(1, service.list().size());
        assertEquals("Bob", service.findById(c.id()).orElseThrow().alias());
        assertTrue(service.findByFingerprint(c.fingerprint()).isPresent());
    }

    @Test
    void duplicateKeyIsRejected() throws Exception {
        PublicKey key = newKey();
        service.add("Bob", key, "192.168.1.115", 5050);

        assertThrows(ContactException.class,
                () -> service.add("Bob bis", key, "192.168.1.116", 5050));
    }

    @Test
    void invalidValuesAreRejected() throws Exception {
        PublicKey key = newKey();
        assertThrows(ContactException.class, () -> service.add(" ", key, "10.0.0.1", 5050));
        assertThrows(ContactException.class, () -> service.add("Bob", key, "", 5050));
        assertThrows(ContactException.class, () -> service.add("Bob", key, "10.0.0.1", 0));
        assertThrows(ContactException.class, () -> service.add("Bob", key, "10.0.0.1", 65536));
        assertThrows(ContactException.class, () -> service.add("Bob", null, "10.0.0.1", 5050));
    }

    @Test
    void updateChangesAddressButNotIdentity() throws Exception {
        Contact c = service.add("Bob", newKey(), "192.168.1.115", 5050);

        Contact updated = service.update(c.id(), "Bob Laptop", "192.168.1.200", 6000);

        assertEquals("Bob Laptop", updated.alias());
        assertEquals("192.168.1.200", updated.host());
        assertEquals(c.fingerprint(), updated.fingerprint());
        assertEquals(c.publicKey(), updated.publicKey());
    }

    @Test
    void updateUnknownContactFails() {
        assertThrows(ContactException.class, () -> service.update(99, "X", "10.0.0.1", 5050));
    }

    @Test
    void removeDeletesContact() throws Exception {
        Contact c = service.add("Bob", newKey(), "192.168.1.115", 5050);

        service.remove(c.id());

        assertFalse(service.findById(c.id()).isPresent());
        service.remove(c.id()); // sans effet, pas d'erreur
    }

    @Test
    void importFromPubFile(@TempDir Path dir) throws Exception {
        PublicKey key = newKey();
        Path pub = dir.resolve("bob.pub");
        Files.writeString(pub, "# clé de Bob\n"
                + Base64.getEncoder().encodeToString(key.getEncoded()) + "\n");

        Contact c = service.importFromPubFile(pub, "Bob", "192.168.1.115", 5050);

        assertEquals(key, c.publicKey());
    }

    @Test
    void importInvalidFileFails(@TempDir Path dir) throws Exception {
        Path pub = dir.resolve("bad.pub");
        Files.writeString(pub, "ceci n'est pas une clé");

        assertThrows(ContactException.class,
                () -> service.importFromPubFile(pub, "Bob", "10.0.0.1", 5050));
    }

    @Test
    void demoContactsAreAvailable() {
        assertEquals(4, InMemoryContactService.withDemoContacts().list().size());
    }
}