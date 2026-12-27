package com.encryptedlan.transfer;

import com.encryptedlan.contact.Contact;
import com.encryptedlan.crypto.ChunkMetadata;
import com.encryptedlan.crypto.CryptoException;
import com.encryptedlan.crypto.CryptoService;
import com.encryptedlan.crypto.Identity;
import com.encryptedlan.crypto.RsaOaepKeyWrapper;
import com.encryptedlan.crypto.SessionKey;
import com.encryptedlan.transfer.protocol.FinalAckAuthenticator;
import com.encryptedlan.transfer.protocol.TransferHeader;
import com.encryptedlan.transfer.protocol.TransferHeaderAuthenticator;
import java.security.NoSuchAlgorithmException;
import java.security.spec.MGF1ParameterSpec;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import javax.crypto.SecretKey;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;

/**
 * Creates the signed offer and the crypto session of an outgoing transfer, as set by the M3
 * contract proposal. Every transfer gets a new AES key and a new nonce prefix.
 */
public final class OutgoingOfferSigner {

    /** A signed offer. Closing it releases the crypto context and the ACK key. */
    record SignedOffer(UUID transferId, byte[] payload, FinalAckAuthenticator ack,
                       CryptoService crypto) implements AutoCloseable {

        byte[] encrypt(int chunkIndex, byte[] plain) throws CryptoException {
            return crypto.encryptChunk(transferId, chunkIndex, plain);
        }

        @Override
        public void close() {
            crypto.removeContext(transferId);
            ack.close();
        }
    }

    private final Identity localIdentity;
    private final CryptoService crypto;
    private final RsaOaepKeyWrapper keyWrapper = new RsaOaepKeyWrapper(new OAEPParameterSpec(
            "SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT));

    public OutgoingOfferSigner(Identity localIdentity, CryptoService crypto) {
        this.localIdentity = Objects.requireNonNull(localIdentity, "localIdentity");
        this.crypto = Objects.requireNonNull(crypto, "crypto");
    }

    SignedOffer sign(Transfer transfer, Contact recipient) throws CryptoException {
        SecretKey key;
        TransferHeader header;
        byte[] payload;
        try {
            key = new SessionKey().getKey();
            // The signed timestamp has millisecond precision.
            Instant now = Instant.ofEpochMilli(System.currentTimeMillis());
            header = new TransferHeader(transfer.getId(), transfer.getFileName(),
                    transfer.getTotalBytes(), OutgoingTransfer.CHUNK_SIZE, now,
                    localIdentity.fingerprint(), recipient.fingerprint(),
                    ChunkMetadata.generatePrefix(), keyWrapper.wrapKey(key, recipient.publicKey()));
            payload = TransferHeaderAuthenticator.sign(header, localIdentity);
        } catch (NoSuchAlgorithmException | IllegalArgumentException e) {
            throw new CryptoException("Could not create the signed offer", e);
        }

        FinalAckAuthenticator ack = FinalAckAuthenticator.forSender(header, key);
        try {
            crypto.initContext(header.transferId(), key, header.noncePrefix(),
                    header.fileSize(), header.chunkSize());
        } catch (CryptoException | RuntimeException e) {
            ack.close();
            throw e;
        }
        return new SignedOffer(header.transferId(), payload, ack, crypto);
    }
}
