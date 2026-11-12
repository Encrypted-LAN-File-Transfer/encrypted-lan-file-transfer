
package com.encryptedlan.persistence;

import com.encryptedlan.contact.Contact;
import com.encryptedlan.crypto.Fingerprint;
import com.encryptedlan.crypto.KeyPairManager;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.security.PublicKey;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class ContactRepositoryTest {

    @TempDir
    Path tempDir;

    private ContactRepository repository;
    private PublicKey publicKey;
    private String fingerprint;

    @BeforeEach
    void setUp() throws Exception {
        Database database = new Database(
                tempDir.resolve("contacts.db"));

        database.initialize();
        repository = new ContactRepository(database);

        publicKey = new KeyPairManager()
                .generate()
                .getPublic();

        fingerprint = Fingerprint.of(publicKey);
    }

    private Contact createContact() {
        return new Contact(
                0,
                "Alice",
                publicKey,
                fingerprint,
                "192.168.1.10",
                8080);
    }

    @Test
    void shouldSaveContact() throws Exception {
        Contact saved = repository.save(createContact());

        assertTrue(saved.id() > 0);
        assertEquals("Alice", saved.alias());
        assertEquals(fingerprint, saved.fingerprint());
    }

    @Test
    void shouldFindContactById() throws Exception {
        Contact saved = repository.save(createContact());

        Optional<Contact> found = repository.findById(saved.id());

        assertTrue(found.isPresent());
        assertEquals("Alice", found.get().alias());
        assertEquals("192.168.1.10", found.get().host());
        assertArrayEquals(
                publicKey.getEncoded(),
                found.get().publicKey().getEncoded());
    }

    @Test
    void shouldFindAllContacts() throws Exception {
        repository.save(createContact());

        PublicKey secondKey = new KeyPairManager()
                .generate()
                .getPublic();

        repository.save(new Contact(
                0,
                "Bob",
                secondKey,
                Fingerprint.of(secondKey),
                "192.168.1.11",
                9090));

        List<Contact> contacts = repository.findAll();

        assertEquals(2, contacts.size());
        assertEquals("Alice", contacts.get(0).alias());
        assertEquals("Bob", contacts.get(1).alias());
    }

    @Test
    void shouldUpdateContact() throws Exception {
        Contact saved = repository.save(createContact());

        Contact updated = new Contact(
                saved.id(),
                "Alice Updated",
                saved.publicKey(),
                saved.fingerprint(),
                "192.168.1.20",
                9000);

        assertTrue(repository.update(updated));

        Contact found = repository
                .findById(saved.id())
                .orElseThrow();

        assertEquals("Alice Updated", found.alias());
        assertEquals("192.168.1.20", found.host());
        assertEquals(9000, found.port());

        assertEquals(saved.fingerprint(), found.fingerprint());
        assertArrayEquals(
                saved.publicKey().getEncoded(),
                found.publicKey().getEncoded());
    }

    @Test
    void shouldDeleteContact() throws Exception {
        Contact saved = repository.save(createContact());

        assertTrue(repository.deleteById(saved.id()));

        assertTrue(repository.findById(saved.id()).isEmpty());
    }

    @Test
    void shouldReturnEmptyForUnknownId() throws Exception {
        assertTrue(repository.findById(99999).isEmpty());
    }

    @Test
    void shouldReturnFalseWhenDeletingUnknownId() throws Exception {
        assertFalse(repository.deleteById(99999));
    }

    @Test
    void shouldFindContactByFingerprint() throws Exception {
        Contact saved = repository.save(createContact());

        Optional<Contact> found = repository.findByFingerprint(fingerprint);

        assertTrue(found.isPresent());
        assertEquals(saved.id(), found.get().id());
        assertEquals("Alice", found.get().alias());
    }

    @Test
    void shouldReturnEmptyForUnknownFingerprint() throws Exception {
        Optional<Contact> found = repository.findByFingerprint("unknown-fingerprint");

        assertTrue(found.isEmpty());
    }

    @Test
    void shouldRejectDuplicateFingerprint() throws Exception {
        Contact first = repository.save(createContact());

        Contact duplicate = new Contact(
                0,
                "Alice Duplicate",
                first.publicKey(),
                first.fingerprint(),
                "192.168.1.50",
                9090);

        assertThrows(
                java.sql.SQLException.class,
                () -> repository.save(duplicate));

        assertEquals(1, repository.findAll().size());
    }

}
