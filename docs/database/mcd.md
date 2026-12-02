# MCD — Encrypted LAN File Transfer

## Périmètre

Le modèle conceptuel décrit les **contacts** et les **transferts**. `schema_version` est une table technique de suivi des versions du schéma : elle ne figure pas dans le MCD métier.

## Entités

**CONTACT**
- **id** (identifiant)
- alias
- public_key
- fingerprint
- host
- port

**TRANSFERT**
- **id** (identifiant interne)
- transfer_id (identifiant métier unique)
- file_name
- file_size
- bytes_done
- direction
- status
- started_at
- completed_at

## Association et cardinalités

```mermaid
flowchart LR
    C["CONTACT"] ---|"0,N"| A{"CONCERNE"}
    A ---|"0,1"| T["TRANSFERT"]
```

- Un **contact** concerne **zéro à plusieurs transferts** (0,N).
- Un **transfert** concerne **zéro ou un contact** (0,1).

> Dans le MCD, l'association est représentée sans clé étrangère. Au niveau SQLite, elle devient `transfer_records.contact_id`, nullable.

## Règles de gestion

1. Chaque contact possède un identifiant interne et une empreinte (`fingerprint`) unique.
2. L'alias, la clé publique, l'empreinte et l'hôte sont obligatoires.
3. Le port est compris entre 1 et 65535.
4. Chaque transfert possède un identifiant métier `transfer_id` unique.
5. La taille du fichier est positive ou nulle ; `bytes_done` est compris entre 0 et `file_size`.
6. `direction` vaut `SEND` ou `RECEIVE`.
7. `status` vaut `PENDING`, `AWAITING_ACCEPT`, `IN_PROGRESS`, `COMPLETED`, `REJECTED`, `FAILED` ou `CANCELLED`.
8. `started_at` représente la création du transfert et est obligatoire. Dans le modèle Java `TransferRecord`, `completed_at` est obligatoire pour un état terminal (`COMPLETED`, `REJECTED`, `FAILED`, `CANCELLED`) et absent pour les autres états. SQLite autorise NULL sans imposer cette relation.
9. La suppression d'un contact conserve les transferts : leur association au contact devient nulle (`ON DELETE SET NULL`).

10. Pour un transfert `COMPLETED`, le modèle Java exige `bytes_done = file_size` ; cette égalité conditionnelle n’est pas imposée par SQLite.

## Note de conception

Le schéma actuel conserve **l'état courant** d'un transfert dans `transfer_records.status` ; il ne définit pas une table séparée retraçant chaque transition d'état. Toute extension de l'historique des statuts devra être discutée lors de l'intégration du module de transfert.
