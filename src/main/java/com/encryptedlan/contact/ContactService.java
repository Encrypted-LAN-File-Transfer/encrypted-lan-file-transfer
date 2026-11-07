package com.encryptedlan.contact;

import java.nio.file.Path;
import java.security.PublicKey;
import java.util.List;
import java.util.Optional;

/** Carnet d'adresses : porte d'entrée pour l'UI et le transfert. */
public interface ContactService {

    /**
     * Ajoute un contact. L'id et l'empreinte sont calculés par le service.
     *
     * @throws ContactException alias vide, hôte vide, port hors 1-65535,
     *                          ou contact déjà présent (même empreinte)
     */
    Contact add(String alias, PublicKey key, String host, int port);

    /**
     * Modifie l'alias, l'hôte et le port (la clé ne change jamais).
     *
     * @throws ContactException contact introuvable ou valeurs invalides
     */
    Contact update(long id, String alias, String host, int port);

    /** Supprime un contact. Sans effet si l'id n'existe pas. */
    void remove(long id);

    /** Tous les contacts, dans l'ordre d'ajout. */
    List<Contact> list();

    Optional<Contact> findById(long id);

    /** Recherche par empreinte (format de stockage : hex minuscule, sans séparateurs). */
    Optional<Contact> findByFingerprint(String fingerprint);

    /**
     * Crée un contact depuis un fichier .pub (clé publique en Base64 X.509 ;
     * les lignes commençant par # sont ignorées).
     *
     * @throws ContactException fichier illisible ou invalide, ou valeurs invalides
     */
    Contact importFromPubFile(Path pub, String alias, String host, int port);
}