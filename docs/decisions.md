# Architecture decisions — Encrypted LAN File Transfer

**Scope:** integrated architecture (M1 Network, M2 Framing, Crypto, M5 Contacts/Persistence, M7 Transfer, UI)
**Review baseline:** `Projet_JAVA_M5-EX03.zip` (develop snapshot supplied for M5-EX03); earlier cross-module decisions retained.
**Status:** **DRAFT FOR TEAM REVIEW — not an approved specification**
**M5 update:** 2026-12-02; timestamp model and history repository present in the baseline. Subsequent M5 draft PRs are tracked separately below.
**Owners for review:** M1 / M2 / Crypto / M5 / M7 / UI
**Related:** `docs/protocol.md`, `docs/database/data-dictionary.md`, `src/main/resources/schema.sql`

> **Reading convention:** **IMPLEMENTED** means verified in the review baseline or explicitly updated for the M5 branch above; **PROPOSED** is an integration decision not yet merged; **OPEN** must be agreed before interoperability. These are not interchangeable. This document replaces the outdated claim of “18 tests” and the module-only scope of the previous document. It does **not** claim team approval.

## 1. Scope, ownership, module boundaries

| Area | Implemented in current archive | Responsibility / next step |
|---|---|---|
| M1 TCP connections | `NetworkService`, `NetworkServiceImp`, `ConnectionListener`, `PeerConnection`, `ConnectionLimiter` | Open/accept/close sockets; notify peers; enforce connection limit. No transfer protocol business logic. |
| M2 framing | `Message`, `MessageType`, `MessageCodec`; see `protocol.md` | Encode/decode TYPE/LENGTH/PAYLOAD; payload bytes remain opaque. |
| Crypto | `KeyPairManager`, `Fingerprint`, `SessionKey`, `AesGcmChunkCipher` | Crypto primitives exist; **peer authentication, key exchange, nonce derivation and secure session integration are not established by these classes**. |
| M5 contacts | `Contact`, `ContactService`, `ContactServiceImpl`, `ContactRepository` | Contact identity and address book. |
| M5 persistence | `Database`, `schema.sql`, `ContactRepository`, `TransferRecord`, `TransferRecordRepository` | SQLite initialization, contacts persistence, transfer history storage and retention after contact deletion. Automatic history insertion is developed on the M5-18 draft branch; runtime integration is pending. |
| M7 transfer | `Transfer`, `TransferStatus`, `SafeFileName`, `IncomingTransfer`, `IncomingFileWriter`, `TransferException`, `TransferService`, `TransferServiceImpl` and `TransferListener` | Transfer state, safe file names, local reception and the service that coordinates it (#61). `sendFile` is not supported by this version of the service. Network reception (#64), sending (#65), the payload codecs and the `MainApp` wiring are pending. |
| UI | `MainApp` | UI exists; transfer/contact demo data and simulated actions are present; not evidence of end-to-end integration. |

**IMPLEMENTED:** The M1 connection limit is **10 connections total** (incoming + outgoing) per `NetworkServiceImp` instance, through a shared `ConnectionLimiter`. The configurable limiter default is also 10. An established connection is not the same as an active transfer; **no global maximum concurrent transfers is implemented**. M1 sets a 5,000 ms connect timeout and a 30,000 ms socket-read timeout on its outgoing sockets. Incoming timeout behavior must not be assumed equivalent without further review.

## 2. Existing transfer model and state machine — IMPLEMENTED

`Transfer` holds `UUID id`, validated NFC `fileName`, `Direction` (`SEND` / `RECEIVE`), `long totalBytes`, nullable `Long contactId`, `bytesDone`, `TransferStatus status`, immutable `Instant startedAt`, and nullable `Instant completedAt`.

- The existing `Transfer(String, Direction, long)` constructor is preserved; an overload accepts `Long contactId`.
- `Transfer.incoming(UUID, String, long[, Long])` preserves the remote UUID and creates `Direction.RECEIVE`.
- Validations: name via `SafeFileName`, non-null direction/id, non-negative size, positive contact ID if present.
- `addBytes(long)` rejects nonpositive increments, over-limit totals and updates after a terminal state; synchronized updates protect the counter.
- `moveTo()` is synchronized; `status` is volatile. `startedAt` is initialized during construction and remains immutable. `completedAt` is initialized when a valid transition reaches a terminal state. All transition validations occur before timestamp modification. A transition to `COMPLETED` requires `bytesDone == totalBytes`.

| Current state | Allowed next states |
|---|---|
| `PENDING` | `AWAITING_ACCEPT`, `FAILED` |
| `AWAITING_ACCEPT` | `IN_PROGRESS`, `REJECTED`, `FAILED`, `CANCELLED` |
| `IN_PROGRESS` | `COMPLETED`, `CANCELLED`, `FAILED` |
| `COMPLETED`, `REJECTED`, `FAILED`, `CANCELLED` | none |

**OPEN:** Determine which local and remote events cause each transition, how an early cancellation is represented (`PENDING -> CANCELLED` is currently invalid), and whether `COMPLETED` also requires authenticated final acknowledgment. Do not change `TransferStatus.canMoveTo()` without a compatibility review.

## 3. Contact identity contract — PROPOSED, strongly supported by M5

- **PROPOSED:** Use `Long contactId` in `TransferService.sendFile(Path file, Long contactId)` to match `Contact.id(): long`, `ContactService.findById(long)` and SQLite `transfer_records.contact_id INTEGER REFERENCES contacts(id)`.
- **IMPLEMENTED mismatch:** Current `TransferService.sendFile(Path, String contactId)` still takes `String`; current `Transfer` stores nullable `Long`. This is a **public API change**, not already delivered.
- Fingerprint is a **separate SHA-256 hex digest of the public key**, used for identity verification; it is not the contact database ID nor the hash of the transferred file.
- SQLite allows nullable contact FK and `ON DELETE SET NULL`; `ContactService` may resolve a local numeric ID to `host`, `port`, and public key before connecting.
- **OPEN:** Whether `sendFile` should accept `long` (required contact) or `Long` (nullable); behavior for an unknown/deleted contact, and whether remote, unknown senders are stored with `contactId = NULL`.

## 4. Timestamps and persistence — M5/M7 agreed contract

**Status:** Timestamp lifecycle agreed by M5 and M7, implemented in the baseline; local tests reported successful. Runtime integration remains pending.

### Timestamp semantics

- `startedAt` represents the transfer creation time.
- It is initialized during construction while the transfer is in the `PENDING` state.
- It is mandatory and immutable throughout the transfer lifecycle.
- The same rules apply to incoming and outgoing transfers.
- `completedAt` represents the time at which a transfer reaches a terminal state.
- It remains null for non-terminal states.
- It is initialized when a valid transition reaches a terminal state.
- Terminal states are identified using `TransferStatus.isTerminal()`.

### Status and timestamp consistency

| Transfer status | startedAt | completedAt |
|---|---|---|
| PENDING | Required | Null |
| AWAITING_ACCEPT | Required | Null |
| IN_PROGRESS | Required | Null |
| COMPLETED | Required | Required |
| FAILED | Required | Required |
| REJECTED | Required | Required |
| CANCELLED | Required | Required |

### Transition safety

- Existing state machine transitions are preserved.
- Transition validation must occur before any timestamp modification.
- Invalid transitions must not modify the transfer status or either timestamp.
- A terminal timestamp must not be overwritten by subsequent invalid transition attempts.

### Persistence contract

- `TransferRecord` enforces consistency between transfer status and timestamp presence.
- SQLite stores timestamps in `started_at` and `completed_at`.
- `started_at` is mandatory; `completed_at` is nullable at schema level.
- The schema does not enforce status/timestamp correspondence.
- The repository serializes timestamps as ISO-8601 UTC strings using `Instant.toString()` and reads them using `Instant.parse()`.
- Chronological ordering uses Java `Instant` comparisons.

### Verification

The timestamp lifecycle and persistence constraints are covered by `TransferTest`, `TransferStatusTest`, `TransferRecordTest` and `TransferRecordRepositoryTest`.

The complete `mvn clean verify` was reported successful by M5 following implementation. The exact test count was not provided.

### Remaining considerations

- Formal team approval of the timestamp serialization format.
- Whether to enforce `completedAt >= startedAt`.
- Compatibility with any previously persisted records using the former timestamp semantics.
- Runtime registration and integration testing of M5-18 terminal history persistence.

**Decision reference:** M5/M7 GitHub issue concerning transfer timestamp alignment (M5-15 prerequisite).

## 5. Framing and payload boundary — IMPLEMENTED vs PROPOSED

**IMPLEMENTED by M2:** `TYPE` = 1 byte, `LENGTH` = 4-byte signed big-endian integer, `PAYLOAD` = exactly `LENGTH` raw bytes. Valid frame payload length: `0..1,048,576` bytes. Codes: `TRANSFER_OFFER=1`, `TRANSFER_ACCEPT=2`, `TRANSFER_REJECT=3`, `FILE_CHUNK=4`, `TRANSFER_COMPLETE=5`, `TRANSFER_ACK=6`, `TRANSFER_ERROR=7`. `MessageCodec` validates framing only. `PeerConnection.send` serializes writes; `receive` permits one reader at a time and wraps I/O errors in `NetworkException`.

**PROPOSED with M2:** `DataOutputStream` / `DataInputStream` for **application payloads**, UUID as two big-endian longs, UTF-8 with explicit byte length (not Java's modified UTF-8 `writeUTF()`), chunk data 64 KiB, transfer-id in every message. The layouts are in `docs/protocol.md` §§4–7. Payload serialization by M2 remains pending.

**AGREED in #63 for v1:** M2, M3, M4 and M7 confirmed the signed offer and the 40-byte authenticated final ACK of #39. M2 and M7 agreed on the reject and error codes. There is no resume after a disconnect and no whole-file digest. The replay cache is kept in memory only, so it is lost on restart.

**PENDING:** merge #39, publish the M2 codecs, and fix the read timeout in the middle of a frame before merging #64.

## 6. File name and file write safety — IMPLEMENTED/INTEGRATION REQUIRED

**IMPLEMENTED:** `SafeFileName.validate` normalizes to NFC and rejects null/empty names, names over 255 UTF-8 bytes, traversal or separators, control and bidirectional-control characters, forbidden Windows characters and Windows device names including superscript variants. `resolveInside` chooses a lexical child of the user-selected destination directory, includes collision suffixes (with UTF-8-aware stem shortening), and counts dangling symlinks as occupied (`NOFOLLOW_LINKS`). A user-selected directory symlink may be followed deliberately.

**IMPLEMENTED:** `IncomingTransfer` consumes consecutive plaintext chunk indices starting at zero. `IncomingFileWriter` stages those bytes in the destination directory and checks the total before creating the final hard link. The hard link claims the final name without replacing an existing entry and requires filesystem support. Since #53 the writer tries the next validated candidate on collision and removes the temporary link at publication, with a cleanup retry on close. See #34, #35, and #36 for the original local receive path.

**OPEN:** The network-to-disk pipeline still needs authenticated inbound metadata and chunks, and end-to-end coverage of authenticated sessions, concurrent receives, and the final confirmation to the sender.

**OPEN:** Windows long absolute paths beyond the filename component are handled by OS/JVM I/O outcomes; the 255-byte name limit is not a global path-length guarantee.

## 7. Crypto and integrity responsibilities — OPEN integration design

**IMPLEMENTED primitives:** AES-GCM chunk encrypt/decrypt method accepts caller-supplied `SecretKey`, `nonce`, `aad`, and bytes, using 128-bit GCM authentication tags. `SessionKey` can generate an AES-256 key; `Fingerprint` computes public-key SHA-256 digest.

**NOT IMPLEMENTED:** authenticated peer handshake; exchange/derivation of common AES session keys; nonce uniqueness enforcement; AAD structure; replay protection; transfer-specific key binding; end-to-end crypto-enabled chunk transfer. **Never imply that the existence of `AesGcmChunkCipher` alone makes the transfer secure.**

**PROPOSED:** A whole-file SHA-256 digest may provide an extra end-to-end content check, but a bare hash included in an unauthenticated offer is not an authenticity guarantee. Crypto lead must approve authentication and encryption construction before production transfers.

## 8. Callbacks, threading and error boundaries — OPEN policy

**IMPLEMENTED interfaces:** `TransferListener.onStatusChanged(Transfer)`, `.onProgress(Transfer)`, `.onError(Transfer, String)`; `TransferService` declares `sendFile(Path,String)`, `acceptTransfer(UUID,Path)`, `rejectTransfer(UUID)`, `cancelTransfer(UUID)`, `addListener`, `removeListener`.

**IMPLEMENTED in #61:** `TransferServiceImpl` keeps active transfers by UUID and refuses a duplicate offer. Listeners receive frozen `Transfer` copies, in order, on one thread owned by the service, outside its locks. An exception in one listener does not affect the others. Unknown or finished transfers raise `TransferException`. `close()` fails unfinished transfers and waits up to 5 seconds for the last events. The application stops in this order: `NetworkService.stop()`, `TransferServiceImpl.close()`, then the database (#58).

**PROPOSED:** UI marshals display changes onto JavaFX Application Thread with `Platform.runLater(...)`. Do not call JavaFX APIs from the network thread or the listener thread.

**IN REVIEW in #64 and #65:** connection ownership and close policy, cancel and error propagation, timeouts, and an asynchronous `sendFile(Path, long)`. M6 still has to confirm this signature in #57.

**OPEN:** concurrency/resource quotas; persistence failure policy.

## 9. Testing and CI — IMPLEMENTED baseline, not a fresh test run

- `pom.xml`: Java release 21, JUnit Jupiter 5, Maven Surefire; `.github/workflows/ci.yml` runs `mvn -B clean verify` on Ubuntu for pushes/PRs targeting `main` or `develop`.
- Archive includes test sources for contact, crypto, network/codec, persistence, `SafeFileName`, `TransferStatus`, `Transfer`. It also includes new `ConnectionLimiterTest` and expanded network tests compared with previous local logs.
- **Previously reported by user on 2026-11-19:** 183 tests, 0 failures, on their Windows checkout. **Do not interpret this as a verified count for the newer uploaded archive**; execute CI again after changes.
- Minimum integration tests still needed: byte-exact payload round trips/malformed payloads, two-peer exchange with deterministic UUID matching, truncated chunk and excessive length rejection, out-of-order/duplicate chunks, AES-GCM tamper detection with unique nonce policy, final acceptance/ACK semantics, zero-byte files, collision/race-safe receiver, cancellation and connection timeout, persistence FK and timestamp compatibility, listener failure isolation, and multiple peer connections.

## 10. Pending decisions and change ownership (team sign-off checklist)

| ID | Decision needed | Owner(s) | Gate |
|---|---|---|---|
| D-01 | Change `TransferService.sendFile` to `Long` / `long`, unknown-contact behavior | M5 + M7 + UI | Before service implementation |
| D-02 | Timestamp lifecycle approved and implemented; UTC storage format approval pending | M5 + M7 | Before history integration |
| D-03 | Ratify field-by-field payload wire specification, sizes, strict parsing | M2 + M7 | Before payload codec implementation |
| D-04 | ACK final vs per chunk, retransmission, recovery and zero-length completion | M2 + M7 | Before integration |
| D-05 | Secure handshake, nonce/AAD/tag layout, encryption boundary, digest authentication | Crypto + M2 + M7 | Before secure exchange |
| D-06 | Error/reject code registry and bad-message behavior | M2 + M7 | Before wire interoperability |
| D-07 | Callback threading, transfer lifecycle cleanup, cancellation and concurrency limits | M1 + M7 + UI | Before service implementation |
| D-08 | Receiving-file atomic creation/rename, symlinks, partial-file cleanup | M7 | Before receiver implementation |
| D-09 | Approve `docs/protocol.md`, `docs/decisions.md` and PR after review | Whole team | Before marking specifications approved |

## 11. Suggested PR sequence — not committed in the reviewed archive

1. **Documentation PR** containing only the reviewed drafts and explicit open questions.
2. **M5/M7 contract alignment PR** covering timestamp lifecycle alignment (present in the reviewed baseline); the `contactId` service signature remains subject to D-01 sign-off. Update unit tests and callers as applicable.
3. **M2/M7 payload codec PR** after D-03/D-04/D-06 approval; golden byte fixtures and strict malformed payload tests.
4. **Secure transport and reception integration PRs** after Crypto review and D-05/D-08; separate persistence, UI and full end-to-end verification.

**Approval record:** pending — do not mark `ELAN-6`, M2/M7 protocol, or end-to-end file transfer complete based only on this document.

### Transfer history repository — M5-16

**Status:** Implemented in the reviewed baseline; tests reported successful. Timestamp lifecycle agreed by M5/M7 and enforced by TransferRecord.

#### Repository contract

- `TransferRecordRepository.insert(TransferRecord record)` inserts a new transfer record and returns an immutable record containing the generated SQLite identifier.
- `TransferRecordRepository.findAll()` returns all transfer records, ordered from newest to oldest by `startedAt`.
- Records with identical timestamps are ordered by descending database identifier.

#### Persistence rules

- UUIDs are stored as text.
- Directions and transfer statuses are stored using their enum names.
- Timestamps are currently stored as ISO-8601 UTC strings using `Instant.toString()`.
- Nullable contact identifiers and completion timestamps are preserved.
- Duplicate transfer identifiers are rejected by the database.
- Foreign key constraints are enforced.

#### Ordering strategy

Chronological ordering is performed in Java using `Instant` comparisons to preserve nanosecond precision and avoid incorrect lexicographical ordering of timestamps with variable fractional precision.

This approach may be revisited when pagination is introduced.

#### Testing

Integration tests use isolated temporary SQLite databases and cover insertion, retrieval, generated identifiers, nullable fields, integrity constraints, chronological ordering, timestamp precision and persistence after reopening the database.

#### Pending decisions

- Final approval of the timestamp storage contract.
- Integration with the transfer lifecycle managed by M7.

Automatic transfer history insertion is outside the scope of M5-16; see the M5-18 decision below.

### Transfer history retention after contact deletion — M5-17

**Decision:** Transfer history must be preserved when an associated contact is deleted.

#### Rationale

Transfer history represents past application activity and must remain available independently of the current contact list.

Deleting a contact must not result in the loss of historical transfer records.

#### Implementation

The SQLite schema enforces this behavior through the following foreign key constraint:

```sql
FOREIGN KEY (contact_id) REFERENCES contacts(id)
    ON DELETE SET NULL
```

When a contact is deleted:

- The contact is removed from the contacts table.
- Associated transfer records are preserved.
- Their `contact_id` is automatically set to `NULL`.
- All other transfer record fields remain unchanged.
- Transfers unrelated to the deleted contact remain unaffected.

The Java persistence model represents a missing contact identifier using a nullable `Long`.

#### UI integration — M5/M6 contract

Transfer history consumers must support records without an associated contact.

The following display rules apply:

- If the associated contact exists, display its alias.
- If `contactId` is `null`, display `Unknown or deleted contact`.
- If the associated contact cannot be found, display `Unknown or deleted contact`.
- The absence of an associated contact must not prevent a transfer record from being displayed.

The fallback label is a presentation-layer value and must not be stored in the database.

**Status:** Proposed by M5, pending M6 confirmation and implementation.

#### Verification

Integration tests in `TransferRecordRepositoryTest` verify:

- Preservation of all transfer record fields except the contact identifier.
- Preservation of multiple transfers associated with a deleted contact.
- Isolation of unrelated transfer records.

This decision is independent of the transfer timestamp contract.

## 12. M5 follow-up decisions — draft branches, not baseline features

### M5-18 — Automatic terminal history persistence

**Status:** M5 implementation and local tests reported complete; draft PR `feature/M5-18-transfer-history`. Runtime integration with M7 is pending.

- Persist terminal status notifications through `TransferHistoryListener` and `TransferRecordRepository.insertIfAbsent(...)`.
- Use the unique `transfer_id` and targeted `ON CONFLICT(transfer_id) DO NOTHING` to make repeated notifications idempotent; unrelated SQL errors must not be silently treated as duplicates.
- Resolve the optional contact ID within the INSERT statement; a missing/deleted contact becomes NULL. No schema change is required.
- Register the listener on the actual service instance at application composition time. See [M5/M7 integration contract](integration/m5-m7-contract.md).

### M5-EX01 — Explicit history deletion

**Status:** development and 13/13 functional checks reported complete; draft PR `feature/M5-EX01-clear-transfer-history`, dependent on M5-18.

- `deleteAll()` deletes transfer history records, not contacts or schema metadata.
- UI confirmation precedes deletion; UI is cleared only after successful database deletion. Cancellation preserves records.
- History retention on contact deletion remains unchanged. Explicit history clearing is distinct from contact deletion. A newly arriving terminal event may create a new record; deletion is not a permanent suppression mechanism.

### M5-EX02 — Removal of simulation features

**Status:** cleanup and handover reported complete on `feature/M5-EX02-remove-simulations`; draft PR depends on EX01. Remaining UI integration belongs to M6 in coordination with M1/M3/M7.

- Remove demo transfers, artificial progress, simulated history and misleading status indicators.
- Keep transmission disabled until a real service is wired. Do not advertise unverified security guarantees.
- Preserve contacts, SQLite history and explicit history deletion.
- Real RSA identity, TCP lifecycle, transfer progress, incoming notifications and cancellation remain integration tasks.

These decisions document work reported on separate branches, not functionality available in the reviewed develop snapshot. M5-EX03 changes documentation only and targets develop independently. Reconcile these status statements after the respective merges.
