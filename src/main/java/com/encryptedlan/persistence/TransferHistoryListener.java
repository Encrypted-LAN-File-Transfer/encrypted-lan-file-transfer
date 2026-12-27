package com.encryptedlan.persistence;

import com.encryptedlan.transfer.Transfer;
import com.encryptedlan.transfer.TransferListener;

import java.sql.SQLException;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Persists transfers when they reach a terminal status.
 */
public final class TransferHistoryListener
        implements TransferListener {

    private static final Logger LOGGER =
            Logger.getLogger(
                    TransferHistoryListener.class.getName());

    private final TransferRecordRepository repository;

    public TransferHistoryListener(
            TransferRecordRepository repository) {

        this.repository = Objects.requireNonNull(
                repository, "repository");
    }

    @Override
    public void onStatusChanged(Transfer transfer) {

        Objects.requireNonNull(transfer, "transfer");

        if (!transfer.getStatus().isTerminal()) {
            return;
        }

        TransferRecord record = new TransferRecord(
                null,
                transfer.getId(),
                transfer.getContactId(),
                transfer.getFileName(),
                transfer.getTotalBytes(),
                transfer.getBytesDone(),
                transfer.getDirection(),
                transfer.getStatus(),
                transfer.getStartedAt(),
                transfer.getCompletedAt()
        );

        try {
            boolean inserted =
                    repository.insertIfAbsent(record);

            if (inserted) {
                LOGGER.fine(
                        "Transfer history saved: "
                                + transfer.getId());
            } else {
                LOGGER.fine(
                        "Duplicate transfer ignored: "
                                + transfer.getId());
            }

        } catch (SQLException e) {
            LOGGER.log(
                    Level.WARNING,
                    "Unable to persist transfer "
                            + transfer.getId(),
                    e
            );
        }
    }

    @Override
    public void onProgress(Transfer transfer) {
        // Progress updates are not persisted.
    }

    @Override
    public void onError(
            Transfer transfer, String message) {
        // Persistence is handled by onStatusChanged.
    }
}