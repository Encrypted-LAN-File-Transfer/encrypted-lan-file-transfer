package com.encryptedlan.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.encryptedlan.persistence.Database;
import com.encryptedlan.persistence.TransferHistoryListener;
import com.encryptedlan.persistence.TransferRecordRepository;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TransferHistoryIntegrationTest {

    @TempDir
    Path directory;

    private final TransferServiceImpl service = new TransferServiceImpl();
    private TransferRecordRepository repository;

    @BeforeEach
    void setUp() throws SQLException {
        Database database = new Database(directory.resolve("history.db"));
        database.initialize();
        repository = new TransferRecordRepository(database);
        service.addListener(new TransferHistoryListener(repository));
    }

    @Test
    void savesACompletedTransferOnlyWhenItEnds() throws SQLException {
        Transfer offer = offer();
        service.acceptTransfer(offer.getId(), directory);
        service.receiveChunk(offer.getId(), 0, new byte[] {42});
        assertEquals(0, repository.findAll().size());

        service.completeReceive(offer.getId());

        assertSaved(offer, TransferStatus.COMPLETED, 1);
    }

    @Test
    void savesARejectedTransfer() throws SQLException {
        Transfer offer = offer();
        service.rejectTransfer(offer.getId());
        assertSaved(offer, TransferStatus.REJECTED, 0);
    }

    @Test
    void savesACancelledTransfer() throws SQLException {
        Transfer offer = offer();
        service.acceptTransfer(offer.getId(), directory);
        service.cancelTransfer(offer.getId());
        assertSaved(offer, TransferStatus.CANCELLED, 0);
    }

    @Test
    void savesAFailedTransfer() throws SQLException {
        Transfer offer = offer();
        assertThrows(TransferException.class,
                () -> service.acceptTransfer(offer.getId(), directory.resolve("missing")));
        assertSaved(offer, TransferStatus.FAILED, 0);
    }

    private Transfer offer() {
        Transfer offer = Transfer.incoming(UUID.randomUUID(), "received.txt", 1);
        offer.moveTo(TransferStatus.AWAITING_ACCEPT);
        service.registerOffer(offer);
        return offer;
    }

    private void assertSaved(Transfer offer, TransferStatus status, long bytes) throws SQLException {
        service.close();
        var records = repository.findAll();
        assertEquals(1, records.size());
        var saved = records.get(0);
        assertEquals(offer.getId(), saved.transferId());
        assertEquals(status, saved.status());
        assertEquals(bytes, saved.bytesDone());
        assertEquals(offer.getStartedAt(), saved.startedAt());
        assertEquals(offer.getCompletedAt(), saved.completedAt());
    }
}
