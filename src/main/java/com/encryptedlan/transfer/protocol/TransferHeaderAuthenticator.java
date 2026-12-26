package com.encryptedlan.transfer.protocol;

import com.encryptedlan.crypto.CryptoException;
import com.encryptedlan.crypto.Fingerprint;
import com.encryptedlan.crypto.Identity;
import com.encryptedlan.crypto.SignatureUtil;
import com.encryptedlan.crypto.TransferReplayGuard;

import java.security.PublicKey;
import java.security.interfaces.RSAPublicKey;
import java.util.Objects;

/** Authentication of the PROPOSED offer format; no socket reads or AES context registry. */
public final class TransferHeaderAuthenticator {
    private TransferHeaderAuthenticator() { }

    public static byte[] sign(TransferHeader header, Identity sender) throws CryptoException {
        Objects.requireNonNull(header, "Header is required.");
        Objects.requireNonNull(sender, "Sender is required.");
        if (!header.senderFingerprint().equals(sender.fingerprint())) {
            throw new CryptoException("Signed-offer sender does not match the local identity.");
        }
        return TransferHeaderCodec.encode(header,
                SignatureUtil.sign(TransferHeaderCodec.signingBytes(header), sender.privateKey()));
    }

    /**
     * The public key MUST come from the application's trusted/pinned peer identity,
     * never from the same unverified offer. Share the replay guard across connections.
     * On return the caller may unwrap the key, then initialize the shared M4 service.
     * Acceptance consumes the UUID even if later unwrap/init or user acceptance fails.
     */
    public static TransferHeader verify(byte[] payload, PublicKey trustedSender,
                                        Identity localRecipient, TransferReplayGuard replayGuard)
            throws CryptoException {
        Objects.requireNonNull(trustedSender, "Trusted sender is required.");
        Objects.requireNonNull(localRecipient, "Recipient identity is required.");
        Objects.requireNonNull(replayGuard, "Shared replay guard is required.");
        if (!(trustedSender instanceof RSAPublicKey rsa) || rsa.getModulus().bitLength() != 3072) {
            throw new IllegalArgumentException("Trusted sender must use RSA-3072.");
        }
        TransferHeaderCodec.Decoded decoded = TransferHeaderCodec.decode(payload);
        TransferHeader header = decoded.header();
        if (!header.senderFingerprint().equals(Fingerprint.of(trustedSender))
                || !header.recipientFingerprint().equals(localRecipient.fingerprint())
                || !SignatureUtil.verify(TransferHeaderCodec.signingBytes(header),
                        decoded.signature(), trustedSender)) {
            throw new CryptoException("Signed-offer authentication failed.");
        }
        replayGuard.checkAndRemember(header.transferId(), header.signedAt());
        return header;
    }
}
