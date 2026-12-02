# Encrypted LAN File Transfer

A Java desktop application under development for encrypted file transfers between peers on a local area network (LAN). The project combines a JavaFX interface, TCP networking, cryptographic primitives and local SQLite persistence.

The current implementation supports persistent contact management. End-to-end encrypted transfer orchestration and persistent transfer history are not yet integrated into the interface.

## Technology stack

| Technology | Version / purpose |
| --- | --- |
| Java | JDK 21 |
| Maven | Build and dependency management |
| JavaFX | 21.0.5 |
| SQLite JDBC | 3.54.1.0 |
| JUnit Jupiter | 5.11.4 |
| Java Util Logging (JUL) | Application logging |
| GitHub Actions | Automated build and tests |

## Getting started

Install JDK 21 and Maven, and use a graphical desktop environment to launch JavaFX. Run the following commands from the repository root (the directory containing `pom.xml`).

```bash
java -version
mvn -version
mvn clean verify
mvn javafx:run
```

Ensure Maven uses JDK 21. Maven downloads the project dependencies; no separate SQLite server is required. The JavaFX entry point is `com.encryptedlan.ui.MainApp`.

## Project structure

```text
src/
├── main/
│   ├── java/com/encryptedlan/
│   │   ├── config/       # Application configuration and logging
│   │   ├── contact/      # Contact model, validation and services
│   │   ├── crypto/       # Cryptographic primitives
│   │   ├── network/      # TCP connections and message framing
│   │   ├── persistence/  # SQLite initialization, contact and transfer record repositories
│   │   ├── transfer/     # Transfer model and incoming file handling
│   │   └── ui/           # JavaFX interface
│   └── resources/
│       ├── config.default.properties
│       ├── schema.sql
│       └── com/encryptedlan/ui/app.css
└── test/java/com/encryptedlan/  # Unit and integration tests
```

## Database and persistence

The application stores contacts in a local SQLite database. By default, the database file is `data/encrypted-lan.db`, relative to the application's working directory.

At startup, `MainApp` loads the configuration, creates a `Database` instance, initializes the schema and constructs `ContactRepository` and `ContactServiceImpl`. The contact list is then loaded from SQLite. The database directory is created automatically when needed.

The persistence layer uses JDBC with one connection per operation. Connections enable foreign key enforcement and a 5,000 ms busy timeout. Initialization enables Write-Ahead Logging (WAL) and executes the SQL schema in a transaction, rolling back on SQL failure. The initial schema is version 1 and can be initialized repeatedly without recreating existing tables.

### Database schema

| Table | Purpose | Current usage |
| --- | --- | --- |
| `contacts` | Contact ID, alias, public key, fingerprint, host and port | Persistent contact management |
| `transfer_records` | Transfer ID, optional contact ID, file metadata, progress, direction, status and timestamps | Schema, record model and repository available; runtime history integration pending |
| `schema_version` | Applied schema version and timestamp | Initial version recorded |

The contact fingerprint is unique. The `transfer_records.contact_id` foreign key is nullable and uses `ON DELETE SET NULL`, so deleting a contact does not delete associated rows. The `TransferRecord` model and `TransferRecordRepository` support persistent records independently of the UI. Automatic insertion from transfer events remains pending.

See [schema.sql](src/main/resources/schema.sql) for the SQL definitions.

### Transfer history repository

`TransferRecord` is an immutable persistence snapshot. `TransferRecordRepository.insert(...)` stores a record and returns it with its generated database ID. `findAll()` retrieves records ordered by descending creation timestamp, then descending database ID for equal timestamps. UUIDs and enum names are stored as text. Timestamps are serialized using `Instant.toString()` and parsed using `Instant.parse()`.

`startedAt` is the creation time of a transfer. `completedAt` is required for terminal states (`COMPLETED`, `REJECTED`, `FAILED`, `CANCELLED`) and must be null for non-terminal states. These consistency rules are enforced in Java, not by the SQL schema. A completed record must also account for all file bytes. A nullable contact ID preserves history when a contact is deleted.

The current repository rejects duplicate transfer UUIDs through the database uniqueness constraint. It is not yet wired to the transfer lifecycle or the JavaFX history screen in this baseline.

### Contact management

The JavaFX contact screen uses `ContactServiceImpl` backed by `ContactRepository`. It supports adding contacts through public-key import, editing alias/host/port, removing contacts and loading saved contacts. The service also exposes lookup by ID and fingerprint. The public key is not changed by contact updates.

Validation includes nonblank aliases (up to 100 characters), nonblank hosts (up to 253 characters), ports from 1 to 65535, and SHA-256 public-key fingerprints represented as 64 lowercase hexadecimal characters. The fingerprint must match the public key and duplicates are rejected.

The current `.pub` importer expects a Base64-encoded X.509 public key and ignores lines beginning with `#`. The cross-module public-key file contract remains subject to team validation.

### Manual persistence check

1. Start the application with `mvn javafx:run`.
2. Open Contacts and import a valid peer public key using a `.pub` file, alias, host and port.
3. Close the application and launch it again using the same database path and working directory.
4. Verify that the contact is still listed. Edit it, restart and verify the changes.
5. Remove the test contact, restart and verify that it no longer appears.

Use test contacts and public keys only. Do not commit local database files or private keys. The repository ignores common SQLite database files and WAL/SHM sidecars. The SQLite database itself is not configured for encryption at rest.

## Application configuration

Default settings are loaded from [`src/main/resources/config.default.properties`](src/main/resources/config.default.properties) by `AppConfig`.

| Property | Default | Description |
| --- | --- | --- |
| `network.port` | `5050` | Configured network port, currently displayed in the UI; actual listener integration pending |
| `database.path` | `data/encrypted-lan.db` | SQLite database file path |
| `logging.level` | `INFO` | Java logging level |

Missing or invalid configuration values fall back to defaults (path validation checks syntax, not filesystem accessibility). The current loader reads the classpath resource, not an external `config.properties` override. Edit the resource and restart through Maven to apply changes during development.

## Logging

`LoggingConfig` initializes the root JUL logger at application startup with one console handler and `SimpleFormatter`. Network logging uses the same standard API. Standard levels include `OFF`, `SEVERE`, `WARNING`, `INFO`, `CONFIG`, `FINE`, `FINER`, `FINEST` and `ALL`.

For example, set `logging.level=WARNING` to suppress informational application logs after logging initialization. Restore `INFO` after manual testing. Configuration-loading warnings can occur before the logging configuration is applied.

Never log private keys, session keys, passwords or transferred file contents.

## Testing and continuous integration

Run the complete suite:

```bash
mvn clean verify
```

Run the persistence and contact tests:

```bash
mvn "-Dtest=DatabaseTest,ContactRepositoryTest,ContactServiceImplTest,ContactValidatorTest,TransferRecordTest,TransferRecordRepositoryTest" test
```

Run configuration and logging tests:

```bash
mvn "-Dtest=AppConfigTest,LoggingConfigTest" test
```

The [GitHub Actions workflow](.github/workflows/ci.yml) uses Temurin JDK 21 on Ubuntu and runs `mvn -B clean verify` on pushes and pull requests targeting `main` or `develop`.

## Technical documentation

- [Conceptual data model (MCD)](docs/database/mcd.md)
- [Entity-relationship diagram](docs/database/er-diagram.md)
- [Database data dictionary](docs/database/data-dictionary.md)
- [Network protocol](docs/protocol.md)
- [Architecture decisions](docs/decisions.md) — draft for team review; distinguish implemented behavior from proposals.
- [M5/M7 Integration Contract](docs/integration/m5-m7-contract.md)
- [M5 Validation Report](docs/testing/m5-validation-report.md)

## Current implementation status

- **Contacts and persistence:** SQLite-backed contact management is wired into the JavaFX interface.
- **Configuration and logging:** centralized configuration, database path and console logging are integrated.
- **Network and cryptography:** TCP connections, message framing and cryptographic primitives exist as separate components.
- **Transfers:** transfer models, filename validation, incoming transfer and file writer classes exist; the full encrypted transfer pipeline is not yet integrated into the UI.
- **History:** the SQL table, transfer record model and repository are available. Automatic persistence and UI integration remain pending on this baseline. The current UI history uses in-memory demonstration records; its Clear History button only clears that list.
- **Integration:** the configured listening port is not yet connected to a running listener in `MainApp`. Cross-module contracts and end-to-end security must be validated before claiming a complete encrypted file transfer application.

## Pending M5 integrations

The following work is reported by M5 on separate draft pull requests. It is not part of the reviewed baseline and should not be treated as available on `develop` until merged and verified.

| Ticket | Branch | Reported status |
| --- | --- | --- |
| M5-18 | `feature/M5-18-transfer-history` | Terminal-event listener and idempotent persistence implemented on the feature branch; runtime integration and joint M5/M7 tests pending |
| M5-EX01 | `feature/M5-EX01-clear-transfer-history` | Persistent history deletion and UI confirmation implemented and locally validated; merge pending |
| M5-EX02 | `feature/M5-EX02-remove-simulations` | Simulation cleanup published in draft; remaining UI and real-service integration handed over to M6 |

M7 has confirmed the intended listener contract: a concrete `TransferService` will register and notify listeners on state changes, including all four terminal states. Runtime wiring must register `TransferHistoryListener` with that service. The timestamp lifecycle agreed by M5/M7 remains unchanged.

The current baseline declares `TransferService` as an interface only. End-to-end transfer execution, listener delivery and automatic SQLite history persistence must still be validated together. Do not interpret the existing demo controls as evidence of real encrypted transfers.

## Development workflow

Create a dedicated branch from `develop`, keep changes scoped to the relevant task, run the Maven verification suite and submit a pull request targeting `develop`. Do not commit local databases, private keys or other secrets.
