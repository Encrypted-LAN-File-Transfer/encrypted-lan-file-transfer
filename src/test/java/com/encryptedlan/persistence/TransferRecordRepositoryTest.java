package com.encryptedlan.persistence;

import com.encryptedlan.contact.Contact;
import com.encryptedlan.crypto.Fingerprint;
import com.encryptedlan.crypto.KeyPairManager;
import com.encryptedlan.transfer.Direction;
import com.encryptedlan.transfer.TransferStatus;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.nio.file.Path;
import java.security.PublicKey;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class TransferRecordRepositoryTest {

    @TempDir
    Path tempDir;

    private Path databasePath;
    private Database database;
    private TransferRecordRepository repository;

    private static final Instant STARTED_AT =
            Instant.parse("2026-11-26T09:00:00Z");

    private static final Instant COMPLETED_AT =
            Instant.parse("2026-11-26T09:05:00Z");

    @BeforeEach
    void setUp() throws SQLException {
        databasePath = tempDir.resolve("transfers.db");

        database = new Database(databasePath);
        database.initialize();

        repository = new TransferRecordRepository(database);
    }

    // --------------------------------------------------
    // Test fixtures
    // --------------------------------------------------

    private TransferRecord createRecord() {
        return new TransferRecord(
                null,
                UUID.randomUUID(),
                null,
                "report.pdf",
                1024L,
                1024L,
                Direction.SEND,
                TransferStatus.COMPLETED,
                STARTED_AT,
                COMPLETED_AT
        );
    }

    private TransferRecord createRecordAt(Instant startedAt) {
        return new TransferRecord(
                null,
                UUID.randomUUID(),
                null,
                "report.pdf",
                1024L,
                1024L,
                Direction.SEND,
                TransferStatus.COMPLETED,
                startedAt,
                startedAt.plusSeconds(60)
        );
    }

    private Contact createAndSaveContact() throws Exception {
        PublicKey publicKey = new KeyPairManager()
                .generate()
                .getPublic();

        Contact contact = new Contact(
                0,
                "Alice",
                publicKey,
                Fingerprint.of(publicKey),
                "192.168.1.10",
                5050
        );

        ContactRepository contactRepository =
                new ContactRepository(database);

        return contactRepository.save(contact);
    }

    // --------------------------------------------------
    // Insertion
    // --------------------------------------------------

    @Test
    void shouldInsertRecordAndGenerateId()
            throws SQLException {

        TransferRecord original = createRecord();

        TransferRecord saved = repository.insert(original);

        assertAll(
                () -> assertNotNull(saved.id()),
                () -> assertTrue(saved.id() > 0),
                () -> assertNull(original.id()),
                () -> assertEquals(
                        original.transferId(),
                        saved.transferId())
        );
    }

    @Test
    void shouldPreserveAllFieldsAfterInsertion()
            throws Exception {

        Contact contact = createAndSaveContact();

        TransferRecord original = new TransferRecord(
                null,
                UUID.randomUUID(),
                contact.id(),
                "report.pdf",
                2048L,
                1024L,
                Direction.RECEIVE,
                TransferStatus.FAILED,
                STARTED_AT,
                COMPLETED_AT
        );

        TransferRecord saved = repository.insert(original);

        List<TransferRecord> records = repository.findAll();

        assertEquals(1, records.size());

        TransferRecord loaded = records.get(0);

        assertAll(
                () -> assertEquals(saved, loaded),
                () -> assertEquals(
                        original.transferId(),
                        loaded.transferId()),
                () -> assertEquals(
                        original.contactId(),
                        loaded.contactId()),
                () -> assertEquals(
                        original.fileName(),
                        loaded.fileName()),
                () -> assertEquals(
                        original.fileSize(),
                        loaded.fileSize()),
                () -> assertEquals(
                        original.bytesDone(),
                        loaded.bytesDone()),
                () -> assertEquals(
                        original.direction(),
                        loaded.direction()),
                () -> assertEquals(
                        original.status(),
                        loaded.status()),
                () -> assertEquals(
                        original.startedAt(),
                        loaded.startedAt()),
                () -> assertEquals(
                        original.completedAt(),
                        loaded.completedAt())
        );
    }

    @Test
    void shouldInsertRecordWithNullContactId()
            throws SQLException {

        TransferRecord saved =
                repository.insert(createRecord());

        TransferRecord loaded =
                repository.findAll().get(0);

        assertNull(saved.contactId());
        assertNull(loaded.contactId());
    }

    @Test
    void shouldInsertRecordWithNullCompletedAt()
            throws SQLException {

        TransferRecord original = new TransferRecord(
                null,
                UUID.randomUUID(),
                null,
                "report.pdf",
                1024L,
                0L,
                Direction.SEND,
                TransferStatus.PENDING,
                STARTED_AT,
                null
        );

        TransferRecord saved = repository.insert(original);

        TransferRecord loaded =
                repository.findAll().get(0);

        assertNull(saved.completedAt());
        assertNull(loaded.completedAt());
        assertEquals(TransferStatus.PENDING, loaded.status());
    }

    @Test
    void shouldInsertRecordWithExistingContact()
            throws Exception {

        Contact contact = createAndSaveContact();

        TransferRecord original = new TransferRecord(
                null,
                UUID.randomUUID(),
                contact.id(),
                "report.pdf",
                1024L,
                1024L,
                Direction.SEND,
                TransferStatus.COMPLETED,
                STARTED_AT,
                COMPLETED_AT
        );

        TransferRecord saved = repository.insert(original);

        TransferRecord loaded =
                repository.findAll().get(0);

        assertEquals(contact.id(), saved.contactId());
        assertEquals(contact.id(), loaded.contactId());
    }

    // --------------------------------------------------
    // Integrity constraints
    // --------------------------------------------------

    @Test
    void shouldRejectNonExistingContact()
            throws SQLException {

        TransferRecord original = new TransferRecord(
                null,
                UUID.randomUUID(),
                999999L,
                "report.pdf",
                1024L,
                1024L,
                Direction.SEND,
                TransferStatus.COMPLETED,
                STARTED_AT,
                COMPLETED_AT
        );

        assertThrows(
                SQLException.class,
                () -> repository.insert(original)
        );

        assertTrue(repository.findAll().isEmpty());
    }

    @Test
    void shouldRejectDuplicateTransferId()
            throws SQLException {

        TransferRecord original = createRecord();

        TransferRecord saved = repository.insert(original);

        assertThrows(
                SQLException.class,
                () -> repository.insert(original)
        );

        assertEquals(
                List.of(saved),
                repository.findAll()
        );
    }

    @Test
    void shouldRejectRecordWithExistingId()
            throws SQLException {

        TransferRecord saved =
                repository.insert(createRecord());

        assertThrows(
                IllegalArgumentException.class,
                () -> repository.insert(saved)
        );

        assertEquals(
                List.of(saved),
                repository.findAll()
        );
    }

    @Test
    void shouldRejectNullRecord()
            throws SQLException {

        assertThrows(
                NullPointerException.class,
                () -> repository.insert(null)
        );

        assertTrue(repository.findAll().isEmpty());
    }

    // --------------------------------------------------
    // History retrieval
    // --------------------------------------------------

    @Test
    void shouldReturnEmptyHistory()
            throws SQLException {

        List<TransferRecord> records =
                repository.findAll();

        assertNotNull(records);
        assertTrue(records.isEmpty());
    }

    @Test
    void shouldReturnMultipleRecords()
            throws SQLException {

        TransferRecord first =
                repository.insert(createRecord());

        TransferRecord second =
                repository.insert(createRecord());

        TransferRecord third =
                repository.insert(createRecord());

        List<TransferRecord> records =
                repository.findAll();

        assertEquals(3, records.size());

        assertTrue(records.containsAll(
                List.of(first, second, third)
        ));
    }

    // --------------------------------------------------
    // Chronological ordering
    // --------------------------------------------------

    @Test
    void shouldReturnNewestRecordsFirst()
            throws SQLException {

        TransferRecord newest = repository.insert(
                createRecordAt(STARTED_AT.plusSeconds(120))
        );

        TransferRecord oldest = repository.insert(
                createRecordAt(STARTED_AT)
        );

        TransferRecord middle = repository.insert(
                createRecordAt(STARTED_AT.plusSeconds(60))
        );

        assertEquals(
                List.of(newest, middle, oldest),
                repository.findAll()
        );
    }

    @Test
    void shouldOrderIdenticalTimestampsByDescendingId()
            throws SQLException {

        TransferRecord first = repository.insert(
                createRecordAt(STARTED_AT)
        );

        TransferRecord second = repository.insert(
                createRecordAt(STARTED_AT)
        );

        TransferRecord third = repository.insert(
                createRecordAt(STARTED_AT)
        );

        assertEquals(
                List.of(third, second, first),
                repository.findAll()
        );
    }

    @Test
    void shouldOrderFractionalTimestampsCorrectly()
            throws SQLException {

        TransferRecord oldest = repository.insert(
                createRecordAt(STARTED_AT)
        );

        TransferRecord newest = repository.insert(
                createRecordAt(STARTED_AT.plusNanos(100))
        );

        TransferRecord middle = repository.insert(
                createRecordAt(STARTED_AT.plusNanos(1))
        );

        assertEquals(
                List.of(newest, middle, oldest),
                repository.findAll()
        );
    }

    // --------------------------------------------------
    // Database persistence
    // --------------------------------------------------

    @Test
    void shouldPreserveRecordsAfterDatabaseReopening()
            throws SQLException {

        TransferRecord saved =
                repository.insert(createRecord());

        Database reopenedDatabase =
                new Database(databasePath);

        reopenedDatabase.initialize();

        TransferRecordRepository reopenedRepository =
                new TransferRecordRepository(reopenedDatabase);

        assertEquals(
                List.of(saved),
                reopenedRepository.findAll()
        );
    }

    // --------------------------------------------------
    // Status and direction compatibility
    // --------------------------------------------------

    @ParameterizedTest
    @EnumSource(TransferStatus.class)
    void shouldPreserveAllTransferStatuses(
            TransferStatus status
    ) throws SQLException {

        long bytesDone =
                status == TransferStatus.COMPLETED
                        ? 1024L
                        : 0L;

        Instant completedAt =
                status.isTerminal()
                        ? COMPLETED_AT
                        : null;

        TransferRecord original = new TransferRecord(
                null,
                UUID.randomUUID(),
                null,
                "report.pdf",
                1024L,
                bytesDone,
                Direction.SEND,
                status,
                STARTED_AT,
                completedAt
        );

        TransferRecord saved = repository.insert(original);

        TransferRecord loaded =
                repository.findAll().get(0);

        assertEquals(saved, loaded);
        assertEquals(status, loaded.status());
    }

    @ParameterizedTest
    @EnumSource(Direction.class)
    void shouldPreserveAllDirections(
            Direction direction
    ) throws SQLException {

        TransferRecord original = new TransferRecord(
                null,
                UUID.randomUUID(),
                null,
                "report.pdf",
                1024L,
                1024L,
                direction,
                TransferStatus.COMPLETED,
                STARTED_AT,
                COMPLETED_AT
        );

        TransferRecord saved = repository.insert(original);

        TransferRecord loaded =
                repository.findAll().get(0);

        assertEquals(saved, loaded);
        assertEquals(direction, loaded.direction());
    }

    @Test
    void shouldPreserveZeroByteFile()
            throws SQLException {

        TransferRecord original = new TransferRecord(
                null,
                UUID.randomUUID(),
                null,
                "empty.txt",
                0L,
                0L,
                Direction.SEND,
                TransferStatus.COMPLETED,
                STARTED_AT,
                COMPLETED_AT
        );

        TransferRecord saved = repository.insert(original);

        TransferRecord loaded =
                repository.findAll().get(0);

        assertEquals(saved, loaded);
        assertEquals(0L, loaded.fileSize());
        assertEquals(0L, loaded.bytesDone());
    }
}