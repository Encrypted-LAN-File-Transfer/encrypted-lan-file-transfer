# Network framing and transfer payload contract — M2 / M7

**Project:** Encrypted LAN File Transfer  
**Baseline:** uploaded `encrypted-lan-file-transfer-develop (4).zip`, reviewed 2026-11-20  
**Status:** **FRAMING AND M2 BINARY PAYLOAD CODEC IMPLEMENTED — signed offer and authenticated ACK remain separate M3/M4 contracts; cross-team integration approval is still required**  
**Related:** `docs/decisions.md`, `MessageCodec`, `MessageType`, `PeerConnection`

> **Status markers:** **IMPLEMENTED** = present in archive; **PROPOSED** = precise candidate for future byte-compatible implementation; **OPEN** = unresolved, must not be silently assumed. This specification distinguishes transport framing from business payload encoding.

## 1. Layering and responsibilities

```text
TCP socket (M1 NetworkService / PeerConnection)
  -> framing (M2 MessageCodec: TYPE | LENGTH | PAYLOAD)
  -> application payload codec (M2: implemented; M7 integration in progress)
  -> TransferService orchestration (M7: NOT IMPLEMENTED)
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

**IMPLEMENTED:** `Message.getType()` and `getPayload()` expose type and opaque bytes. M2 now implements the agreed ACCEPT, REJECT, FILE_CHUNK, COMPLETE and ERROR payload layouts in `TransferPayloadCodec`; see §12. The signed OFFER and authenticated final ACK remain outside this codec and belong to the M3/M4 contract.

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

## 6. Initial business-payload proposal — superseded for implemented message types by §12

This table records the initial business-payload proposal and its historical design
decisions. For `TRANSFER_ACCEPT`, `TRANSFER_REJECT`, `FILE_CHUNK`,
`TRANSFER_COMPLETE` and `TRANSFER_ERROR`, the implemented wire formats in §12
supersede the corresponding candidate rows below.


The remaining fields and formats, particularly `TRANSFER_OFFER` and
`TRANSFER_ACK`, are proposals or open decisions and must not be treated as
implemented M2 contracts. Their final wire formats belong to the relevant
M3/M4 agreements.


| Type | Fields in wire order | Minimum bytes before variable fields | Validation / outstanding issue |
|---|---|---:|---|
| `TRANSFER_OFFER` | `UUID transferId`, `utf8 fileName`, `int64 fileSize`, `int32 chunkSize` | 32 + name bytes | Verify fileName, fileSize and chunkSize; SHA-256 field **OPEN**, not included yet |
| `TRANSFER_ACCEPT` | `UUID transferId` | 16 | Exactly 16 bytes; only for existing pending offer |
| `TRANSFER_REJECT` | `UUID transferId`, `int32 reasonCode` | 20 | Code registry **OPEN** |
| `FILE_CHUNK` | `UUID transferId`, `int32 chunkIndex`, `bytes chunkData` | 20 | Rest-of-payload is chunk data; plaintext vs encrypted format **OPEN** |
| `TRANSFER_COMPLETE` | `UUID transferId` | 16 | Means sender finished sending, **not** proof of receiver success |
| `TRANSFER_ACK` | **Option A:** `UUID transferId`; **Option B:** UUID + `int32 chunkIndex` | 16 or 20 | **OPEN — one format must be selected before implementation** |
| `TRANSFER_ERROR` | `UUID transferId`, `int32 errorCode`, `utf8 message` | 24 + message bytes | Code registry, max message bytes, disclosure/privacy **OPEN** |


For a `utf8` field, a zero-byte string is permitted by the primitive encoding but **invalid for `fileName`**. UTF-8 payload length checking must happen **before allocating an attacker-controlled byte array**. Apply an explicit limit (255 bytes for fileName; separate proposed upper bound for error text, pending approval).


### 6.1 Payload sizes — PROPOSED example, no encryption assumed

With an unencrypted `FILE_CHUNK` of 64 KiB of file bytes: `16 (UUID) + 4 (chunkIndex) + 65,536 (data) = 65,556 bytes` of payload. Add 5-byte framing header to get **65,561 bytes** on TCP. This is below M2's 1 MiB payload limit. **Encrypted chunk overhead is not specified and must not be guessed as part of this format.**

### 6.2 Zero-byte files — OPEN completion policy

A zero-length file is valid in `Transfer`. It has no data chunks. Specify whether it is completed by `TRANSFER_COMPLETE` then final `TRANSFER_ACK`, with a verified empty-file digest if hashes are adopted; never require `addBytes(0)` because the method intentionally rejects nonpositive updates.

## 7. ACK and completion semantics — OPEN

Two mutually incompatible candidates were discussed:

- **A — Final ACK (recommended for simpler first version):** sender sends offered chunks then `TRANSFER_COMPLETE`; receiver validates counts, integrity and safe persistence, then replies `TRANSFER_ACK(transferId)`; sender marks completed only on authenticated confirmation according to agreed lifecycle policy.
- **B — Per-chunk ACK:** receiver acknowledges each chunk via `TRANSFER_ACK(transferId, chunkIndex)` and still needs a defined final completion signal/ACK rule.

The word “recommended” is not team approval. Define ACK behavior on reject/cancel/error, whether messages can be reordered/duplicated, timeout policy, connection loss recovery, and whether retries/resume are supported. **Do not ship a codec that accepts either format implicitly**; pin one grammar and test it.

## 8. SHA-256 and encryption integration — OPEN / SECURITY BLOCKER

`Fingerprint` currently calculates SHA-256 for **public keys**, not files. No whole-file digest or file-digest field is in the implemented protocol. If file SHA-256 is adopted, specify where the 32 digest bytes are conveyed, whether they are authenticated, and when verification occurs before final ACK. A plain attacker-controlled hash offers no strong authenticity by itself.

`AesGcmChunkCipher` offers AES-GCM chunk primitives with caller-supplied key, nonce, AAD and returns ciphertext with GCM tag. The archive does **not** define secure peer identity authentication, key exchange, session key derivation, per-chunk nonce uniqueness, AAD or replay defense. The `FILE_CHUNK` bytes must not be declared encrypted until Crypto/M2/M7 document and test the complete layout.

**Security requirement before integration:** Crypto owner must sign off on key/session establishment, unique nonces for every encryption under one key, binding at least transfer ID and chunk index to authenticated data, and handling authentication failures. Do not transmit raw secret keys or reuse a nonce under a key.

## 9. Receiving and persistence — OPEN / integration tasks

Receiver must validate remote metadata with `SafeFileName`, resolve locally within user-selected folder, avoid overwrite even with concurrent arrivals, and ensure partially received files are not treated as complete. `SafeFileName.resolveInside` chooses a candidate but **does not create it**. Final destination reservation/move must not silently replace existing files. Broken symlinks are considered occupied.

SQLite v1 `transfer_records` stores UUID as TEXT, contact FK as nullable INTEGER, `file_size`, `bytes_done`, direction and status, mandatory `started_at` TEXT and optional `completed_at` TEXT. **Implementation discrepancy:** current `Transfer.startedAt` is null until `IN_PROGRESS`, while M5 proposed it should mean creation time in `PENDING`. Change model or write policy only after joint approval; proposed datetime storage format is ISO-8601 UTC.

Current public `TransferService.sendFile(Path,String)` conflicts with numeric `Long contactId` in `Transfer`, `Contact.id` and SQLite. M5 proposes numeric ID, but **the interface has not been updated** in this archive.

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
| Offer, accept, reject, chunk, complete, error field order (§6) | M2 + M7 | Proposed |
| 64 KiB plaintext chunk target and maximum permissible file/chunk count | M2 + M7 | Proposed / open limits |
| ACK final versus per chunk; final success criterion | M2 + M7 | **Open** |
| Numeric `reasonCode` / `errorCode` registry and message length | M2 + M7 | **Open** |
| File SHA-256 inclusion and authentication | Crypto + M7 | **Open** |
| AES-GCM session establishment, nonce/AAD and ciphertext payload | Crypto + M2 + M7 | **Open (security blocker)** |
| `contactId` API type and `startedAt` semantics | M5 + M7 + UI | Proposed / existing mismatch |
| Wire compatibility/versioning and interoperability fixtures | All | **Open** |

**Approval record:** pending. No encoded M2/M7 application payload can be called wire-compatible or production-secure before the above decisions and implementation/tests are completed.

## 12. M2 payload codec — IMPLEMENTED on `feature/m2-framing-protocol`

The implementation is `com.encryptedlan.transfer.TransferPayloadCodec`, which
implements both M7 interfaces: `SendPayloadCodec` and `ReceivePayloadCodec`.
It encodes/decodes application payload bytes only; `MessageCodec` continues to
own the outer TYPE/LENGTH frame. All integer fields are big-endian.

| Message | Payload layout | Exact/maximum size |
|---|---|---:|
| `TRANSFER_ACCEPT` | UUID16 | exactly 16 bytes |
| `TRANSFER_REJECT` | UUID16 + reasonCode int32 | exactly 20 bytes; reason 1 or 2 |
| `FILE_CHUNK` | UUID16 + index int32 + encrypted bytes | 37 bytes minimum; 1 MiB maximum total payload |
| `TRANSFER_COMPLETE` | UUID16 | exactly 16 bytes |
| `TRANSFER_ERROR` | UUID16 + errorCode int32 + messageLength int32 + UTF-8 message | 24..1048 bytes; message 0..1024 UTF-8 bytes |

UUID bytes are the most-significant 64-bit value followed by the least-significant
64-bit value. `FILE_CHUNK` indices must be nonnegative. The encrypted chunk
contains ciphertext followed by its 16-byte AES-GCM tag; a nonempty plaintext
chunk therefore has at least 17 encrypted bytes. The codec caps the complete
chunk payload at the existing 1 MiB M2 frame-payload limit, including its
20-byte UUID/index prefix. The upper transfer layer still validates the actual
chunk index, expected plaintext/ciphertext size and transfer state against the
authenticated offer.

Reject reason codes: `1 = REJECT_BY_USER`, `2 = REJECT_INVALID_OFFER`.
Error codes: `1 = ERROR_CANCELLED`, `2 = ERROR_INVALID_MESSAGE`,
`3 = ERROR_DECRYPTION`, `4 = ERROR_FILE`. An empty error message is valid.

Decoder behavior is strict: exact fixed lengths, no trailing bytes, no unknown
reason/error codes, no negative chunk index, no invalid declared message length,
and no malformed UTF-8. Encoder arguments are validated and invalid arguments
raise `IllegalArgumentException`; malformed received payloads raise
`IOException`. The decoder copies encrypted chunk bytes out of the input
payload. No remote length is used for an allocation until it has been bounded.

The two interface files in this branch intentionally match the definitions
introduced in M7 PR #65. One implementation class handles the overlapping
`encodeError` and `decodeError` methods; there is no duplicate error codec.

**Not implemented by this class:** signed `TRANSFER_OFFER`, authenticated
`TRANSFER_ACK`, crypto verification, file publication, chunk ordering, and
transfer lifecycle. Those remain responsibilities of M3/M4/M7 as documented
above. The current payload codec does not make the whole transfer protocol
approved or production-ready by itself.
