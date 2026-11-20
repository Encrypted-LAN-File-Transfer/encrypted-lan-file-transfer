
package com.encryptedlan.contact;

import com.encryptedlan.crypto.KeyPairManager;
import com.encryptedlan.persistence.ContactRepository;
import com.encryptedlan.persistence.Database;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.security.PublicKey;

import static org.junit.jupiter.api.Assertions.*;

class ContactServiceImplTest {

    @TempDir
    Path tempDir;

    private ContactService service;
    private PublicKey publicKey;

    @BeforeEach
    void setUp() throws Exception {
        Database database = new Database(
                tempDir.resolve("contacts.db"));

        database.initialize();

        service = new ContactServiceImpl(
                new ContactRepository(database));

        publicKey = new KeyPairManager()
                .generate()
                .getPublic();
    }

    private Contact addAlice() {
        return service.add(
                "Alice", publicKey, "192.168.1.10", 8080);
    }

    @Test
    void shouldAddContact() {
        Contact contact = addAlice();

        assertTrue(contact.id() > 0);
        assertEquals("Alice", contact.alias());
        assertEquals(1, service.list().size());
    }

    @Test
    void shouldRejectDuplicateContact() {
        addAlice();

        assertThrows(
                ContactException.class,
                () -> addAlice());

        assertEquals(1, service.list().size());
    }

    @Test
    void shouldRejectInvalidContact() {
        assertThrows(
                ContactException.class,
                () -> service.add(
                        " ", publicKey, "192.168.1.10", 8080));

        assertThrows(
                ContactException.class,
                () -> service.add(
                        "Alice", publicKey, "localhost", 0));
    }

    @Test
    void shouldUpdateContact() {
        Contact saved = addAlice();

        Contact updated = service.update(
                saved.id(), "Alice Updated", "192.168.1.20", 9000);

        assertEquals("Alice Updated", updated.alias());
        assertEquals("192.168.1.20", updated.host());
        assertEquals(9000, updated.port());

        assertEquals(saved.fingerprint(), updated.fingerprint());
        assertArrayEquals(
                saved.publicKey().getEncoded(),
                updated.publicKey().getEncoded());
    }

    @Test
    void shouldRejectUpdateOfUnknownContact() {
        assertThrows(
                ContactException.class,
                () -> service.update(
                        99999, "Unknown", "localhost", 8080));
    }

    @Test
    void shouldRemoveContact() {
        Contact saved = addAlice();

        service.remove(saved.id());

        assertTrue(service.findById(saved.id()).isEmpty());
    }

    @Test
    void shouldIgnoreUnknownContactRemoval() {
        assertDoesNotThrow(() -> service.remove(99999));
    }

    @Test
    void shouldFindById() {
        Contact saved = addAlice();

        assertTrue(service.findById(saved.id()).isPresent());
    }

    @Test
    void shouldFindByFingerprint() {
        Contact saved = addAlice();

        Contact found = service
                .findByFingerprint(saved.fingerprint())
                .orElseThrow();

        assertEquals(saved.id(), found.id());
    }

    @Test
    void shouldListContactsInInsertionOrder() throws Exception {
        addAlice();

        PublicKey secondKey = new KeyPairManager()
                .generate()
                .getPublic();

        service.add(
                "Bob", secondKey, "192.168.1.11", 9090);

        assertEquals("Alice", service.list().get(0).alias());
        assertEquals("Bob", service.list().get(1).alias());
    }

    @Test
    void shouldPersistContactsAfterReopeningDatabase()
            throws Exception {

        Contact saved = addAlice();

        Database reopenedDatabase = new Database(
                tempDir.resolve("contacts.db"));

        reopenedDatabase.initialize();

        ContactService reopenedService = new ContactServiceImpl(
                new ContactRepository(reopenedDatabase));

        Contact restored = reopenedService
                .findById(saved.id())
                .orElseThrow();

        assertEquals(saved.alias(), restored.alias());
        assertEquals(saved.fingerprint(), restored.fingerprint());
    }

    @Test
    void shouldRejectNullAlias() {
        assertThrows(
                ContactException.class,
                () -> service.add(
                        null, publicKey, "192.168.1.10", 8080));
    }

    @Test
    void shouldRejectNullHost() {
        assertThrows(
                ContactException.class,
                () -> service.add(
                        "Alice", publicKey, null, 8080));
    }

    @Test
    void shouldRejectNullValuesOnUpdate() {
        Contact saved = addAlice();

        assertAll(
                () -> assertThrows(
                        ContactException.class,
                        () -> service.update(
                                saved.id(), null, "localhost", 8080)),
                () -> assertThrows(
                        ContactException.class,
                        () -> service.update(
                                saved.id(), "Alice", null, 8080)));
    }

    @Test
    void shouldRejectConcurrentDuplicateContacts()
            throws Exception {

        java.util.concurrent.ExecutorService executor = java.util.concurrent.Executors.newFixedThreadPool(2);

        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);

        java.util.concurrent.Callable<Boolean> task = () -> {
            start.await();

            try {
                service.add(
                        "Alice",
                        publicKey,
                        "192.168.1.10",
                        8080);
                return true;
            } catch (ContactException e) {
                assertEquals("Ce contact existe déjà.", e.getMessage());
                return false;
            }
        };

        try {
            var first = executor.submit(task);
            var second = executor.submit(task);

            start.countDown();

            boolean result1 = first.get();
            boolean result2 = second.get();

            assertNotEquals(result1, result2);
            assertEquals(1, service.list().size());

        } finally {
            executor.shutdownNow();
        }
    }
}
