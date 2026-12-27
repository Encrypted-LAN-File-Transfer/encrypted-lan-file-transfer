package com.encryptedlan.transfer;

import com.encryptedlan.contact.Contact;
import com.encryptedlan.contact.ContactService;
import com.encryptedlan.crypto.CryptoException;
import com.encryptedlan.crypto.CryptoService;
import com.encryptedlan.crypto.Identity;
import com.encryptedlan.crypto.RsaOaepKeyWrapper;
import com.encryptedlan.crypto.TransferReplayGuard;
import com.encryptedlan.transfer.protocol.FinalAckAuthenticator;
import com.encryptedlan.transfer.protocol.TransferHeader;
import com.encryptedlan.transfer.protocol.TransferHeaderAuthenticator;
import com.encryptedlan.transfer.protocol.TransferHeaderCodec;
import java.security.spec.MGF1ParameterSpec;
import java.util.Objects;
import java.util.UUID;
import javax.crypto.SecretKey;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;

/**
 * Turns a signed offer into a ready crypto session, in the order set by the M3 contract
 * proposal: known contact, signature and replay checks, key unwrapping, then the M4 context.
 *
 * <p>Use one instance for all connections, because the replay guard must be shared.</p>
 */
public final class IncomingOfferVerifier {

    /** A verified offer. Closing it releases the crypto context and the ACK key. */
    record VerifiedOffer(TransferHeader header, long contactId, FinalAckAuthenticator ack,
                         CryptoService crypto) implements AutoCloseable {

        byte[] decrypt(int chunkIndex, byte[] encrypted) throws CryptoException {
            return crypto.decryptChunk(header.transferId(), chunkIndex, encrypted);
        }

        @Override
        public void close() {
            crypto.removeContext(header.transferId());
            ack.close();
        }
    }

    private final ContactService contacts;
    private final Identity localIdentity;
    private final TransferReplayGuard replayGuard;
    private final CryptoService crypto;
    private final RsaOaepKeyWrapper keyWrapper = new RsaOaepKeyWrapper(new OAEPParameterSpec(
            "SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT));

    public IncomingOfferVerifier(ContactService contacts, Identity localIdentity,
                                 TransferReplayGuard replayGuard, CryptoService crypto) {
        this.contacts = Objects.requireNonNull(contacts, "contacts");
        this.localIdentity = Objects.requireNonNull(localIdentity, "localIdentity");
        this.replayGuard = Objects.requireNonNull(replayGuard, "replayGuard");
        this.crypto = Objects.requireNonNull(crypto, "crypto");
    }

    /** Returns the transfer ID of a well-formed offer. The offer is not verified yet. */
    static UUID readTransferId(byte[] payload) throws CryptoException {
        return TransferHeaderCodec.decode(payload).header().transferId();
    }

    VerifiedOffer verify(byte[] payload) throws CryptoException {
        String claimedSender = TransferHeaderCodec.decode(payload).header().senderFingerprint();
        Contact contact = contacts.findByFingerprint(claimedSender)
                .orElseThrow(() -> new CryptoException("The sender is not a known contact"));

        TransferHeader header;
        SecretKey key;
        try {
            header = TransferHeaderAuthenticator.verify(
                    payload, contact.publicKey(), localIdentity, replayGuard);
            key = keyWrapper.unwrapKey(header.wrappedKey(), localIdentity.privateKey());
        } catch (IllegalArgumentException unsupportedKey) {
            throw new CryptoException("The contact or local key is not supported", unsupportedKey);
        }

        FinalAckAuthenticator ack = FinalAckAuthenticator.forReceiver(header, key);
        try {
            crypto.initContext(header.transferId(), key, header.noncePrefix(),
                    header.fileSize(), header.chunkSize());
        } catch (CryptoException | RuntimeException e) {
            ack.close();
            throw e;
        }
        return new VerifiedOffer(header, contact.id(), ack, crypto);
    }
}
