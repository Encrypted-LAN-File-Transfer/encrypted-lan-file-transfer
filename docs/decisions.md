
# Architecture Decisions — Transfer Module

**Project:** Encrypted LAN File Transfer
**Jira:** ELAN-6
**Owner:** M7
**Status:** Proposed — Pending Team Approval

## 1. Purpose

The transfer module coordinates file transfers between the
UI, Network, Crypto, and Contacts modules.

It does not implement encryption or TCP communication directly.

## 2. Transfer Model

- Transfer: represents a file transfer.
- Direction: SEND or RECEIVE.
- TransferStatus: defines the transfer lifecycle.

Lifecycle:

PENDING -> AWAITING_ACCEPT -> IN_PROGRESS -> COMPLETED

Alternative terminal states:
REJECTED, FAILED, CANCELLED.

All state changes must respect TransferStatus.canMoveTo().

## 3. TransferService Contract

TransferService defines the following operations:

- sendFile(Path file, String contactId)
- acceptTransfer(UUID transferId, Path destination)
- rejectTransfer(UUID transferId)
- cancelTransfer(UUID transferId)
- addListener(TransferListener listener)
- removeListener(TransferListener listener)

The implementation will be developed in a later step.

## 4. TransferListener Contract

The listener provides three notifications:

- onStatusChanged(Transfer transfer)
- onProgress(Transfer transfer)
- onError(Transfer transfer, String message)

The JavaFX module must update graphical components
on the JavaFX Application Thread.

## 5. Error Handling

TransferException extends RuntimeException.

It supports:
- An error message.
- An error message with an underlying cause.

The precise exception policy requires team approval.

## 6. Module Dependencies

- UI calls TransferService.
- TransferService coordinates Network and Crypto.
- Contacts provides destination information.
- TransferListener notifies UI about events.

Concrete integration contracts remain to be approved.

## 7. Testing

Validation command:

mvn -B clean verify

Current result:
18 tests passed, 0 failures, 0 errors.

## 8. Pending Team Decisions

- Confirm TransferService method signatures.
- Define exception and error handling rules.
- Confirm Network and Crypto interfaces.
- Confirm contact identification format.
- Approve thread and callback policies.
- Review and approve this document.

## 9. Approval

Status: Pending team review.

ELAN-6 can be completed after contracts are approved
and merged into develop.
