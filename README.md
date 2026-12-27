# Encrypted LAN File Transfer

A Java desktop application under development for encrypted file transfers between peers on a local area network (LAN). The project combines a JavaFX interface, TCP networking, cryptographic primitives and local SQLite persistence.

The current implementation supports persistent contact management and provides a SQLite persistence layer for transfer history. Automatic history recording is implemented on the M5 side (M5-18); the JavaFX history screen now loads and clears persisted records (M5-EX01). Integration with the concrete transfer service remains pending.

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
│   │   ├── transfer/     # Transfer model and incoming file handling
│   │   └── ui/           # JavaFX interface
│   └── resources/
│       ├── config.default.properties
│       ├── schema.sql
│       └── com/encryptedlan/ui/app.css
└── test/java/com/encryptedlan/  # Unit and integration tests
```

## Database and persistence

The application stores contacts and provides storage for transfer history in a local SQLite database. By default, the database file is `data/encrypted-lan.db`, relative to the application's working directory.

At startup, `MainApp` loads the configuration, creates a `Database` instance, initializes the schema and constructs `ContactRepository` and `ContactServiceImpl`. The contact list is then loaded from SQLite. MainApp also initializes TransferRecordRepository and loads persisted transfer history. The database directory is created automatically when needed.

The persistence layer uses JDBC with one connection per operation. Connections enable foreign key enforcement and a 5,000 ms busy timeout. Initialization enables Write-Ahead Logging (WAL) and executes the SQL schema in a transaction, rolling back on SQL failure. The initial schema is version 1 and can be initialized repeatedly without recreating existing tables.

### Database schema

| Table | Purpose | Current usage |
| --- | --- | --- |
| `contacts` | Contact ID, alias, public key, fingerprint, host and port | Persistent contact management |
| `transfer_records` | Transfer ID, optional contact ID, file metadata, progress, direction, status and timestamps | Persistent history display and deletion; automatic runtime integration pending |
| `schema_version` | Applied schema version and timestamp | Initial version recorded |

The contact fingerprint is unique. The `transfer_records.contact_id` foreign key is nullable and uses `ON DELETE SET NULL`, so deleting a contact does not delete associated rows. The history repository supports persistent transfer records. M5-18 also handles contacts deleted before a terminal transfer is recorded, according to the current M5 implementation status; runtime integration remains to be validated.

See [schema.sql](src/main/resources/schema.sql) for the SQL definitions.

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

Unregister the listener when it is no longer needed:

```java
transferService.removeListener(historyListener);
```

This is an integration example, not an existing application startup configuration. As of the M5-18 review, only the `TransferService` interface was found in `develop` and the three inspected M7 feature branches. Registration with the concrete service and end-to-end validation remain pending.

#### Validation

Run `mvn clean verify` to check the persistence implementation and existing tests. Once M7 integration is available, verify that a real transfer in each terminal state produces exactly one SQLite history record, that repeated notifications do not create duplicates, and that saved records survive an application restart. Verify the deleted-contact case as well.

### Clear transfer history (M5-EX01)

The JavaFX Transfer History screen loads persisted records through `TransferRecordRepository.findAll()` at startup and when the history screen is opened. The four startup demonstration records have been removed. The persisted history is loaded from SQLite.

To clear the history:

1. Open **Transfer History** and click **Clear History**.
2. Confirm the destructive action or select **Cancel** to keep the history. Closing the dialog also cancels the action.
3. On confirmation, `TransferRecordRepository.deleteAll()` executes `DELETE FROM transfer_records` and returns the number of deleted rows.
4. Only after successful deletion does the application clear the displayed history. SQL errors are logged and displayed to the user without clearing the displayed list.
5. The button is disabled when the displayed history is empty.

This operation targets only transfer history records. It does not delete contacts or physical files, nor does it cancel active transfers. New terminal transfer records may appear after a clear operation once real transfer service integration is available. No database schema change is required. Database operations in this implementation are synchronous on the JavaFX application thread.

#### Automated verification

```bash
mvn "-Dtest=TransferRecordRepositoryTest" test
mvn clean verify
```

The repository tests cover deletion, affected-row counts, an empty history, preservation of contacts, persistence after reopening the database, insertion after deletion and repeated deletion.

#### Manual SQLite and JavaFX verification

Use an isolated database, not the application's normal database:

1. Close the application and temporarily set `database.path=data/test-history.db` in `src/main/resources/config.default.properties`.
2. Launch with `mvn javafx:run`, verify the configured database path, then close the application.
3. Insert three valid test transfer records in the isolated SQLite database and verify that `SELECT COUNT(*) FROM transfer_records;` returns 3.
4. Launch the application, open Transfer History and verify that all three records appear.
5. Cancel a clear operation, restart the application and verify that all three records remain.
6. Confirm a clear operation and verify that the table is empty and the button disabled.
7. Close the application and check that the same SQL count returns 0. Restart and verify that the history remains empty.
8. Restore the original database path and run `mvn clean verify`. Do not commit the test database or temporary configuration changes.

Development validation reported: all 13 manual checks passed, the SQLite count changed from 3 to 0, and the final Maven build succeeded. This validates the UI-to-database deletion path with seeded records, not the real LAN transfer pipeline. Live transfer behavior and end-to-end file preservation still require integration testing with M7.

M5-EX02 addresses removal of simulation features and misleading indicators. Remaining UI work should be checked against the current implementation.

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
mvn "-Dtest=DatabaseTest,ContactRepositoryTest,ContactServiceImplTest,ContactValidatorTest" test
```

Run the transfer record and repository tests:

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
- **Transfers:** transfer models, filename validation, incoming transfer and file writer classes exist; the full encrypted transfer pipeline is not yet integrated into the UI.
- **History:** the SQL table, transfer record model and repository are available. The M5-18 listener implementation and unit tests are reported complete on the M5 feature branch. M5-EX01 adds persistent JavaFX history display, confirmation and complete history deletion, with manual SQLite validation reported successful. Registration with the concrete M7 service and end-to-end validation remain pending. M5-EX02 addresses removal of simulation features and misleading indicators.
- **Integration:** the configured listening port is not yet connected to a running listener in `MainApp`. Cross-module contracts and end-to-end security must be validated before claiming a complete encrypted file transfer application.

## Development workflow

Create a dedicated branch from `develop`, keep changes scoped to the relevant task, run the Maven verification suite and submit a pull request targeting `develop`. For dependent work, M5-EX01 is based on `feature/M5-18-transfer-history`; its initial pull request targets that branch and must be reviewed and retargeted to `develop` after M5-18 is integrated, with the diff checked again. Runtime integration and end-to-end validation remain pending. Do not commit local databases, private keys or other secrets.
