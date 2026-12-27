# Network framing and transfer payload contract — M2 / M7

**Project:** Encrypted LAN File Transfer  
**Baseline:** uploaded `encrypted-lan-file-transfer-develop (4).zip`, reviewed 2026-11-20  
**Status:** **DRAFT — framing is implemented; application payload layouts are proposed and require joint M2/M7/Crypto approval**  
**Related:** `docs/decisions.md`, `MessageCodec`, `MessageType`, `PeerConnection`

> **Status markers:** **IMPLEMENTED** = present in archive; **PROPOSED** = precise candidate for future byte-compatible implementation; **OPEN** = unresolved, must not be silently assumed. This specification distinguishes transport framing from business payload encoding.

## 1. Layering and responsibilities

```text
TCP socket (M1 NetworkService / PeerConnection)
  -> framing (M2 MessageCodec: TYPE | LENGTH | PAYLOAD)
  -> application payload codec (M2/M7: NOT IMPLEMENTED)
  -> TransferService orchestration (M7: local reception in TransferServiceImpl, network in #64 and #65)
  -> Crypto/session + safe file receiver + persistence (integration pending)
```

M2 transport handles opaque payload bytes and never infers `transferId`, file names, chunks, encryption or transfer states. M7 must not replace M2's framing when implementing the business codec.

## 2. Frame encoding — IMPLEMENTED

| Field | Width | Encoding |
|---|---:|---|
| `TYPE` | 1 byte | Unsigned numeric type code |
| `LENGTH` | 4 bytes | Signed 32-bit big-endian integer, payload byte count |
| `PAYLOAD` | N bytes | Opaque bytes, **0 <= N <= 1,048,576** |

Frame size = `5 + LENGTH` bytes (max 1,048,581). `DataOutputStream.writeInt` and `DataInputStream.readInt` provide the big-endian length field. A received negative length or length larger than 1 MiB is rejected with `IOException`.

| Code | `MessageType` constant | Implemented |
|---:|---|---|
| 1 | `TRANSFER_OFFER` | yes |
| 2 | `TRANSFER_ACCEPT` | yes |
| 3 | `TRANSFER_REJECT` | yes |
| 4 | `FILE_CHUNK` | yes |
| 5 | `TRANSFER_COMPLETE` | yes |
| 6 | `TRANSFER_ACK` | yes |
| 7 | `TRANSFER_ERROR` | yes |

Numeric codes are explicit enum values, not ordinals. Existing assignments must not change without a protocol versioning/compatibility decision.

### 2.1 Decode/EOF/error behavior — IMPLEMENTED

1. Read TYPE (if EOF *before TYPE*, return `null`).
2. Reject unknown TYPE with `IOException`.
3. Read four-byte LENGTH (incomplete header raises `EOFException`/`IOException`).
4. Reject invalid LENGTH; read exactly LENGTH bytes with `readFully` (truncation raises `EOFException`).
5. Create a `Message` with defensive payload copying. `MessageCodec.write()` flushes but does not close caller streams.

`PeerConnection.receive()` returns a message, returns `null` on clean EOF and closes the connection, or throws `NetworkException` with the I/O cause. A socket read timeout triggers `NetworkException`, but does not automatically imply peer disconnection in current `PeerConnection` logic. Concurrent send is synchronized with a dedicated lock; only one receiver per peer connection at a time. `NetworkServiceImp` currently enforces 10 peer connections across inbound/outbound, 5 s outbound connect timeout and 30 s outbound read timeout.

### 2.2 Framing examples — IMPLEMENTED encoding

`TRANSFER_ACCEPT`, **opaque three-byte example payload** `0A 14 1E` (illustrative only, **not** a valid UUID-bearing business ACCEPT under §8):

```hex
02 00 00 00 03 0A 14 1E
```

`TRANSFER_OFFER`, empty framing payload (valid at M2 framing layer, **invalid** under the proposed business contract):

```hex
01 00 00 00 00
```

`FILE_CHUNK`, opaque four-byte example payload `ABCD` (illustrative only, **not** a valid business chunk under §8):

```hex
04 00 00 00 04 41 42 43 44
```

## 3. Why a separate business-payload contract is required

**IMPLEMENTED:** `Message.getType()` and `getPayload()` expose type and opaque bytes. **NOT IMPLEMENTED:** any class serializing offer/accept/reject/chunk/complete/ack/error metadata. Framing examples cannot be consumed as transfer messages without the agreed business structure and validation.

## 4. Common primitive encodings — PROPOSED

All fields are in the exact listed order, with **no padding, trailing optional fields, platform-dependent encoding or implicit Java object serialization**.

| Type | Size | Proposed wire representation |
|---|---:|---|
| `UUID` | 16 | `writeLong(uuid.getMostSignificantBits()); writeLong(uuid.getLeastSignificantBits())`, each big-endian |
| `int32` | 4 | `writeInt` / `readInt`, big-endian signed |
| `int64` | 8 | `writeLong` / `readLong`, big-endian signed |
| `utf8` | 4 + L | `writeInt(L)` followed by exactly L **standard UTF-8 bytes**, `L >= 0` |
| `bytes` (remainder) | remaining | Exact remaining message bytes; no implicit length prefix unless specified |

**Do not use `writeUTF()`/`readUTF()`**: they use modified UTF-8 and a 2-byte unsigned length, not standard UTF-8 with 4-byte length. Decode UTF-8 with a strict decoder rejecting malformed/unmappable sequences; avoid replacement characters. Reject unexpected trailing bytes and invalid size ranges. UUIDs are parsed as two longs, not UUID strings. All byte size constraints apply to encoded bytes, not Unicode character counts.

## 5. Transfer metadata and safety invariants — PROPOSED

- `transferId`: per-transfer UUID generated by sender and reused unchanged by receiver (`Transfer.incoming` already supports this).
- `fileName`: the base name only, NFC-normalized, **1..255 UTF-8 bytes**, satisfying `SafeFileName.validate()`; never a remote path; no separators, controls, bidi control characters or reserved device names.
- `fileSize`: nonnegative signed `int64`, maximum `Long.MAX_VALUE` in model; storage availability/policy limits separately defined.
- `chunkSize`: positive signed `int32`; first-version default/proposal = **65,536 plaintext bytes (64 KiB)**, not a frame limit.
- `chunkIndex`: nonnegative signed `int32`, zero-based. **OPEN:** For very large files, int indices impose a maximum possible number of chunks; define an explicit `fileSize/chunkSize` bound or use int64 before approval.
- `chunkData`: exact bytes in this message; size and sequencing must be validated against offered chunk size, file size and the chosen encryption format.
- File progress counts **plaintext file bytes**, not ciphertext tags, headers or resends (**PROPOSED**, not currently enforced in `Transfer`).

## 6. Business payloads — AGREED, CODECS NOT IMPLEMENTED

M2 and M7 agreed on these fields in #63. The payload codecs are not implemented yet.

| Type | Fields in wire order | Minimum bytes before variable fields | Validation / outstanding issue |
|---|---|---:|---|
| `TRANSFER_OFFER` | `UUID transferId`, `utf8 fileName`, `int64 fileSize`, `int32 chunkSize`, then the signed fields of the #39 contract | 877 + name bytes | Verify fileName, fileSize and chunkSize (65,536). Signed format agreed in #63. No whole-file SHA-256 in v1. |
| `TRANSFER_ACCEPT` | `UUID transferId` | 16 | Exactly 16 bytes; only for existing pending offer |
| `TRANSFER_REJECT` | `UUID transferId`, `int32 reasonCode` | 20 | Agreed in #63: 1 refused by the user, 2 invalid offer |
| `FILE_CHUNK` | `UUID transferId`, `int32 chunkIndex`, remaining bytes of encrypted chunk | 20 | M2/M7 agreed on this envelope in #37, including a zero-based index and the 1 MiB limit for the whole payload. The encrypted chunk is the ciphertext followed by the 16-byte GCM tag (#39). |
| `TRANSFER_COMPLETE` | `UUID transferId` | 16 | Means sender finished sending, **not** proof of receiver success |
| `TRANSFER_ACK` | `UUID transferId`, `int64 totalChunkCount`, 16-byte GCM tag | 40 | Exactly 40 bytes, sent once after publication. Agreed in #63 with the #39 contract. |
| `TRANSFER_ERROR` | `UUID transferId`, `int32 errorCode`, `utf8 message` | 24 + message bytes | Agreed in #63: 1 cancelled, 2 invalid message, 3 decryption failure, 4 file error. The message has 0 to 1,024 UTF-8 bytes. |

For a `utf8` field, a zero-byte string is permitted by the primitive encoding but **invalid for `fileName`**. UTF-8 payload length checking must happen **before allocating an attacker-controlled byte array**. Apply an explicit limit (255 bytes for fileName; separate proposed upper bound for error text, pending approval).

### 6.1 Payload sizes — PROPOSED example, no encryption assumed

With an unencrypted `FILE_CHUNK` of 64 KiB of file bytes: `16 (UUID) + 4 (chunkIndex) + 65,536 (data) = 65,556 bytes` of payload. Add 5-byte framing header to get **65,561 bytes** on TCP. This is below M2's 1 MiB payload limit. **Encrypted chunk overhead is not specified and must not be guessed as part of this format.**

### 6.2 Zero-byte files — OPEN completion policy

A zero-length file is valid in `Transfer`. It has no data chunks. Specify whether it is completed by `TRANSFER_COMPLETE` then final `TRANSFER_ACK`, with a verified empty-file digest if hashes are adopted; never require `addBytes(0)` because the method intentionally rejects nonpositive updates.

## 7. ACK and completion semantics — AGREED for v1

M2 and M7 agreed in #37 to send a single ACK after the receiver has validated and published the file. In #63 the team agreed on the authenticated 40-byte ACK of #39. The sender enters `COMPLETED` only after it has verified this ACK. If the connection closes first, or after 1 minute without progress, the sender enters `FAILED` and the receiver keeps the published file. There is no resume in v1: a new attempt uses a new UUID and a new AES key.

## 8. SHA-256 and encryption integration — OPEN / SECURITY BLOCKER

`Fingerprint` currently calculates SHA-256 for **public keys**, not files. No whole-file digest or file-digest field is in the implemented protocol. If file SHA-256 is adopted, specify where the 32 digest bytes are conveyed, whether they are authenticated, and when verification occurs before final ACK. A plain attacker-controlled hash offers no strong authenticity by itself.

`AesGcmChunkCipher` offers AES-GCM chunk primitives with caller-supplied key, nonce, AAD and returns ciphertext with GCM tag. The archive does **not** define secure peer identity authentication, key exchange, session key derivation, per-chunk nonce uniqueness, AAD or replay defense. The `FILE_CHUNK` bytes must not be declared encrypted until Crypto/M2/M7 document and test the complete layout.

**Security requirement before integration:** Crypto owner must sign off on key/session establishment, unique nonces for every encryption under one key, binding at least transfer ID and chunk index to authenticated data, and handling authentication failures. Do not transmit raw secret keys or reuse a nonce under a key.

## 9. Receiving and persistence — OPEN / integration tasks

The local receiver uses `SafeFileName` and stages content in the selected destination. Since #53 the writer claims the first available validated candidate by creating its hard link, including when another receive claims a name concurrently. Existing entries, including dangling symlinks, keep their names. The destination must support hard links. The authenticated network path into the local receiver remains open.

SQLite v1 `transfer_records` stores UUID as TEXT, contact FK as nullable INTEGER, `file_size`, `bytes_done`, direction and status, mandatory `started_at` TEXT and optional `completed_at` TEXT. As implemented in #46 for #43, `Transfer.startedAt` is initialized at creation in `PENDING` and is immutable. `completedAt` is set on entry to a terminal state. The repository writes both timestamps as ISO-8601 UTC strings.

`Transfer` and `TransferRecord` represent the optional numeric contact ID as `Long`, `Contact.id()` returns a primitive `long`, and SQLite stores a nullable INTEGER foreign key for a transfer record. The public method remains `TransferService.sendFile(Path, String)`. Its proposed numeric parameter and unknown-contact behavior await D-01.

## 10. Parser and state-machine obligations — PROPOSED tests

For each message type, test exact byte encoding, decoding, rejected truncation, oversized and negative declared lengths, unknown type, unknown UUID, malformed UTF-8, invalid code, trailing bytes, forbidden filename, oversized chunk, negative indices and lengths, duplicate/late messages, status transition guards and concurrent handling. A bad business payload should cause a defined transfer/protocol error, not a raw memory allocation or file write.

- Never trust remote `fileSize`, filename, `chunkIndex`, `reasonCode`, `errorCode`, digest or arbitrary message text.
- Validate before state changes, file creation, and allocations.
- Separate transport `IOException` / `NetworkException` from `TransferException` / Crypto failure; error mapping to the wire still needs approval.
- Ensure two-peer golden-byte fixtures and Java 21 test suite pass on Windows and Ubuntu CI.

## 11. Team decisions to sign off before implementation

| Decision | Owner(s) | Status |
|---|---|---|
| Fixed 16-byte UUID and big-endian numeric business fields | M2 + M7 | Proposed |
| Standard UTF-8 int32 length + bytes, strict decoder | M2 + M7 | Proposed |
| Offer, accept, reject, chunk, complete, error field order (§6) | M2 + M7 | Agreed in #63 |
| 64 KiB plaintext chunk target and maximum permissible file/chunk count | M2 + M7 | Proposed / open limits |
| Final ACK after publication | M2 + M7 + Crypto | Timing agreed in #37, authenticated 40-byte format agreed in #63. |
| Numeric `reasonCode` / `errorCode` registry and message length | M2 + M7 | Agreed in #63 |
| File SHA-256 inclusion and authentication | Crypto + M7 | Not included in v1 (#63) |
| AES-GCM session establishment, nonce/AAD and ciphertext payload | Crypto + M2 + M7 | Agreed in #63, implementation in review in #39 |
| `contactId` API type and `startedAt` semantics | M5 + M7 + UI | Proposed / existing mismatch |
| Wire compatibility/versioning and interoperability fixtures | All | **Open** |

**Approval record:** pending. No encoded M2/M7 application payload can be called wire-compatible or production-secure before the above decisions and implementation/tests are completed.
