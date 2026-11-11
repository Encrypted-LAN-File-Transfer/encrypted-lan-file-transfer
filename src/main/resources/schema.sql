-- Table des contacts enregistrés
CREATE TABLE IF NOT EXISTS contacts (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    alias TEXT NOT NULL,
    public_key BLOB NOT NULL,
    fingerprint TEXT NOT NULL UNIQUE,
    host TEXT NOT NULL,
    port INTEGER NOT NULL CHECK (port BETWEEN 1 AND 65535)
);


-- Historique des transferts
CREATE TABLE IF NOT EXISTS transfer_records (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    transfer_id TEXT NOT NULL UNIQUE,
    contact_id INTEGER,
    file_name TEXT NOT NULL,
    file_size INTEGER NOT NULL CHECK (file_size >= 0),
    bytes_done INTEGER NOT NULL DEFAULT 0
        CHECK (bytes_done >= 0 AND bytes_done <= file_size),
    direction TEXT NOT NULL
        CHECK (direction IN ('SEND', 'RECEIVE')),
    status TEXT NOT NULL
        CHECK (status IN (
            'PENDING',
            'AWAITING_ACCEPT',
            'IN_PROGRESS',
            'COMPLETED',
            'REJECTED',
            'FAILED',
            'CANCELLED'
        )),
    started_at TEXT NOT NULL,
    completed_at TEXT,
    FOREIGN KEY (contact_id) REFERENCES contacts(id)
        ON DELETE SET NULL
);


-- Version du schéma de la base de données
CREATE TABLE IF NOT EXISTS schema_version (
    version INTEGER PRIMARY KEY,
    applied_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);
-- Enregistrement de la version initiale du schéma
INSERT OR IGNORE INTO schema_version (version)
VALUES (1);
