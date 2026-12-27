# M5/M7 integration contract — automatic transfer history

**Status:** agreed requirements, runtime implementation pending (2026-12-02). This document records the M7 coordination message and the interface/model in the reviewed develop snapshot. It is not evidence of end-to-end validation or team-wide approval.

## Existing API

`TransferService` declares `void addListener(TransferListener listener)` and `void removeListener(TransferListener listener)`. `TransferListener` declares:

```java
void onStatusChanged(Transfer transfer);
void onProgress(Transfer transfer);
void onError(Transfer transfer, String message);
```

The reviewed service interface uses `sendFile(Path file, String contactId)`; the proposed numeric ID API remains an open decision. No concrete service is present in this snapshot.

## Agreed responsibilities

M7 will retain registered listeners and notify them on state changes, including all four terminal states. M5 provides terminal history persistence on its draft branch. Application wiring (coordinated with M6/M7) will register `TransferHistoryListener` on the real service before transfers begin. M7 will communicate the implementation branch/PR for joint validation.

| Status | startedAt | completedAt | History insertion expected |
| --- | --- | --- | --- |
| PENDING | required | null | no |
| AWAITING_ACCEPT | required | null | no |
| IN_PROGRESS | required | null | no |
| COMPLETED | required | required | yes |
| REJECTED | required | required | yes |
| FAILED | required | required | yes |
| CANCELLED | required | required | yes |

`startedAt` is immutable and initialized at construction, not at acceptance. `completedAt` is set only on entry into a valid terminal state. Notify status listeners after the state and timestamp have been updated. Invalid transitions must not alter timestamps; completion requires all bytes transferred. These rules apply to incoming and outgoing transfers. Persistence serializes `Instant` values as ISO-8601 UTC text; formal team approval of the storage format remains open.

## Persistence behavior (M5-18 draft)

Store the transfer UUID, optional contact ID, file name, total and transferred bytes, direction, status and timestamps. Use targeted duplicate handling on `transfer_id`; preserve history when a contact is deleted. Repeated terminal notifications must not duplicate a record. No automatic history insertion is claimed for the baseline.

## Runtime integration checklist (pending)

- [ ] Obtain M7 implementation branch and inspect the actual constructor and lifecycle.
- [ ] Register the history listener once on the service instance before transfers start; coordinate removal/shutdown.
- [ ] Verify notifications after valid state transitions and all four terminal states for applicable directions.
- [ ] Verify non-terminal progress does not insert history.
- [ ] Verify timestamps and byte counts, duplicate notification handling, missing/deleted contacts and persistence after reopening SQLite.
- [ ] Verify listener failure handling, threading and callback ordering with M7; keep database I/O and JavaFX updates from blocking inappropriate threads.
- [ ] Run Maven verification and joint runtime tests; record results before marking M5-18 ready for review.

The threading, failure/retry policy and lifecycle details are recommendations to validate, not agreements already confirmed by M7.

## References

- [Architecture decisions](../decisions.md)
- [Database dictionary](../database/data-dictionary.md)
- [TransferService](../../src/main/java/com/encryptedlan/transfer/TransferService.java)
- [TransferListener](../../src/main/java/com/encryptedlan/transfer/TransferListener.java)
- [Transfer model](../../src/main/java/com/encryptedlan/transfer/Transfer.java)

M5-18 draft: `feature/M5-18-transfer-history`. Keep in draft until joint integration validation.
