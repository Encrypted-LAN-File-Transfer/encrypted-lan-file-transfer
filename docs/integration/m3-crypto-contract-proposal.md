# M3 / M4 / M2 / M7 — approved v1 signed offer and final ACK contract

**Status: V1 BYTE FORMAT AND LIFECYCLE APPROVED; APPLICATION INTEGRATION PENDING.**
Updated 2026-12-27. The historical filename is retained so existing issue/PR links keep working.

This document records the common Crypto contract discussed in issues
[#59](https://github.com/Encrypted-LAN-File-Transfer/encrypted-lan-file-transfer/issues/59)
and [#63](https://github.com/Encrypted-LAN-File-Transfer/encrypted-lan-file-transfer/issues/63).
It supplements, and does not silently replace, `docs/protocol.md` or `docs/decisions.md`.
The implementation is in `com.encryptedlan.transfer.protocol`, merged into
`develop` with #39. The approvals are recorded here:

- [M7: header, OAEP and ACK; v1 lifecycle](https://github.com/Encrypted-LAN-File-Transfer/encrypted-lan-file-transfer/issues/63#issuecomment-8103337859).
- [M3: no resume, cleanup and replay limitations](https://github.com/Encrypted-LAN-File-Transfer/encrypted-lan-file-transfer/issues/63#issuecomment-8104296137).
- [M2: exact offer and ACK payloads](https://github.com/Encrypted-LAN-File-Transfer/encrypted-lan-file-transfer/issues/63#issuecomment-8116280113).
- [M4: formats and Crypto parameters](https://github.com/Encrypted-LAN-File-Transfer/encrypted-lan-file-transfer/issues/63#issuecomment-8122570422).

Approval of these bytes does not mean the full application is wired. On inspected
develop baseline `226a41d`, M7's receive adapter #64 and M2's production codec /
partial-frame correction #66 are merged. Outgoing adapter #65 remains separate;
application wiring is still pending. No M2/M4/M7 implementation is
changed by this documentation update.

## Scope of the v1 agreement

The shared chunk implementation is M4's `CryptoService` / `CryptoServiceImpl`,
with `ChunkMetadata` and `CryptoContext`, from #47. The duplicate M3 chunk manager
has been removed from #39. M4 confirmed that common base in #63.

Existing common chunk layout:

- `FILE_CHUNK`: UUID16 | nonnegative int32 index | ciphertext followed by GCM tag16.
- Nonce: random per-transfer prefix4 | index widened to int64, big-endian.
- AAD: UUID16 | index int64, big-endian | last byte (0 or 1).
- The last flag comes from authenticated file size and chunk size.
- M7 handles ordering, total size, publication and transfer states.

M2/M3/M4/M7 have confirmed the offer fields, chunk size 65536, OAEP profile,
timestamp units, canonical signed bytes and authenticated ACK below. The
existing golden vectors remain unchanged.

Earlier threads contain conflicting proposals: #19 discussed JSON and #37 an
unauthenticated UUID-only ACK; the newer #59/#63 discussion calls for binary
payloads and an authenticated ACK. This contract records the newer explicit
approvals rather than the older alternatives. The agreed v1 does not add a
whole-file digest: authenticated chunks are combined with M7's order, final-size
and publication checks. A future whole-file digest would require a separate
agreement on its authenticated representation. The ACK's header digest is
**not** a file hash.

## 1. Approved signed TRANSFER_OFFER v1

Keep the existing TCP framing: TYPE byte | payload length int32 BE | payload.
All numbers below are big-endian. UUID means most-significant long followed by
least-significant long, not the textual UUID. No Java object serialization.

| Payload field | Bytes | Constraint |
| --- | ---: | --- |
| transferId | 16 | UUID, new for every attempted transfer |
| fileNameLength | 4 | int32, 1..255 UTF-8 bytes |
| fileName | N | strict UTF-8, already NFC, validated with M7 SafeFileName |
| fileSize | 8 | nonnegative int64 plaintext size |
| chunkSize | 4 | int32, exactly 65536 |
| cryptoVersion | 1 | unsigned byte, exactly 1 |
| senderFingerprint | 32 | SHA-256 of sender X.509 SPKI public-key encoding |
| recipientFingerprint | 32 | SHA-256 of recipient X.509 SPKI public-key encoding |
| signedTimestamp | 8 | signed int64 Unix epoch milliseconds |
| noncePrefix | 4 | generated once with SecureRandom |
| wrappedAesKey | 384 | RSA-3072 OAEP ciphertext |
| signature | 384 | SHA256withRSA signature |

Total payload size: **877 + N bytes**, from 878 to 1132. Unsigned fields occupy
493 + N bytes. File size must need at most 2^31 chunks, so every wire index fits
the existing nonnegative Java `int` range. Empty files have zero chunks and still
require successful publication and a final ACK.

Sign exactly:

```text
ASCII("ELAN-OFFER") | 0x00 | all payload fields above except signature
```

The domain prefix is not sent separately. Its hex is `454c414e2d4f4646455200`.
The fixed field order and strict canonical name prevent multiple encodings of
the same signed metadata. Reject invalid UTF-8, non-NFC names, unknown versions,
invalid sizes, truncated fields and trailing bytes. Do not normalize incoming
signed data and then verify different bytes.

Fixed v1 algorithms: RSA-3072; `SHA256withRSA`; RSA-OAEP SHA-256 with
**MGF1-SHA256 and an empty PSpecified label**; fresh AES-256 key per transfer;
AES-GCM with 128-bit tags. Pin the OAEP parameters locally with
`OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256,
PSource.PSpecified.DEFAULT)`; do not negotiate them from an unverified message or
fall back to provider defaults. The low-level `RsaOaepKeyWrapper` still requires
explicit parameters; the header codec does not configure that primitive.

### Receiver order and ownership

1. M2 bounds the TCP frame and decodes the chosen offer payload contract.
2. `TransferHeaderAuthenticator.verify(payload, trustedSender, localRecipient,
   sharedReplayGuard)` checks canonical parsing, both fingerprints, signature,
   timestamp freshness and replay protection. `trustedSender` must come from a
   separately verified/pinned contact, not a public key supplied by this offer.
3. Unwrap `header.wrappedKey()` using the local private key and the pinned v1
   OAEP profile. Any failure ends this attempt without registering a context.
4. Call the one shared M4 `initContext(id, key, header.noncePrefix(),
   header.fileSize(), header.chunkSize())`. The key must match the offer exactly.
5. M7 separately obtains user acceptance, binds this transfer to the expected
   peer/connection and handles files. Verification does not grant user consent.
6. For every chunk, validate the transfer/connection, then call
   `decryptChunk(UUID, int, byte[])` before giving plaintext to M7.
7. Any authentication/size/order/file failure ends the receive operation and
   removes its M4 context; no final success ACK is produced.

The authenticator has no session registry and reads no sockets. M7 remains the
single owner of the reader and lifecycle. A signed offer authenticates the sender;
successful recipient key recovery and final ACK authenticate possession of the
transfer key. It does **not** implement a general authenticated TCP channel.

One shared `TransferReplayGuard` must cover all receiver connections. Its time
window and cache capacity are application configuration, not hard-coded protocol
defaults. Verification consumes an authenticated UUID before unwrap/context
creation/user acceptance: retries after failure or rejection need a **new UUID
and a new AES key**. Cache-full and clock rollback fail closed. The current cache
is process-local. V1 explicitly accepts that this cache is lost at restart;
protection across restarts is not provided. Do not advertise persistent replay
protection or silently restore an old transfer/context as a resume operation.

## 2. Approved authenticated TRANSFER_ACK v1

Send only after M7's publication method returns successfully. Do not send it
from a generic `COMPLETED` listener: that callback can run before the publication
method returns. An empty file follows the same rule.

Payload, exactly **40 bytes**:

```text
transferId UUID16 | totalChunkCount int64 BE | AES-GCM tag16
```

GCM plaintext is empty. The tag authenticates the following:

```text
nonce = noncePrefix4 | 0x8000000000000000
AAD = ASCII("ELAN-ACK") | 0x00 | cryptoVersion byte1
      | transferId UUID16 | totalChunkCount int64 BE
      | SHA-256(signed-offer signing bytes)32
```

AAD length is 66 bytes. The reserved counter is Java `Long.MIN_VALUE`, distinct
from every nonnegative chunk index widened to long. No chunk may use this
counter. The header digest binds this ACK to all offered metadata, including
both identities and the wrapped key. A fresh AES key for every transfer is
mandatory; a 4-byte random prefix alone is not a key-reuse policy.

`FinalAckAuthenticator.forReceiver(header, key)` creates one per-transfer ACK
object. M7 calls `createAfterPublication()` only after publication succeeds. That
method cannot itself prove a file was published; the coordinator enforces the
ordering. Keep the same object: retries return a defensive copy of the **cached
payload**, without another encryption. Do not recreate the object for retries.

The sender uses `FinalAckAuthenticator.forSender(sentHeader, key)` and
`verify(payload)`. It returns true once, allowing M7 to transition the sender to
COMPLETED. An identical authenticated duplicate returns false. Invalid or
conflicting ACKs throw `CryptoException` without authorizing a transition.

### Agreed v1 connection lifecycle

- One transfer per connection; **no resume or automatic retry after disconnection**.
  A new attempt uses a new UUID, a fresh AES key and a fresh nonce prefix.
- The sender uses a **one-minute inactivity limit** after acceptance, including
  the wait for the final ACK. Keep this as a constant for v1, not a new user setting.
  It is a business deadline independent of M2's 30-second socket read timeout.
- Actual transfer progress resets the inactivity deadline; merely receiving
  bytes of an incomplete frame does not. The independent timer in #65 closes
  the connection at expiration even if a read is still pending. This replaces
  the earlier estimate of up to 90 seconds based on socket timeouts alone.
- Without a valid ACK before expiry/disconnection, the sender becomes FAILED.
  An ACK already authenticated leaves it COMPLETED after a later disconnect.
- The receiver keeps a successfully published file even if ACK delivery fails.
  A duplicated completion/ACK must not open or publish another file.
- Keep the needed key/context until ACK creation and its attempted send; release
  the ACK object and M4 context when the connection closes. Do not do that early
  from a generic terminal-state listener.

The ACK helper caches its bytes so duplicate creation calls on that same object
do not encrypt again. This API behavior does not implement a reconnect/retry
protocol or require a completed-transfer cache in v1. Closing the object releases
its key reference; provider/JVM memory erasure is not guaranteed.

Sources: [M3/M4 agreement on the one-minute constant](https://github.com/Encrypted-LAN-File-Transfer/encrypted-lan-file-transfer/issues/63#issuecomment-8104742230)
and [M7's independent-timer correction](https://github.com/Encrypted-LAN-File-Transfer/encrypted-lan-file-transfer/issues/63#issuecomment-8104974269).
The socket/receiver implementation and acceptance-decision deadline remain
separate M1/M2/M7 integration concerns; no new numeric decision timeout is approved here.

### Independent ACK test vector

Public synthetic fixture only: key = 32 zero bytes; UUID =
`00112233-4455-6677-8899-aabbccddeeff`; filename `a`; size 10; chunk size 65536;
timestamp 1 millisecond; sender fingerprint = 32 bytes `11`; recipient fingerprint
= 32 bytes `22`; prefix `10203040`; wrapped-key field = 384 zero bytes.
The wrapped field is only a codec fixture, not a valid RSA ciphertext.

ACK nonce: `102030408000000000000000`.

ACK payload:

```text
00112233445566778899aabbccddeeff0000000000000001a8807e8868ebbafa34d5831eac9e460b
```

The expected tag was computed independently using Python `cryptography` AESGCM
and checked against the Java implementation in `FinalAckAuthenticatorTest`.

## 3. Verification and remaining integration

`TransferHeaderTest` checks canonical bytes, defensive copies, strict decoding,
Unicode handling and field/range boundaries. `FinalAckAuthenticatorTest` checks
the independent vector, altered bytes, wrong key/nonce/header, duplicate behavior,
roles and cleanup. `SignedTransferIntegrationTest` sends real framed messages
through M2's `MessageCodec` in memory, verifies signatures/trust/freshness/replay,
unwraps the key, uses M4's shared chunk API, publishes with M7, and checks the ACK
for empty, small and multi-chunk files. Damaged chunks never reach the writer.

The [M3 integration guide](../crypto/README.md#contrôle-commun-avec-le-vrai-codec-m2)
also records the combined M2/M3/M7 check: 96 existing tests passed. The current
M7 tests already use the real M2 codec, so no fixture adaptation was needed. The
earlier `docs/protocol.md` conflict is resolved in M2 commit `74110fa`. See that guide
for pinned snapshots, the reproducible command and the limits of the check.

These tests do not implement or validate real socket orchestration, UI consent,
reconnection, durable replay storage, certificate creation or production quotas.
`TRANSFER_ACCEPT`, `TRANSFER_REJECT`, `TRANSFER_COMPLETE` and `TRANSFER_ERROR`
still need agreed authentication/session rules; UUID-only control messages are
not cryptographic proof and must not authorize sender success or file publication.

| Team item | Next required action |
| --- | --- |
| #59 / #63 | Offer/ACK bytes and v1 lifecycle confirmed; track integration and remaining limits |
| #39 / #47 | #39 merged; retain the single shared M4 facade and original authorship |
| #60 / #61 | Both merged into develop; local receive service is available |
| #54 / #55 / #56 | Unicode, receive-termination checks and lifecycle documentation merged |
| #64 / #65 | Receive adapter #64 merged; outgoing adapter #65 and application wiring remain separate |
| #63 / #66 M1/M2 | Payload codec and partial-frame fix merged; protocol document conflict resolved |
| #57 / #58 | M7/M5/M6 finalize contact ID API and callback/thread ownership |
| #48 / #49 | #48 merged; validate automatic history registration during real application transfers |
| #42 / #45 / #50 / #51 | Network settings and UI/history integration belong to their owners |

Do not advertise the complete application as ready until these integration
decisions and their runtime checks are complete. Approval of the common byte
contract is not a claim that the full network application is ready.
