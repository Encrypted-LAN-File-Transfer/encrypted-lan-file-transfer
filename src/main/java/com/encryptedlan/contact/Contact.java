package com.encryptedlan.contact;

import java.security.PublicKey;
import java.util.Objects;

/**
 * Un contact du carnet d'adresses : un pair identifié par sa clé publique.
 * Objet immuable. Fixes : id, publicKey, fingerprint. Modifiables (via
 * {@link ContactService#update}) : alias, host, port.
 *
 * @param fingerprint empreinte SHA-256 de la clé publique, en hexadécimal
 *                    minuscule, sans séparateurs (format de stockage).
 */
public record Contact(long id, String alias, PublicKey publicKey,
                      String fingerprint, String host, int port) {

    public Contact {
        Objects.requireNonNull(alias, "alias");
        Objects.requireNonNull(publicKey, "publicKey");
        Objects.requireNonNull(fingerprint, "fingerprint");
        Objects.requireNonNull(host, "host");
    }
}