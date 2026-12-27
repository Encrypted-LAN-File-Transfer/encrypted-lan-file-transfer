package com.encryptedlan.transfer.protocol;

import com.encryptedlan.crypto.*;
import com.encryptedlan.network.framing.Message;
import com.encryptedlan.network.framing.MessageCodec;
import com.encryptedlan.network.framing.MessageType;
import com.encryptedlan.transfer.IncomingTransfer;
import com.encryptedlan.transfer.Transfer;
import com.encryptedlan.transfer.TransferStatus;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.crypto.SecretKey;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.spec.MGF1ParameterSpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Local reference for the approved v1 bytes; no socket, UI or session coordinator implementation. */
class SignedTransferIntegrationTest {
    private static final Instant NOW = Instant.parse("2026-12-26T20:00:00Z");
    private static Identity sender;
    private static Identity recipient;

    @BeforeAll
    static void identities() throws Exception {
        KeyPairManager keys = new KeyPairManager();
        sender = new Identity(keys.generate());
        recipient = new Identity(keys.generate());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 10, 65538})
    void signedOfferToM4ChunksToM7PublicationAndAuthenticatedAck(int size, @TempDir Path directory)
            throws Exception {
        SecretKey key = new SessionKey().getKey(); // Fresh key for EVERY transfer.
        TransferHeader sent = header(UUID.randomUUID(), key, size, NOW);
        byte[] offer = frame(MessageType.TRANSFER_OFFER, TransferHeaderAuthenticator.sign(sent, sender));
        TransferHeader received = TransferHeaderAuthenticator.verify(offer, sender.publicKey(), recipient, guard());
        SecretKey recovered = wrapper().unwrapKey(received.wrappedKey(), recipient.privateKey());
        assertTrue(MessageDigest.isEqual(key.getEncoded(), recovered.getEncoded()));
        CryptoService sending = new CryptoServiceImpl();
        CryptoService receiving = new CryptoServiceImpl();
        UUID id = sent.transferId();
        byte[] original = new byte[size];
        for (int i = 0; i < size; i++) { original[i] = (byte) i; }
        Transfer transfer = Transfer.incoming(id, received.fileName(), received.fileSize());
        transfer.moveTo(TransferStatus.AWAITING_ACCEPT);
        Path published;
        try (FinalAckAuthenticator outgoingAck = FinalAckAuthenticator.forSender(sent, key);
             FinalAckAuthenticator incomingAck = FinalAckAuthenticator.forReceiver(received, recovered)) {
            sending.initContext(id, key, sent.noncePrefix(), sent.fileSize(), sent.chunkSize());
            receiving.initContext(id, recovered, received.noncePrefix(), received.fileSize(), received.chunkSize());
            try (IncomingTransfer incoming = new IncomingTransfer(transfer, directory)) {
                for (int index = 0; index < sent.chunkCount(); index++) {
                    int start = index * 65536;
                    byte[] encrypted = sending.encryptChunk(id, index,
                            Arrays.copyOfRange(original, start, Math.min(start + 65536, size)));
                    byte[] chunkPayload = ByteBuffer.allocate(20 + encrypted.length)
                            .putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits())
                            .putInt(index).put(encrypted).array();
                    ByteBuffer chunk = ByteBuffer.wrap(frame(MessageType.FILE_CHUNK, chunkPayload));
                    assertEquals(id, new UUID(chunk.getLong(), chunk.getLong()));
                    int receivedIndex = chunk.getInt();
                    byte[] ciphertext = new byte[chunk.remaining()];
                    chunk.get(ciphertext);
                    incoming.receiveChunk(receivedIndex, receiving.decryptChunk(id, receivedIndex, ciphertext));
                }
                published = incoming.finish(); // Only AFTER this succeeds may the ACK be created.
            }
            assertEquals(TransferStatus.COMPLETED, transfer.getStatus());
            assertArrayEquals(original, Files.readAllBytes(published));
            byte[] ack = incomingAck.createAfterPublication();
            // Simulated lost first ACK: keep the published file and resend cached bytes.
            assertArrayEquals(ack, incomingAck.createAfterPublication());
            assertTrue(Files.exists(published));
            assertTrue(outgoingAck.verify(frame(MessageType.TRANSFER_ACK, ack)));
            assertFalse(outgoingAck.verify(ack)); // No second terminal transition or publication.
            try (var files = Files.list(directory)) { assertEquals(1, files.count()); }
        } finally {
            sending.removeContext(id);
            receiving.removeContext(id);
        }
        assertThrows(CryptoException.class, () -> receiving.decryptChunk(id, 0, new byte[16]));
    }

    @Test
    void rejectsWrongPeersTamperingReplayAndExpiredOffersWithoutPoisoningGuard() throws Exception {
        SecretKey key = new SessionKey().getKey();
        TransferHeader header = header(UUID.randomUUID(), key, 10, NOW);
        assertThrows(CryptoException.class, () -> TransferHeaderAuthenticator.sign(header, recipient));
        byte[] offer = TransferHeaderAuthenticator.sign(header, sender);
        TransferReplayGuard shared = guard();
        assertThrows(CryptoException.class,
                () -> TransferHeaderAuthenticator.verify(offer, recipient.publicKey(), recipient, shared));
        assertThrows(CryptoException.class,
                () -> TransferHeaderAuthenticator.verify(offer, sender.publicKey(), sender, shared));
        // Changing metadata, wrapped key, nonce or signature must not consume an unauthenticated UUID.
        for (int offset : new int[] {20, 25, 32 + "fixture.bin".length() + 1 + 64 + 8,
                offer.length - 385, offer.length - 1}) {
            byte[] changed = offer.clone();
            changed[offset] ^= 1;
            assertThrows(CryptoException.class,
                    () -> TransferHeaderAuthenticator.verify(changed, sender.publicKey(), recipient, shared));
        }
        assertEquals(header.transferId(), TransferHeaderAuthenticator.verify(
                offer, sender.publicKey(), recipient, shared).transferId());
        assertThrows(CryptoException.class,
                () -> TransferHeaderAuthenticator.verify(offer, sender.publicKey(), recipient, shared));
        TransferHeader old = header(UUID.randomUUID(), key, 10, NOW.minusSeconds(61));
        byte[] expired = TransferHeaderAuthenticator.sign(old, sender);
        assertThrows(CryptoException.class,
                () -> TransferHeaderAuthenticator.verify(expired, sender.publicKey(), recipient, shared));
    }

    @Test
    void damagedChunkCannotBePublishedOrAcknowledgedByTheReceiveFlow(@TempDir Path directory)
            throws Exception {
        SecretKey key = new SessionKey().getKey();
        TransferHeader header = header(UUID.randomUUID(), key, 10, NOW);
        TransferHeader verified = TransferHeaderAuthenticator.verify(
                TransferHeaderAuthenticator.sign(header, sender), sender.publicKey(), recipient, guard());
        SecretKey recovered = wrapper().unwrapKey(verified.wrappedKey(), recipient.privateKey());
        CryptoService sending = new CryptoServiceImpl();
        CryptoService receiving = new CryptoServiceImpl();
        Transfer transfer = Transfer.incoming(header.transferId(), header.fileName(), 10);
        transfer.moveTo(TransferStatus.AWAITING_ACCEPT);
        try {
            sending.initContext(header.transferId(), key, header.noncePrefix(), 10, 65536);
            receiving.initContext(header.transferId(), recovered, header.noncePrefix(), 10, 65536);
            byte[] encrypted = sending.encryptChunk(header.transferId(), 0, new byte[10]);
            encrypted[0] ^= 1;
            try (IncomingTransfer incoming = new IncomingTransfer(transfer, directory)) {
                assertThrows(CryptoException.class, () -> incoming.receiveChunk(0,
                        receiving.decryptChunk(header.transferId(), 0, encrypted)));
                // On auth failure the coordinator closes M7 and does NOT reach finish()/ACK.
            }
        } finally {
            sending.removeContext(header.transferId());
            receiving.removeContext(header.transferId());
        }
        assertEquals(TransferStatus.FAILED, transfer.getStatus());
        try (var files = Files.list(directory)) { assertEquals(0, files.count()); }
    }

    private static TransferHeader header(UUID id, SecretKey key, long size, Instant time) throws Exception {
        return new TransferHeader(id, "fixture.bin", size, 65536, time,
                sender.fingerprint(), recipient.fingerprint(), ChunkMetadata.generatePrefix(),
                wrapper().wrapKey(key, recipient.publicKey()));
    }

    private static RsaOaepKeyWrapper wrapper() {
        // Approved v1 profile, never provider defaults or negotiated untrusted parameters.
        return new RsaOaepKeyWrapper(new OAEPParameterSpec(
                "SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT));
    }

    private static TransferReplayGuard guard() {
        // Test-only window/capacity; v1 accepts process-local replay protection without restart persistence.
        return new TransferReplayGuard(Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofSeconds(60), 10);
    }

    private static byte[] frame(MessageType type, byte[] payload) throws Exception {
        MessageCodec codec = new MessageCodec();
        ByteArrayOutputStream stream = new ByteArrayOutputStream();
        codec.write(new Message(type, payload), stream);
        ByteArrayInputStream input = new ByteArrayInputStream(stream.toByteArray());
        Message decoded = codec.read(input);
        assertNotNull(decoded);
        assertEquals(type, decoded.getType());
        assertNull(codec.read(input));
        return decoded.getPayload();
    }
}
