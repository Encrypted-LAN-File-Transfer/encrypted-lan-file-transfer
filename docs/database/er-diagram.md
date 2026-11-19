# Diagramme entité-association — Modèle relationnel SQLite

Ce diagramme décrit les deux tables métier de `schema.sql` et leur relation.

```mermaid
erDiagram
    contacts |o--o{ transfer_records : "concerne"

    contacts {
        INTEGER id PK
        TEXT alias
        BLOB public_key
        TEXT fingerprint UK
        TEXT host
        INTEGER port
    }

    transfer_records {
        INTEGER id PK
        TEXT transfer_id UK
        INTEGER contact_id FK "nullable"
        TEXT file_name
        INTEGER file_size
        INTEGER bytes_done
        TEXT direction
        TEXT status
        TEXT started_at
        TEXT completed_at "nullable"
    }
```

## Interprétation

- `contacts.id` : clé primaire du contact.
- `transfer_records.id` : clé primaire de la ligne d'historique.
- `transfer_records.transfer_id` : identifiant métier unique du transfert.
- `transfer_records.contact_id` : clé étrangère facultative vers `contacts.id`.
- `contacts.fingerprint` : valeur unique.
- `ON DELETE SET NULL` : la suppression d'un contact n'efface pas ses transferts.

## Table technique hors diagramme métier

`schema_version(version INTEGER PRIMARY KEY, applied_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP)` sert au suivi du schéma ; la version initiale est `1`.
