package com.encryptedlan.persistence;

import com.encryptedlan.transfer.Direction;
import com.encryptedlan.transfer.TransferException;
import com.encryptedlan.transfer.TransferStatus;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class TransferRecordTest {

    private static final UUID TRANSFER_ID =
            UUID.fromString(
                    "123e4567-e89b-12d3-a456-426614174000");

    private static final Instant STARTED_AT =
            Instant.parse("2026-11-26T09:00:00Z");

    private static final Instant COMPLETED_AT =
            Instant.parse("2026-11-26T09:05:00Z");

    private TransferRecord createRecord(
            Long id,
            UUID transferId,
            Long contactId,
            String fileName,
            long fileSize,
            long bytesDone,
            Direction direction,
            TransferStatus status,
            Instant startedAt,
            Instant completedAt
    ) {
        return new TransferRecord(
                id,
                transferId,
                contactId,
                fileName,
                fileSize,
                bytesDone,
                direction,
                status,
                startedAt,
                completedAt
        );
    }

    // --------------------------------------------------
    // Valid records
    // --------------------------------------------------

    @Test
    void shouldCreateValidCompletedRecord() {
        TransferRecord record = createRecord(
                1L,
                TRANSFER_ID,
                2L,
                "report.pdf",
                1024L,
                1024L,
                Direction.SEND,
                TransferStatus.COMPLETED,
                STARTED_AT,
                COMPLETED_AT
        );

        assertAll(
                () -> assertEquals(1L, record.id()),
                () -> assertEquals(
                        TRANSFER_ID, record.transferId()),
                () -> assertEquals(2L, record.contactId()),
                () -> assertEquals(
                        "report.pdf", record.fileName()),
                () -> assertEquals(1024L, record.fileSize()),
                () -> assertEquals(1024L, record.bytesDone()),
                () -> assertEquals(
                        Direction.SEND, record.direction()),
                () -> assertEquals(
                        TransferStatus.COMPLETED, record.status()),
                () -> assertEquals(
                        STARTED_AT, record.startedAt()),
                () -> assertEquals(
                        COMPLETED_AT, record.completedAt())
        );
    }

    @Test
    void shouldAllowNullIdBeforeInsertion() {
        TransferRecord record = createRecord(
                null, TRANSFER_ID, 2L,
                "report.pdf", 1024L, 0L,
                Direction.SEND, TransferStatus.PENDING,
                STARTED_AT, null
        );

        assertNull(record.id());
    }

    @Test
    void shouldAllowNullContactId() {
        TransferRecord record = createRecord(
                1L, TRANSFER_ID, null,
                "report.pdf", 1024L, 1024L,
                Direction.RECEIVE, TransferStatus.COMPLETED,
                STARTED_AT, COMPLETED_AT
        );

        assertNull(record.contactId());
    }

    @Test
    void shouldAllowZeroByteFile() {
        TransferRecord record = createRecord(
                null, TRANSFER_ID, 2L,
                "empty.txt", 0L, 0L,
                Direction.SEND, TransferStatus.COMPLETED,
                STARTED_AT, COMPLETED_AT
        );

        assertEquals(0L, record.fileSize());
        assertEquals(0L, record.bytesDone());
    }

    @Test
    void shouldAllowPartialProgressForFailedTransfer() {
        TransferRecord record = createRecord(
                null, TRANSFER_ID, 2L,
                "report.pdf", 1024L, 512L,
                Direction.RECEIVE, TransferStatus.FAILED,
                STARTED_AT, COMPLETED_AT
        );

        assertEquals(512L, record.bytesDone());
        assertEquals(TransferStatus.FAILED, record.status());
    }

    @Test
    void shouldAllowNullCompletedAtForPendingTransfer() {
        TransferRecord record = createRecord(
                null, TRANSFER_ID, 2L,
                "report.pdf", 1024L, 0L,
                Direction.SEND, TransferStatus.PENDING,
                STARTED_AT, null
        );

        assertNull(record.completedAt());
    }

    // --------------------------------------------------
    // Identifier validation
    // --------------------------------------------------

    @ParameterizedTest
    @ValueSource(longs = {0L, -1L, Long.MIN_VALUE})
    void shouldRejectInvalidDatabaseId(long id) {
        assertThrows(IllegalArgumentException.class, () ->
                createRecord(
                        id, TRANSFER_ID, 2L,
                        "report.pdf", 1024L, 0L,
                        Direction.SEND, TransferStatus.PENDING,
                        STARTED_AT, null
                )
        );
    }

    @Test
    void shouldRejectNullTransferId() {
        assertThrows(NullPointerException.class, () ->
                createRecord(
                        null, null, 2L,
                        "report.pdf", 1024L, 0L,
                        Direction.SEND, TransferStatus.PENDING,
                        STARTED_AT, null
                )
        );
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, -1L, Long.MIN_VALUE})
    void shouldRejectInvalidContactId(long contactId) {
        assertThrows(IllegalArgumentException.class, () ->
                createRecord(
                        null, TRANSFER_ID, contactId,
                        "report.pdf", 1024L, 0L,
                        Direction.SEND, TransferStatus.PENDING,
                        STARTED_AT, null
                )
        );
    }

    // --------------------------------------------------
    // File name validation
    // --------------------------------------------------

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
            " ",
            "../report.pdf",
            "folder/report.pdf",
            "folder\\report.pdf",
            "CON",
            "NUL.txt",
            "invalid?.txt"
    })
    void shouldRejectUnsafeFileName(String fileName) {
        assertThrows(TransferException.class, () ->
                createRecord(
                        null, TRANSFER_ID, 2L,
                        fileName, 1024L, 0L,
                        Direction.SEND, TransferStatus.PENDING,
                        STARTED_AT, null
                )
        );
    }

    @Test
    void shouldNormalizeFileNameToUnicodeNfc() {
        TransferRecord record = createRecord(
                null, TRANSFER_ID, 2L,
                "cafe\u0301.txt", 1024L, 0L,
                Direction.SEND, TransferStatus.PENDING,
                STARTED_AT, null
        );

        assertEquals("caf\u00e9.txt", record.fileName());
    }

    // --------------------------------------------------
    // File size and progress validation
    // --------------------------------------------------

    @ParameterizedTest
    @ValueSource(longs = {-1L, Long.MIN_VALUE})
    void shouldRejectNegativeFileSize(long fileSize) {
        assertThrows(IllegalArgumentException.class, () ->
                createRecord(
                        null, TRANSFER_ID, 2L,
                        "report.pdf", fileSize, 0L,
                        Direction.SEND, TransferStatus.PENDING,
                        STARTED_AT, null
                )
        );
    }

    @ParameterizedTest
    @ValueSource(longs = {-1L, Long.MIN_VALUE})
    void shouldRejectNegativeBytesDone(long bytesDone) {
        assertThrows(IllegalArgumentException.class, () ->
                createRecord(
                        null, TRANSFER_ID, 2L,
                        "report.pdf", 1024L, bytesDone,
                        Direction.SEND, TransferStatus.PENDING,
                        STARTED_AT, null
                )
        );
    }

    @ParameterizedTest
    @ValueSource(longs = {1025L, 2048L, Long.MAX_VALUE})
    void shouldRejectBytesDoneGreaterThanFileSize(
            long bytesDone
    ) {
        assertThrows(IllegalArgumentException.class, () ->
                createRecord(
                        null, TRANSFER_ID, 2L,
                        "report.pdf", 1024L, bytesDone,
                        Direction.SEND, TransferStatus.IN_PROGRESS,
                        STARTED_AT, null
                )
        );
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, 512L, 1023L})
    void shouldRejectIncompleteCompletedTransfer(
            long bytesDone
    ) {
        assertThrows(IllegalArgumentException.class, () ->
                createRecord(
                        null, TRANSFER_ID, 2L,
                        "report.pdf", 1024L, bytesDone,
                        Direction.SEND, TransferStatus.COMPLETED,
                        STARTED_AT, COMPLETED_AT
                )
        );
    }

    @Test
    void shouldSupportLargeFileSizes() {
        TransferRecord record = createRecord(
                null, TRANSFER_ID, 2L,
                "large-file.bin",
                Long.MAX_VALUE, Long.MAX_VALUE,
                Direction.SEND, TransferStatus.COMPLETED,
                STARTED_AT, COMPLETED_AT
        );

        assertEquals(Long.MAX_VALUE, record.fileSize());
        assertEquals(Long.MAX_VALUE, record.bytesDone());
    }

    // --------------------------------------------------
    // Direction and status validation
    // --------------------------------------------------

    @Test
    void shouldRejectNullDirection() {
        assertThrows(NullPointerException.class, () ->
                createRecord(
                        null, TRANSFER_ID, 2L,
                        "report.pdf", 1024L, 0L,
                        null, TransferStatus.PENDING,
                        STARTED_AT, null
                )
        );
    }

    @ParameterizedTest
    @EnumSource(Direction.class)
    void shouldAcceptAllDirections(Direction direction) {
        TransferRecord record = createRecord(
                null, TRANSFER_ID, 2L,
                "report.pdf", 1024L, 0L,
                direction, TransferStatus.PENDING,
                STARTED_AT, null
        );

        assertEquals(direction, record.direction());
    }

    @Test
    void shouldRejectNullStatus() {
        assertThrows(NullPointerException.class, () ->
                createRecord(
                        null, TRANSFER_ID, 2L,
                        "report.pdf", 1024L, 0L,
                        Direction.SEND, null,
                        STARTED_AT, null
                )
        );
    }

    @ParameterizedTest
    @EnumSource(TransferStatus.class)
    void shouldAcceptAllTransferStatuses(
            TransferStatus status
    ) {
        long bytesDone =
                status == TransferStatus.COMPLETED
                        ? 1024L : 0L;

        Instant completedAt =
                status.isTerminal() ? COMPLETED_AT : null;

        TransferRecord record = createRecord(
                null, TRANSFER_ID, 2L,
                "report.pdf", 1024L, bytesDone,
                Direction.SEND, status,
                STARTED_AT, completedAt
        );

        assertEquals(status, record.status());
    }

    // --------------------------------------------------
    // Timestamp validation
    // --------------------------------------------------

    @Test
    void shouldRejectNullStartedAt() {
        assertThrows(NullPointerException.class, () ->
                createRecord(
                        null, TRANSFER_ID, 2L,
                        "report.pdf", 1024L, 0L,
                        Direction.SEND, TransferStatus.PENDING,
                        null, null
                )
        );
    }

    @ParameterizedTest
    @EnumSource(value = TransferStatus.class, names = {
            "COMPLETED", "FAILED", "REJECTED", "CANCELLED"
    })
    void shouldRejectTerminalStatusWithoutCompletedAt(
            TransferStatus status
    ) {
        long bytesDone = status == TransferStatus.COMPLETED
                ? 1024L : 0L;

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class, () -> createRecord(
                        null, TRANSFER_ID, 2L,
                        "report.pdf", 1024L, bytesDone,
                        Direction.SEND, status,
                        STARTED_AT, null
                )
        );

        assertEquals(
                "A terminal transfer must have a completedAt timestamp",
                exception.getMessage()
        );
    }

    @ParameterizedTest
    @EnumSource(value = TransferStatus.class, names = {
            "PENDING", "AWAITING_ACCEPT", "IN_PROGRESS"
    })
    void shouldRejectNonTerminalStatusWithCompletedAt(
            TransferStatus status
    ) {
        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class, () -> createRecord(
                        null, TRANSFER_ID, 2L,
                        "report.pdf", 1024L, 0L,
                        Direction.SEND, status,
                        STARTED_AT, COMPLETED_AT
                )
        );

        assertEquals(
                "A non-terminal transfer must not have a completedAt timestamp",
                exception.getMessage()
        );
    }

    // --------------------------------------------------
    // Record equality
    // --------------------------------------------------

    @Test
    void shouldProvideValueBasedEquality() {
        TransferRecord first = createRecord(
                1L, TRANSFER_ID, 2L,
                "report.pdf", 1024L, 1024L,
                Direction.SEND, TransferStatus.COMPLETED,
                STARTED_AT, COMPLETED_AT
        );

        TransferRecord second = createRecord(
                1L, TRANSFER_ID, 2L,
                "report.pdf", 1024L, 1024L,
                Direction.SEND, TransferStatus.COMPLETED,
                STARTED_AT, COMPLETED_AT
        );

        assertEquals(first, second);
        assertEquals(first.hashCode(), second.hashCode());
    }

    @Test
    void shouldDistinguishDifferentTransferIds() {
        TransferRecord first = createRecord(
                null, TRANSFER_ID, 2L,
                "report.pdf", 1024L, 0L,
                Direction.SEND, TransferStatus.PENDING,
                STARTED_AT, null
        );

        TransferRecord second = createRecord(
                null, UUID.fromString(
                        "123e4567-e89b-12d3-a456-426614174001"),
                2L, "report.pdf", 1024L, 0L,
                Direction.SEND, TransferStatus.PENDING,
                STARTED_AT, null
        );

        assertNotEquals(first, second);
    }
}