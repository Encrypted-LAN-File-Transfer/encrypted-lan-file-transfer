# Encrypted LAN File Transfer

A Java desktop application under development for encrypted file transfers between peers on a local area network (LAN). The project combines a JavaFX interface, TCP networking, cryptographic primitives and local SQLite persistence.

The current implementation supports persistent contact management and provides a SQLite persistence layer for transfer history. Automatic history recording is implemented on the M5-18 feature branch. M7 reported successful integration tests with the concrete transfer service; application startup wiring, persistent JavaFX history display and end-to-end validation remain pending.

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
│   │   ├── persistence/  # SQLite initialization, contact and transfer history repositories
│   │   ├── transfer/     # Transfer models, service and file handling
│   │   └── ui/           # JavaFX interface
│   └── resources/
│       ├── config.default.properties
│       ├── schema.sql
│       └── com/encryptedlan/ui/app.css
└── test/java/com/encryptedlan/  # Unit and integration tests
```

## Database and persistence

The application stores contacts and provides storage for transfer history in a local SQLite database. By default, the database file is `data/encrypted-lan.db`, relative to the application's working directory.

At startup, `MainApp` loads the configuration, creates a `Database` instance, initializes the schema and constructs `ContactRepository` and `ContactServiceImpl`. The contact list is then loaded from SQLite. The database directory is created automatically when needed.

The persistence layer uses JDBC with one connection per operation. Connections enable foreign key enforcement and a 5,000 ms busy timeout. Initialization enables Write-Ahead Logging (WAL) and executes the SQL schema in a transaction, rolling back on SQL failure. The initial schema is version 1 and can be initialized repeatedly without recreating existing tables.

### Database schema

| Table | Purpose | Current usage |
| --- | --- | --- |
| `contacts` | Contact ID, alias, public key, fingerprint, host and port | Persistent contact management |
| `transfer_records` | Transfer ID, optional contact ID, file metadata, progress, direction, status and timestamps | Persistent history; M5-18 terminal-event listener implemented, application wiring pending |
| `schema_version` | Applied schema version and timestamp | Initial version recorded |

The contact fingerprint is unique. The `transfer_records.contact_id` foreign key is nullable and uses `ON DELETE SET NULL`, so deleting a contact does not delete associated rows. The `TransferRecord` model and `TransferRecordRepository` support persistent records independently of the UI. M5-18 also handles contacts deleted before a terminal transfer is recorded. M7 reported successful integration tests with the concrete transfer service; application wiring and end-to-end validation remain pending.

See [schema.sql](src/main/resources/schema.sql) for the SQL definitions.

### Transfer history repository

`TransferRecord` is an immutable persistence snapshot. `TransferRecordRepository.insert(...)` stores a record and returns it with its generated database ID. `findAll()` retrieves records ordered by descending creation timestamp, then descending database ID for equal timestamps. UUIDs and enum names are stored as text. Timestamps are serialized using `Instant.toString()` and parsed using `Instant.parse()`.

`startedAt` is the creation time of a transfer. `completedAt` is required for terminal states (`COMPLETED`, `REJECTED`, `FAILED`, `CANCELLED`) and must be null for non-terminal states. These consistency rules are enforced in Java, not by the SQL schema. A completed record must also account for all file bytes. A nullable contact ID preserves history when a contact is deleted.

The repository enforces unique transfer UUIDs. The regular `insert(...)` method rejects duplicates; M5-18 adds `insertIfAbsent()` for idempotent terminal-event recording. Application startup wiring and JavaFX history integration remain pending.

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

### Automatic transfer history (M5-18)

`TransferHistoryListener` is responsible for recording transfers in SQLite when they reach a terminal status, using `TransferRecord` and `TransferRecordRepository`.

Supported terminal statuses:

- `COMPLETED`
- `REJECTED`
- `FAILED`
- `CANCELLED`

The M5 implementation is designed to provide the following behavior:

- Non-terminal transfers and progress notifications do not create history records.
- Repeated notifications for the same transfer ID do not create duplicate records. The repository uses `insertIfAbsent()` with a conflict rule targeting the unique transfer ID.
- History is preserved when a contact is deleted, including when the contact is removed before the transfer is recorded.
- Database errors are logged rather than silently ignored.

#### Integration with M7

Register the listener with the concrete `TransferService` instance at service initialization, using the existing initialized database:

```java
TransferRecordRepository historyRepository =
        new TransferRecordRepository(database);

TransferHistoryListener historyListener =
        new TransferHistoryListener(historyRepository);

transferService.addListener(historyListener);
```

Unregister the listener only when it is no longer needed and pending terminal notifications have been processed:

```java
transferService.removeListener(historyListener);
```

This is an integration example, not an existing application startup configuration. The concrete `TransferServiceImpl` is available in `develop` following PR #61. M7 reported that four integration tests covering the terminal states passed with PR #48, using listener registration rather than manual callbacks (see issue #49). The service dispatches ordered notifications using frozen transfer snapshots. Register the history listener before the first transfer.

During application shutdown, stop the network service first (`NetworkService.stop()`), then close the transfer service (`TransferServiceImpl.close()`), and only then release any persistence resources. Keep the history listener registered while pending terminal notifications are being processed. Application wiring and shutdown behavior still require joint validation.

#### Validation

Run `mvn clean verify` to check the persistence implementation and existing tests. During end-to-end integration, verify that a real transfer in each terminal state produces exactly one SQLite history record, that repeated notifications do not create duplicates, and that saved records survive an application restart. Verify the deleted-contact case as well.

The JavaFX history screen still uses in-memory demonstration records. Persistent history display is outside M5-18. Persistent history deletion and UI confirmation are implemented separately in M5-EX01 (PR #50), pending merge and joint UI validation.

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

Run the transfer record, repository and history listener tests:

```bash
mvn "-Dtest=TransferRecordTest,TransferRecordRepositoryTest,TransferHistoryListenerTest" test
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
- **Transfers:** transfer models, filename validation, incoming transfer and file writer classes exist, and the concrete transfer service is available following PR #61; the full encrypted transfer pipeline is not yet integrated into the UI.
- **History:** the SQL table, transfer record model and repository are available. M5-18 implements terminal-event persistence, duplicate prevention and deleted-contact handling. M7 reported successful integration tests with the concrete service. Application wiring and persistent JavaFX history display remain pending. The current UI uses in-memory demonstration records; persistent history deletion is implemented separately in M5-EX01 and is pending merge.
- **Integration:** the configured listening port is not yet connected to a running listener in `MainApp`. Cross-module contracts and end-to-end security must be validated before claiming a complete encrypted file transfer application.

## Pending M5 integrations

The following M5 work is tracked in separate pull requests. M5-18 is included in this feature branch; none of these changes should be treated as available on `develop` until the corresponding pull request is merged and verified.

| Ticket | Branch | Reported status |
| --- | --- | --- |
| M5-18 | `feature/M5-18-transfer-history` | Terminal-event listener and idempotent persistence implemented; four integration tests reported successful by M7; application wiring and merge pending (PR #48) |
| M5-EX01 | `feature/M5-EX01-clear-transfer-history` | Persistent history deletion and UI confirmation implemented and locally validated; merge pending (PR #50) |
| M5-EX02 | `feature/M5-EX02-remove-simulations` | Simulation cleanup published in draft; remaining UI and real-service integration handed over to M6 (PR #51) |

M7 has implemented the concrete `TransferServiceImpl` in PR #61, with listener registration and ordered status notifications, including all four terminal states. M7 reported successful automatic SQLite history recording in integration tests with PR #48. Runtime wiring must register `TransferHistoryListener` before the first transfer. The timestamp lifecycle agreed by M5/M7 remains unchanged.

The concrete transfer service is now available in `develop`. Application wiring, real network transfers and persistent JavaFX history display still require joint end-to-end validation. The shutdown order described above must be respected. Do not interpret existing demo controls as evidence of real encrypted transfers.

## Development workflow

Create a dedicated branch from `develop`, keep changes scoped to the relevant task, run the Maven verification suite and submit a pull request targeting `develop`. Do not commit local databases, private keys or other secrets.
