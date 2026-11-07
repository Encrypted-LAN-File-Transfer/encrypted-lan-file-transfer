package com.encryptedlan.contact;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Version provisoire : les contacts vivent en mémoire et disparaissent à la
 * fermeture. Sert à M6 et M7 en attendant l'implémentation SQLite, qui
 * utilisera la même interface.
 */
public class InMemoryContactService implements ContactService {

    private final Map<Long, Contact> contacts = new LinkedHashMap<>();
    private long nextId = 1;

    /** Service pré-rempli avec 4 contacts de démonstration (clés factices). */
    public static InMemoryContactService withDemoContacts() {
        InMemoryContactService service = new InMemoryContactService();
        try {
            KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
            gen.initialize(2048); // démo seulement ; le projet utilise RSA 3072
            service.add("Alice (MacBook)", gen.generateKeyPair().getPublic(), "192.168.1.104", 5050);
            service.add("Bob (ThinkPad)", gen.generateKeyPair().getPublic(), "192.168.1.115", 5050);
            service.add("Charlie (Workstation)", gen.generateKeyPair().getPublic(), "192.168.1.142", 5050);
            service.add("Diana (Linux Server)", gen.generateKeyPair().getPublic(), "192.168.1.200", 9000);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("RSA indisponible", e);
        }
        return service;
    }

    @Override
    public synchronized Contact add(String alias, PublicKey key, String host, int port) {
        validate(alias, host, port);
        if (key == null) {
            throw new ContactException("La clé publique est obligatoire.");
        }
        String fingerprint = fingerprintOf(key);
        if (findByFingerprint(fingerprint).isPresent()) {
            throw new ContactException("Ce contact existe déjà (même clé publique).");
        }
        Contact contact = new Contact(nextId++, alias.trim(), key, fingerprint, host.trim(), port);
        contacts.put(contact.id(), contact);
        return contact;
    }

    @Override
    public synchronized Contact update(long id, String alias, String host, int port) {
        Contact old = contacts.get(id);
        if (old == null) {
            throw new ContactException("Contact introuvable.");
        }
        validate(alias, host, port);
        Contact updated = new Contact(id, alias.trim(), old.publicKey(),
                old.fingerprint(), host.trim(), port);
        contacts.put(id, updated);
        return updated;
    }

    @Override
    public synchronized void remove(long id) {
        contacts.remove(id);
    }

    @Override
    public synchronized List<Contact> list() {
        return List.copyOf(contacts.values());
    }

    @Override
    public synchronized Optional<Contact> findById(long id) {
        return Optional.ofNullable(contacts.get(id));
    }

    @Override
    public synchronized Optional<Contact> findByFingerprint(String fingerprint) {
        return contacts.values().stream()
                .filter(c -> c.fingerprint().equals(fingerprint))
                .findFirst();
    }

    @Override
    public Contact importFromPubFile(Path pub, String alias, String host, int port) {
        String text;
        try {
            text = Files.readString(pub, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new ContactException("Impossible de lire le fichier : " + pub.getFileName(), e);
        }
        String base64 = text.lines()
                .map(String::strip)
                .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                .collect(Collectors.joining());
        try {
            byte[] der = Base64.getDecoder().decode(base64);
            PublicKey key = KeyFactory.getInstance("RSA")
                    .generatePublic(new X509EncodedKeySpec(der));
            return add(alias, key, host, port);
        } catch (IllegalArgumentException | GeneralSecurityException e) {
            throw new ContactException("Fichier .pub invalide : " + pub.getFileName(), e);
        }
    }

    private static void validate(String alias, String host, int port) {
        if (alias == null || alias.isBlank()) {
            throw new ContactException("Le nom du contact est obligatoire.");
        }
        if (host == null || host.isBlank()) {
            throw new ContactException("L'adresse du contact est obligatoire.");
        }
        if (port < 1 || port > 65535) {
            throw new ContactException("Le port doit être compris entre 1 et 65535.");
        }
    }

    /** Provisoire : à remplacer par la classe Fingerprint de M3. */
    private static String fingerprintOf(PublicKey key) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(key.getEncoded());
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 indisponible", e);
        }
    }
}