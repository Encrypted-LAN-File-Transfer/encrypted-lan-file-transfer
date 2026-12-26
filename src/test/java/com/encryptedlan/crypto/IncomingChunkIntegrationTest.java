package com.encryptedlan.crypto;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.spec.MGF1ParameterSpec;
import java.util.HexFormat;
import java.util.UUID;

import javax.crypto.SecretKey;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;

import com.encryptedlan.transfer.IncomingTransfer;
import com.encryptedlan.transfer.Transfer;
import com.encryptedlan.transfer.TransferStatus;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** M3 key wrapping + the M4 public service + M7 local writer; not a network handshake. */
class IncomingChunkIntegrationTest {
    private static final byte[] PREFIX = {0x10, 0x20, 0x30, 0x40};

    @Test
    void sharedMetadataMatchesGoldenBytes() {
        UUID id = UUID.fromString("00112233-4455-6677-8899-aabbccddeeff");
        assertEquals("102030400000000001020304",
                HexFormat.of().formatHex(ChunkMetadata.buildNonce(PREFIX, 0x01020304)));
        assertEquals("00112233445566778899aabbccddeeff000000000102030401",
                HexFormat.of().formatHex(ChunkMetadata.buildAAD(id, 0x01020304, true)));
        assertEquals("00112233445566778899aabbccddeeff000000000000000000",
                HexFormat.of().formatHex(ChunkMetadata.buildAAD(id, 0, false)));
    }

    @Test
    void wrappedSessionKeyWorksWithSharedCryptoServiceAndM7(@TempDir Path directory) throws Exception {
        UUID id = UUID.randomUUID();
        KeyPair recipient = new KeyPairManager().generate();
        SecretKey senderKey = new SessionKey().getKey();
        // Explicit local test profile; the handshake profile is not approved by this test.
        RsaOaepKeyWrapper wrapper = new RsaOaepKeyWrapper(new OAEPParameterSpec(
                "SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT));
        SecretKey receiverKey = wrapper.unwrapKey(
                wrapper.wrapKey(senderKey, recipient.getPublic()), recipient.getPrivate());
        CryptoService sender = new CryptoServiceImpl();
        CryptoService receiver = new CryptoServiceImpl();
        Transfer transfer = incoming(id);
        Path published;
        try {
            sender.initContext(id, senderKey, PREFIX, 10, 8);
            receiver.initContext(id, receiverKey, PREFIX, 10, 8);
            try (IncomingTransfer incoming = new IncomingTransfer(transfer, directory)) {
                byte[] first = sender.encryptChunk(id, 0, new byte[] {0, 1, 2, 3, 4, 5, 6, 7});
                byte[] last = sender.encryptChunk(id, 1, new byte[] {8, 9});
                incoming.receiveChunk(0, receiver.decryptChunk(id, 0, first));
                incoming.receiveChunk(1, receiver.decryptChunk(id, 1, last));
                published = incoming.finish();
            }
        } finally {
            sender.removeContext(id);
            receiver.removeContext(id);
        }
        assertEquals(TransferStatus.COMPLETED, transfer.getStatus());
        assertEquals(10, transfer.getBytesDone());
        assertArrayEquals(new byte[] {0, 1, 2, 3, 4, 5, 6, 7, 8, 9}, Files.readAllBytes(published));
        assertThrows(CryptoException.class, () -> receiver.decryptChunk(id, 0, new byte[24]));
    }

    @Test
    void modifiedLastFlagNeverReachesWriterAndPartialFileIsCleaned(@TempDir Path directory)
            throws Exception {
        UUID id = UUID.randomUUID();
        SecretKey key = new SessionKey().getKey();
        CryptoService sender = new CryptoServiceImpl();
        CryptoService receiver = new CryptoServiceImpl();
        Transfer transfer = incoming(id);
        try {
            sender.initContext(id, key, PREFIX, 10, 8);
            receiver.initContext(id, key, PREFIX, 10, 8);
            byte[] first = sender.encryptChunk(id, 0, new byte[] {0, 1, 2, 3, 4, 5, 6, 7});
            // Deliberately encode the wrong last flag for the two-byte final chunk.
            byte[] wrongAad = new AesGcmChunkCipher().encryptChunk(key,
                    ChunkMetadata.buildNonce(PREFIX, 1),
                    ChunkMetadata.buildAAD(id, 1, false), new byte[] {8, 9});
            try (IncomingTransfer incoming = new IncomingTransfer(transfer, directory)) {
                incoming.receiveChunk(0, receiver.decryptChunk(id, 0, first));
                assertThrows(CryptoException.class,
                        () -> incoming.receiveChunk(1, receiver.decryptChunk(id, 1, wrongAad)));
                assertEquals(8, transfer.getBytesDone());
                assertFalse(Files.exists(directory.resolve("fixture.bin")));
            }
        } finally {
            sender.removeContext(id);
            receiver.removeContext(id);
        }
        assertEquals(TransferStatus.FAILED, transfer.getStatus());
        assertEmpty(directory);
    }

    @Test
    void m7RejectsDuplicateAuthenticatedChunkAndCleansPartialFile(@TempDir Path directory)
            throws Exception {
        UUID id = UUID.randomUUID();
        SecretKey key = new SessionKey().getKey();
        CryptoService sender = new CryptoServiceImpl();
        CryptoService receiver = new CryptoServiceImpl();
        Transfer transfer = incoming(id);
        try {
            sender.initContext(id, key, PREFIX, 10, 8);
            receiver.initContext(id, key, PREFIX, 10, 8);
            byte[] first = sender.encryptChunk(id, 0, new byte[] {0, 1, 2, 3, 4, 5, 6, 7});
            try (IncomingTransfer incoming = new IncomingTransfer(transfer, directory)) {
                incoming.receiveChunk(0, receiver.decryptChunk(id, 0, first));
                assertThrows(IOException.class,
                        () -> incoming.receiveChunk(0, receiver.decryptChunk(id, 0, first)));
                assertEquals(8, transfer.getBytesDone());
            }
        } finally {
            sender.removeContext(id);
            receiver.removeContext(id);
        }
        assertEquals(TransferStatus.FAILED, transfer.getStatus());
        assertEmpty(directory);
    }

    private static Transfer incoming(UUID id) {
        Transfer transfer = Transfer.incoming(id, "fixture.bin", 10);
        transfer.moveTo(TransferStatus.AWAITING_ACCEPT);
        return transfer;
    }

    private static void assertEmpty(Path directory) throws IOException {
        try (var files = Files.list(directory)) {
            assertEquals(0, files.count());
        }
    }
}
