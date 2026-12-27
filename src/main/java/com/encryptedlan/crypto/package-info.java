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
 * <p>{@code KeyPairManager.createIdentity} is the explicit first-launch operation:
 * it generates RSA-3072, creates a self-signed non-CA X.509 storage certificate,
 * saves a new protected PKCS12 file and returns the identity. It never replaces
 * an existing file or runs automatically after a load failure. The certificate
 * does not establish peer trust. Creation and loading belong on a background thread.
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
 * <h2>AES session-key protection</h2>
 * {@link com.encryptedlan.crypto.RsaOaepKeyWrapper} wraps AES-256 keys for an
 * RSA-3072 recipient using OAEP with SHA-256. Its constructor requires explicit
 * OAEPParameterSpec settings, including the MGF1 digest and label, which must
 * be pinned by the application. The approved v1 profile uses MGF1-SHA256 and an
 * empty PSpecified label, as recorded in issue #63 and the integration contract.
 * The primitive never tries alternative profiles after a failure.
 *
 * <p>Each call creates a new Cipher and uses the Java wrap/unwrap APIs. Invalid
 * ciphertext, wrong recipients/profiles, or recovered keys that are not AES-256
 * cause CryptoException. Invalid local key types/sizes are configuration errors
 * reported as IllegalArgumentException. Wrapping protects the key for its
 * recipient; it does not authenticate the sender. Signed-header verification
 * and contact trust checks must be integrated separately.
 *
 * <h2>Shared chunk API and local integration</h2>
 * M4's {@link com.encryptedlan.crypto.CryptoService} and
 * {@link com.encryptedlan.crypto.CryptoServiceImpl} provide the common chunk API.
 * After signature/recipient/trust/replay checks and unwrapping a fresh AES-256
 * key, the coordinator calls {@code initContext(UUID, SecretKey, byte[], long, int)}
 * with the same authenticated prefix and plaintext sizes at both peers. It calls
 * {@code decryptChunk(UUID, int, byte[])} before passing plaintext to M7.
 * Ciphertext includes the 16-byte GCM tag. M7 checks order, byte counts and file
 * publication. A CryptoException must cause the coordinator to fail/close the
 * M7 receive operation and call {@code removeContext(UUID)}; the cipher service
 * does not perform the transfer's state transition or automatically remove a
 * context after a bad chunk. The coordinator must also enforce resource quotas.
 *
 * <p>{@link com.encryptedlan.crypto.ChunkMetadata} uses the #38 layout:
 * nonce = 4-byte random per-transfer prefix + 8-byte big-endian index;
 * AAD = UUID (two big-endian longs), index (big-endian long), last flag (one
 * byte, 0 or 1), totaling 25 bytes. FILE_CHUNK still uses a nonnegative int index;
 * it is widened to long for nonce/AAD encoding. The sender generates the prefix
 * once with SecureRandom; both peers must receive the same authenticated value.
 * The approved v1 signed offer carries it in authenticated metadata (see
 * docs/integration/m3-crypto-contract-proposal.md for the agreement and byte layout).
 * The receiver must never generate a replacement or silently default to zero.
 * The last flag is derived from authenticated file/chunk sizes, so it needs no
 * extra FILE_CHUNK field.
 * A unique AES key is required for every transfer. The service rejects repeated
 * encryption of an index within a context. Context removal permits no assumption
 * that key bytes have been wiped from provider/JVM copies. Receiving contexts
 * must not be released by a generic terminal-state listener before an
 * authenticated final ACK is produced and its send is attempted. V1 has no resume
 * after disconnection; the coordinator releases contexts when the connection
 * closes and keeps a file that was already published even if its ACK is lost.
 * {@link com.encryptedlan.crypto.StubCryptoService} is for
 * tests only and provides no authentication or confidentiality.
 *
 * <p>The local integration tests exercise M3 RSA wrapping, M4 encryption and
 * decryption, and M7 file publication/cleanup. Additional reference classes in
 * {@code com.encryptedlan.transfer.protocol} implement the approved v1 signed-header
 * codec/authenticator and final ACK authenticator. Their tests use framed
 * in-memory messages, pinned peer keys, replay checks, the shared M4 facade and
 * M7 publication. M7's adapters from PRs #64/#65 and M2's payload codec from #66
 * are merged into develop and use these primitives with real connections.
 * Application wiring still needs validation; primitive tests alone do not
 * validate that wiring.
 *
 * <h2>Request timestamp and replay protection</h2>
 * {@link com.encryptedlan.crypto.TransferReplayGuard} checks an already verified
 * signed request's UUID and timestamp against an application-supplied time
 * window and bounded cache. Keep one shared guard per receiver, call it after
 * signature/recipient/trust checks and before accepting the request or creating
 * its AES session. Live IDs are never evicted to admit new requests. Future-dated
 * requests remain cached through timestamp + allowed skew; clock rollback fails
 * closed until time catches up. The cache is in memory and does not survive an
 * application restart. This process-local limitation is explicitly accepted for
 * v1. Time-window/capacity values remain application configuration, not defaults
 * chosen by the primitive. Any future persistent replay policy requires a
 * separate agreement.
 *
 * <h2>Application integration and remaining limits</h2>
 * Startup/UI integration of createIdentity/loadIdentity needs M5/M6 coordination.
 * M2/M3/M4/M7 have approved the byte contract, OAEP profile, nonce/AAD layout and
 * final ACK. V1 uses a one-minute inactivity deadline after acceptance, including
 * the ACK wait, independent of the socket timeout; incoming bytes alone do not
 * reset it. There is no automatic resume and no extra whole-file digest in v1.
 * Production payload codecs, partial-frame handling, peer/connection binding,
 * other control-message rules and resource quotas still need runtime integration.
 * The existing primitives alone do not establish a complete authenticated channel.
 * Never log keys, passphrases, or plaintext file contents.
 */
package com.encryptedlan.crypto;
