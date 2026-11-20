/**
 * Cryptographic building blocks for encrypted LAN file transfer.
 *
 * <h2>Local identity</h2>
 * {@link com.encryptedlan.crypto.KeyPairManager#generate()} creates an RSA-3072
 * key pair. {@link com.encryptedlan.crypto.Identity} checks that a supplied pair
 * matches and exposes its SHA-256 public-key fingerprint. Storage fingerprints
 * use 64 lowercase hex characters; {@code Fingerprint.formatForDisplay} renders
 * uppercase groups of four characters separated by spaces.
 *
 * <p>Public-key text/files contain Base64 X.509 SubjectPublicKeyInfo bytes.
 * Public-key files may contain blank lines and comments starting with {@code #}.
 * They never contain a private key. This public-key encoding is different from
 * the X.509 certificate required for a PKCS12 private-key entry.
 *
 * <p>{@code KeyPairManager.saveIdentity} accepts an already supplied, matching
 * X.509 certificate and writes a new passphrase-protected PKCS12 file. It does
 * not generate a certificate. The internal entry alias is {@code identity}.
 * {@code loadIdentity} accepts any alias but requires exactly one key entry,
 * containing an RSA-3072 private key and matching public-key certificate.
 * The same nonempty passphrase protects the file and private-key entry.
 * Callers supply a {@code char[]} and clear their own array when finished;
 * storage methods clear their temporary copy and never log it.
 *
 * <p>Saving refuses to overwrite an existing file. Initial permissions are POSIX
 * {@code 0600}, or a current-account-only ACL on Windows; unsupported permission
 * models cause an error. The parent directory must already exist and be under
 * the user's control. Caught write failures trigger cleanup of a newly created
 * partial file; cleanup errors are preserved as suppressed exceptions. This is
 * not crash-atomic storage: power loss can leave an incomplete file. Loading
 * never silently generates or replaces an identity on failure.
 *
 * <h2>Signatures and trust</h2>
 * {@link com.encryptedlan.crypto.SignatureUtil} uses {@code SHA256withRSA}, with
 * a fresh Java {@code Signature} instance per operation. Mismatched or malformed
 * signatures return false; key/setup errors throw {@code CryptoException}.
 * A valid signature proves consistency with a public key, not that the key
 * belongs to a trusted person. Trust must be established separately, for example
 * through verified contact fingerprints. The local storage certificate is not
 * automatically a trusted peer certificate.
 *
 * <h2>Receiving integration draft</h2>
 * {@link com.encryptedlan.crypto.IncomingChunkCrypto} is a local review proposal,
 * not the approved CryptoService. After an authenticated handshake and offer
 * replay checks, the application can register a transfer UUID, its fresh
 * AES-256 key, authenticated 4-byte nonce prefix, file size, and chunk size. It then calls
 * {@code decryptChunk(UUID, int, byte[])} and passes the returned plaintext to
 * M7 only if no exception is thrown. Bad chunks invalidate the session; the
 * caller closes/fails the file transfer and removes its crypto session.
 *
 * <p>{@link com.encryptedlan.crypto.ChunkCryptoFormat} follows M4's issue #38
 * proposal: nonce = 4-byte random per-transfer prefix + 8-byte big-endian index;
 * AAD = UUID (two big-endian longs), index (big-endian long), last flag (one
 * byte, 0 or 1), totaling 25 bytes. FILE_CHUNK still uses a nonnegative int index;
 * it is widened to long for nonce/AAD encoding. The sender generates the prefix
 * once with SecureRandom; both peers must receive the same authenticated value.
 * Its location in session establishment/signed metadata is still unresolved.
 * The receiver must never generate a replacement or silently default to zero.
 * The last flag is derived from authenticated file/chunk sizes, so it needs no
 * extra FILE_CHUNK field.
 * This draft assumes fixed-size chunks except the last, sequential delivery,
 * no retries/resume, and a unique AES key per transfer. It does not authenticate
 * offers or ACKs, exchange keys, parse network frames, or wire the application.
 * Its nonce/AAD construction and API still require M2/M4/M7 agreement.
 * M4 plans ChunkMetadata/CryptoServiceImpl; these local draft classes are a
 * compatibility prototype, not a replacement for that shared integration work.
 *
 * <h2>Integration still requiring team agreement</h2>
 * Certificate creation and startup/UI integration need M5/M6 coordination.
 * The CryptoService contract, complete OAEP parameters (including the MGF1
 * digest and label), canonical signed-header bytes, timestamps/replay policy,
 * nonce/AAD layout and final acknowledgment need M2/M4/M7 agreement. The existing
 * primitives do not establish a complete authenticated transfer protocol.
 * Never log keys, passphrases, or plaintext file contents.
 */
package com.encryptedlan.crypto;
