package com.encryptedlan.persistence;

import com.encryptedlan.contact.Contact;
import com.encryptedlan.crypto.Fingerprint;
import com.encryptedlan.crypto.KeyPairManager;
import com.encryptedlan.transfer.Direction;
import com.encryptedlan.transfer.Transfer;
import com.encryptedlan.transfer.TransferStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.ArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

class TransferHistoryListenerTest {

    @TempDir
    Path tempDir;

    private Database database;
    private TransferRecordRepository repository;
    private TransferHistoryListener listener;

    @BeforeEach
    void setUp() throws SQLException {
        database = new Database(tempDir.resolve("history.db"));
        database.initialize();
        repository = new TransferRecordRepository(database);
        listener = new TransferHistoryListener(repository);
    }

    private Transfer transfer(Long contactId) {
        return new Transfer("report.pdf", Direction.SEND, 1024L, contactId);
    }

    private void moveTo(Transfer transfer, TransferStatus status) {
        if (status == TransferStatus.PENDING) return;
        transfer.moveTo(TransferStatus.AWAITING_ACCEPT);
        if (status == TransferStatus.AWAITING_ACCEPT) return;
        if (status == TransferStatus.REJECTED) {
            transfer.moveTo(status);
            return;
        }
        transfer.moveTo(TransferStatus.IN_PROGRESS);
        if (status == TransferStatus.IN_PROGRESS) return;
        transfer.addBytes(status == TransferStatus.COMPLETED ? 1024L : 256L);
        transfer.moveTo(status);
    }

    @ParameterizedTest
    @EnumSource(value = TransferStatus.class,
            names = {"COMPLETED", "REJECTED", "FAILED", "CANCELLED"})
    void shouldPersistTerminalStatus(TransferStatus status) throws SQLException {
        Transfer transfer = transfer(null);
        moveTo(transfer, status);
        listener.onStatusChanged(transfer);

        List<TransferRecord> records = repository.findAll();
        assertEquals(1, records.size());
        TransferRecord record = records.get(0);
        assertAll(
                () -> assertNotNull(record.id()),
                () -> assertEquals(transfer.getId(), record.transferId()),
                () -> assertNull(record.contactId()),
                () -> assertEquals(transfer.getFileName(), record.fileName()),
                () -> assertEquals(transfer.getTotalBytes(), record.fileSize()),
                () -> assertEquals(transfer.getBytesDone(), record.bytesDone()),
                () -> assertEquals(transfer.getDirection(), record.direction()),
                () -> assertEquals(status, record.status()),
                () -> assertEquals(transfer.getStartedAt(), record.startedAt()),
                () -> assertEquals(transfer.getCompletedAt(), record.completedAt())
        );
    }

    @ParameterizedTest
    @EnumSource(value = TransferStatus.class,
            names = {"PENDING", "AWAITING_ACCEPT", "IN_PROGRESS"})
    void shouldIgnoreNonTerminalStatus(TransferStatus status) throws SQLException {
        Transfer transfer = transfer(null);
        moveTo(transfer, status);
        listener.onStatusChanged(transfer);
        assertTrue(repository.findAll().isEmpty());
    }

    @Test
    void shouldIgnoreRepeatedTerminalNotification() throws SQLException {
        Transfer transfer = transfer(null);
        moveTo(transfer, TransferStatus.COMPLETED);
        listener.onStatusChanged(transfer);
        listener.onStatusChanged(transfer);
        assertEquals(1, repository.findAll().size());
    }

    @Test
    void shouldPersistDistinctTransfers() throws SQLException {
        for (int i = 0; i < 2; i++) {
            Transfer transfer = transfer(null);
            moveTo(transfer, TransferStatus.COMPLETED);
            listener.onStatusChanged(transfer);
        }
        assertEquals(2, repository.findAll().size());
    }

    @Test
    void shouldPreserveHistoryWhenContactDeletedBeforeCompletion() throws Exception {
        var publicKey = new KeyPairManager().generate().getPublic();
        ContactRepository contacts = new ContactRepository(database);
        Contact contact = contacts.save(new Contact(0, "Alice", publicKey,
                Fingerprint.of(publicKey), "192.168.1.10", 5050));

        Transfer transfer = transfer(contact.id());
        moveTo(transfer, TransferStatus.IN_PROGRESS);
        assertTrue(contacts.deleteById(contact.id()));
        transfer.addBytes(1024L);
        transfer.moveTo(TransferStatus.COMPLETED);
        listener.onStatusChanged(transfer);

        List<TransferRecord> records = repository.findAll();
        assertEquals(1, records.size());
        assertNull(records.get(0).contactId());
        assertEquals(transfer.getId(), records.get(0).transferId());
    }

    @Test
    void shouldIgnoreProgressAndErrorCallbacks() throws SQLException {
        Transfer transfer = transfer(null);
        moveTo(transfer, TransferStatus.FAILED);
        listener.onProgress(transfer);
        listener.onError(transfer, "Test error");
        assertTrue(repository.findAll().isEmpty());
    }

    @Test
    void shouldLogSqlFailureWithoutPropagatingIt() throws SQLException {
        try (var connection = database.getConnection();
             var statement = connection.createStatement()) {
            statement.execute("DROP TABLE transfer_records");
        }

        Logger logger = Logger.getLogger(TransferHistoryListener.class.getName());
        List<LogRecord> logs = new ArrayList<>();
        Handler handler = new Handler() {
            @Override public void publish(LogRecord record) { logs.add(record); }
            @Override public void flush() {}
            @Override public void close() {}
        };
        Level previousLevel = logger.getLevel();
        logger.setLevel(Level.ALL);
        handler.setLevel(Level.ALL);
        logger.addHandler(handler);
        try {
            Transfer transfer = transfer(null);
            moveTo(transfer, TransferStatus.FAILED);
            assertDoesNotThrow(() -> listener.onStatusChanged(transfer));
            assertTrue(logs.stream().anyMatch(record ->
                    record.getLevel() == Level.WARNING
                            && record.getThrown() instanceof SQLException));
        } finally {
            logger.removeHandler(handler);
            logger.setLevel(previousLevel);
        }
    }
}


