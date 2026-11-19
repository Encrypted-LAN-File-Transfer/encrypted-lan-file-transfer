
package com.encryptedlan.contact;

//---
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
//---

import com.encryptedlan.crypto.CryptoException;
import com.encryptedlan.crypto.Fingerprint;
import com.encryptedlan.persistence.ContactRepository;

import java.nio.file.Path;
import java.security.PublicKey;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class ContactServiceImpl implements ContactService {

    private final ContactRepository repository;

    public ContactServiceImpl(ContactRepository repository) {
        this.repository = Objects.requireNonNull(
                repository, "repository");
    }

    @Override
    public Contact add(
            String alias, PublicKey key, String host, int port) {

        if (key == null) {
            throw new ContactException(
                    "La clé publique est obligatoire.");
        }

        if (alias == null) {
            throw new ContactException(
                    "L'alias du contact est obligatoire.");
        }

        if (host == null) {
            throw new ContactException(
                    "L'adresse du contact est obligatoire.");
        }

        try {
            String fingerprint = Fingerprint.of(key);

            Contact contact = new Contact(
                    0, alias, key, fingerprint, host, port);

            validate(contact);

            if (repository.findByFingerprint(fingerprint).isPresent()) {
                throw new ContactException(
                        "Ce contact existe déjà.");
            }

            return repository.save(contact);

        } catch (CryptoException e) {
            throw new ContactException(
                    "Impossible de calculer l'empreinte.", e);
        } catch (SQLException e) {
            if (isDuplicateFingerprint(e)) {
                throw new ContactException(
                        "Ce contact existe déjà.", e);
            }

            throw new ContactException(
                    "Impossible d'enregistrer le contact.", e);
        }
    }

    @Override
    public Contact update(
            long id, String alias, String host, int port) {

        if (alias == null) {
            throw new ContactException(
                    "L'alias du contact est obligatoire.");
        }

        if (host == null) {
            throw new ContactException(
                    "L'adresse du contact est obligatoire.");
        }

        Contact existing = findById(id).orElseThrow(
                () -> new ContactException(
                        "Contact introuvable."));

        Contact updated = new Contact(
                existing.id(),
                alias,
                existing.publicKey(),
                existing.fingerprint(),
                host,
                port);

        validate(updated);

        try {
            if (!repository.update(updated)) {
                throw new ContactException(
                        "Contact introuvable.");
            }
            return updated;
        } catch (SQLException e) {
            throw new ContactException(
                    "Impossible de modifier le contact.", e);
        }
    }

    @Override
    public void remove(long id) {
        try {
            repository.deleteById(id);
        } catch (SQLException e) {
            throw new ContactException(
                    "Impossible de supprimer le contact.", e);
        }
    }

    @Override
    public List<Contact> list() {
        try {
            return repository.findAll();
        } catch (SQLException e) {
            throw new ContactException(
                    "Impossible de charger les contacts.", e);
        }
    }

    @Override
    public Optional<Contact> findById(long id) {
        try {
            return repository.findById(id);
        } catch (SQLException e) {
            throw new ContactException(
                    "Impossible de rechercher le contact.", e);
        }
    }

    @Override
    public Optional<Contact> findByFingerprint(
            String fingerprint) {

        try {
            return repository.findByFingerprint(fingerprint);
        } catch (SQLException e) {
            throw new ContactException(
                    "Impossible de rechercher l'empreinte.", e);
        }
    }

    @Override
    public Contact importFromPubFile(
            Path pub, String alias, String host, int port) {

        if (pub == null) {
            throw new ContactException(
                    "Le fichier de clé publique est obligatoire.");
        }

        try {
            // 1. Lire le contenu du fichier
            List<String> lines = Files.readAllLines(
                    pub, StandardCharsets.UTF_8);

            // 2. Récupérer les lignes Base64
            StringBuilder encodedKey = new StringBuilder();

            for (String line : lines) {
                String trimmed = line.trim();

                if (!trimmed.isEmpty() && !trimmed.startsWith("#")) {
                    encodedKey.append(trimmed);
                }
            }

            if (encodedKey.isEmpty()) {
                throw new ContactException(
                        "Le fichier de clé publique est vide.");
            }

            // 3. Décoder la clé publique
            byte[] keyBytes = Base64.getDecoder().decode(
                    encodedKey.toString());

            // 4. Reconstruire la clé RSA
            KeyFactory keyFactory = KeyFactory.getInstance("RSA");

            PublicKey publicKey = keyFactory.generatePublic(
                    new X509EncodedKeySpec(keyBytes));

            // 5. Ajouter le contact dans SQLite
            return add(alias, publicKey, host, port);

        } catch (IOException | GeneralSecurityException
                | IllegalArgumentException e) {

            throw new ContactException(
                    "Impossible d'importer la clé publique : "
                            + e.getMessage(),
                    e);
        }
    }

    private static void validate(Contact contact) {
        try {
            ContactValidator.validate(contact);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new ContactException(
                    "Données du contact invalides : " + e.getMessage(), e);
        }
    }

    private static boolean isDuplicateFingerprint(SQLException e) {
        return e.getErrorCode() == 2067
                || (e.getErrorCode() == 19
                        && e.getMessage() != null
                        && e.getMessage().contains(
                                "UNIQUE constraint failed: contacts.fingerprint"));
    }
}
