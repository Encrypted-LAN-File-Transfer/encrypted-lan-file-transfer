# Dictionnaire de données — SQLite

Source : `src/main/resources/schema.sql` (version 1).

## Table `contacts`

| Colonne | Type SQLite | Contraintes | Description |
|---|---|---|---|
| `id` | INTEGER | PRIMARY KEY AUTOINCREMENT | Identifiant interne du contact |
| `alias` | TEXT | NOT NULL | Nom affiché du contact |
| `public_key` | BLOB | NOT NULL | Clé publique encodée |
| `fingerprint` | TEXT | NOT NULL, UNIQUE | Empreinte de la clé publique, SHA-256 hexadécimal minuscule selon le code Java |
| `host` | TEXT | NOT NULL | Hôte ou adresse réseau du contact |
| `port` | INTEGER | NOT NULL, CHECK 1–65535 | Port réseau |

## Table `transfer_records`

| Colonne | Type SQLite | Contraintes | Description |
|---|---|---|---|
| `id` | INTEGER | PRIMARY KEY AUTOINCREMENT | Identifiant interne de l'enregistrement |
| `transfer_id` | TEXT | NOT NULL, UNIQUE | Identifiant métier du transfert |
| `contact_id` | INTEGER | NULL autorisé, FK → `contacts(id)`, ON DELETE SET NULL | Contact associé, si disponible |
| `file_name` | TEXT | NOT NULL | Nom du fichier |
| `file_size` | INTEGER | NOT NULL, CHECK >= 0 | Taille totale en octets |
| `bytes_done` | INTEGER | NOT NULL, DEFAULT 0, CHECK 0 ≤ bytes_done ≤ file_size | Octets transférés |
| `direction` | TEXT | NOT NULL, CHECK IN (`SEND`, `RECEIVE`) | Sens du transfert |
| `status` | TEXT | NOT NULL, CHECK IN (voir ci-dessous) | État du transfert |
| `started_at` | TEXT | NOT NULL | Date/heure de début, représentation textuelle |
| `completed_at` | TEXT | NULL autorisé | Date/heure de fin, si renseignée |

Valeurs autorisées pour `status` : `PENDING`, `AWAITING_ACCEPT`, `IN_PROGRESS`, `COMPLETED`, `REJECTED`, `FAILED`, `CANCELLED`.

## Table `schema_version`

| Colonne | Type SQLite | Contraintes | Description |
|---|---|---|---|
| `version` | INTEGER | PRIMARY KEY | Numéro de version du schéma |
| `applied_at` | TEXT | NOT NULL, DEFAULT CURRENT_TIMESTAMP | Date/heure d'application |

Le schéma insère la version initiale `1` avec `INSERT OR IGNORE`.

## Notes d'implémentation

- Les règles `NOT NULL`, `UNIQUE`, `CHECK` et `FOREIGN KEY` sont des contraintes de base de données.
- Le format du fingerprint et sa correspondance avec la clé publique sont vérifiés dans la couche Java (`ContactValidator`), pas par un `CHECK` SQLite.
- Le format exact des dates n'est pas imposé par le schéma SQLite : il doit être fixé par le module responsable des transferts.
- Le schéma actuel n'impose pas automatiquement `completed_at` en fonction de `status`.
