# Encrypted LAN File Transfer

A Java desktop application under development for encrypted file transfers between peers on a local area network (LAN). The project combines a JavaFX interface, TCP networking, cryptographic primitives and local SQLite persistence.

The current implementation supports persistent contact management and provides a SQLite persistence layer for transfer history. Automatic history recording is implemented on the M5 side (M5-18); integration with the concrete transfer service and the JavaFX history screen remains pending.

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

At startup, `MainApp` loads the configuration, creates a `Database` instance, initializes the schema and constructs `ContactRepository` and `ContactServiceImpl`. The contact list is then loaded from SQLite. The database directory is created automatically when needed.

The persistence layer uses JDBC with one connection per operation. Connections enable foreign key enforcement and a 5,000 ms busy timeout. Initialization enables Write-Ahead Logging (WAL) and executes the SQL schema in a transaction, rolling back on SQL failure. The initial schema is version 1 and can be initialized repeatedly without recreating existing tables.

### Database schema

| Table | Purpose | Current usage |
| --- | --- | --- |
| `contacts` | Contact ID, alias, public key, fingerprint, host and port | Persistent contact management |
| `transfer_records` | Transfer ID, optional contact ID, file metadata, progress, direction, status and timestamps | Model and repository available; automatic runtime integration pending |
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

The JavaFX history screen still uses in-memory demonstration records. Persistent history display and complete history deletion are not delivered by M5-18; they require further integration and development.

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
mvn "-Dtest=TransferRecordTest,TransferRecordRepositoryTest" test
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

## Current implementation status

- **Contacts and persistence:** SQLite-backed contact management is wired into the JavaFX interface.
- **Configuration and logging:** centralized configuration, database path and console logging are integrated.
- **Network and cryptography:** TCP connections, message framing and cryptographic primitives exist as separate components.
- **Transfers:** transfer models, filename validation, incoming transfer and file writer classes exist; the full encrypted transfer pipeline is not yet integrated into the UI.
- **History:** the SQL table, transfer record model and repository are available. The M5-18 listener implementation and unit tests are reported complete on the M5 feature branch. Registration with the concrete M7 service, end-to-end validation and persistent JavaFX history display remain pending. Complete history deletion is planned as a separate task.
- **Integration:** the configured listening port is not yet connected to a running listener in `MainApp`. Cross-module contracts and end-to-end security must be validated before claiming a complete encrypted file transfer application.

## Development workflow

Create a dedicated branch from `develop`, keep changes scoped to the relevant task, run the Maven verification suite and submit a pull request targeting `develop`. Do not commit local databases, private keys or other secrets.
