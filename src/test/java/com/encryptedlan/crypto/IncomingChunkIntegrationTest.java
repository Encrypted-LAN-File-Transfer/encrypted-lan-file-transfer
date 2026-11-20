package com.encryptedlan.crypto;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import javax.crypto.SecretKey;

import com.encryptedlan.transfer.IncomingTransfer;
import com.encryptedlan.transfer.Transfer;
import com.encryptedlan.transfer.TransferStatus;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** Tests the local draft boundary only; no authenticated handshake or network exchange. */
class IncomingChunkIntegrationTest {
    private static final byte[] PREFIX = {0x10, 0x20, 0x30, 0x40};
    @Test
    void deliversOnlyAuthenticatedPlaintextToM7(@TempDir Path directory) throws Exception {
        UUID id = UUID.randomUUID();
        SecretKey key = new SessionKey().getKey();
        Transfer transfer = Transfer.incoming(id, "fixture.bin", 10);
        transfer.moveTo(TransferStatus.AWAITING_ACCEPT);
        Path published;
        try (IncomingChunkCrypto crypto = new IncomingChunkCrypto(1);
             IncomingTransfer incoming = new IncomingTransfer(transfer, directory)) {
            crypto.registerSession(id, key, PREFIX, 10, 8);
            AesGcmChunkCipher cipher = new AesGcmChunkCipher();
            byte[] first = cipher.encryptChunk(key, ChunkCryptoFormat.nonce(PREFIX, 0),
                    ChunkCryptoFormat.aad(id, 0, false), new byte[] {0, 1, 2, 3, 4, 5, 6, 7});
            byte[] last = cipher.encryptChunk(key, ChunkCryptoFormat.nonce(PREFIX, 1),
                    ChunkCryptoFormat.aad(id, 1, true), new byte[] {8, 9});
            incoming.receiveChunk(0, crypto.decryptChunk(id, 0, first));
            incoming.receiveChunk(1, crypto.decryptChunk(id, 1, last));
            assertTrue(crypto.isComplete(id));
            published = incoming.finish();
            crypto.removeSession(id);
        }
        assertEquals(TransferStatus.COMPLETED, transfer.getStatus());
        assertEquals(10, transfer.getBytesDone());
        assertArrayEquals(new byte[] {0, 1, 2, 3, 4, 5, 6, 7, 8, 9}, Files.readAllBytes(published));
    }

    @Test
    void modifiedLastFlagRejectsFinalChunkAndCleansPartialFile(@TempDir Path directory)
            throws Exception {
        UUID id = UUID.randomUUID();
        SecretKey key = new SessionKey().getKey();
        Transfer transfer = Transfer.incoming(id, "fixture.bin", 10);
        transfer.moveTo(TransferStatus.AWAITING_ACCEPT);
        AesGcmChunkCipher cipher = new AesGcmChunkCipher();
        byte[] first = cipher.encryptChunk(key, ChunkCryptoFormat.nonce(PREFIX, 0),
                ChunkCryptoFormat.aad(id, 0, false), new byte[] {0, 1, 2, 3, 4, 5, 6, 7});
        // The second chunk must authenticate isLast = 1 for fileSize 10 / chunkSize 8.
        byte[] wrongAad = cipher.encryptChunk(key, ChunkCryptoFormat.nonce(PREFIX, 1),
                ChunkCryptoFormat.aad(id, 1, false), new byte[] {8, 9});
        try (IncomingChunkCrypto crypto = new IncomingChunkCrypto(1);
             IncomingTransfer incoming = new IncomingTransfer(transfer, directory)) {
            crypto.registerSession(id, key, PREFIX, 10, 8);
            incoming.receiveChunk(0, crypto.decryptChunk(id, 0, first));
            assertThrows(CryptoException.class,
                    () -> incoming.receiveChunk(1, crypto.decryptChunk(id, 1, wrongAad)));
            assertEquals(8, transfer.getBytesDone());
            assertFalse(Files.exists(directory.resolve("fixture.bin")));
        }
        assertEquals(TransferStatus.FAILED, transfer.getStatus());
        try (var files = Files.list(directory)) {
            assertEquals(0, files.count());
        }
    }
}
