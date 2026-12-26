package com.encryptedlan.transfer;

import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class TransferServiceImpl implements TransferService {

    private static final Logger LOGGER = Logger.getLogger(TransferServiceImpl.class.getName());

    private final Map<UUID, Transfer> offers = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<TransferListener> listeners = new CopyOnWriteArrayList<>();

    @Override
    public void addListener(TransferListener listener) {
        listeners.addIfAbsent(Objects.requireNonNull(listener, "listener"));
    }

    @Override
    public void removeListener(TransferListener listener) {
        listeners.remove(Objects.requireNonNull(listener, "listener"));
    }

    void registerOffer(Transfer transfer) {
        Objects.requireNonNull(transfer, "transfer");
        if (transfer.getDirection() != Direction.RECEIVE
                || transfer.getStatus() != TransferStatus.AWAITING_ACCEPT) {
            throw new IllegalArgumentException("Expected an incoming offer awaiting acceptance");
        }
        if (offers.putIfAbsent(transfer.getId(), transfer) != null) {
            throw new TransferException("Transfer already registered: " + transfer.getId());
        }
    }

    @Override
    public void rejectTransfer(UUID transferId) {
        Objects.requireNonNull(transferId, "transferId");
        Transfer transfer = offers.get(transferId);
        if (transfer == null) {
            throw new TransferException("Unknown transfer: " + transferId);
        }
        transfer.moveTo(TransferStatus.REJECTED);
        offers.remove(transferId);
        notifyStatusChanged(transfer);
    }

    private void notifyStatusChanged(Transfer transfer) {
        for (TransferListener listener : listeners) {
            try {
                listener.onStatusChanged(transfer);
            } catch (RuntimeException e) {
                LOGGER.log(Level.WARNING, "Transfer listener failed", e);
            }
        }
    }

    @Override
    public Transfer sendFile(Path file, String contactId) {
        throw new UnsupportedOperationException("Not implemented yet");
    }

    @Override
    public void acceptTransfer(UUID transferId, Path destination) {
        throw new UnsupportedOperationException("Not implemented yet");
    }

    @Override
    public void cancelTransfer(UUID transferId) {
        throw new UnsupportedOperationException("Not implemented yet");
    }
}