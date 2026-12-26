package com.encryptedlan.transfer;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Coordinates local incoming transfers and notifies listeners.
 *
 * <p>Once an offer is registered, this service owns its state changes. Listeners receive
 * frozen copies, in order and outside the transfer locks. They run on a calling thread,
 * so they should return quickly.</p>
 */
public final class TransferServiceImpl implements TransferService {

    private static final Logger LOGGER = Logger.getLogger(TransferServiceImpl.class.getName());

    /** A registered transfer. Its monitor protects every state change. */
    private static final class Entry {
        private final Transfer transfer;
        private IncomingTransfer incoming;

        private Entry(Transfer transfer) {
            this.transfer = transfer;
        }
    }

    private final Map<UUID, Entry> transfers = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<TransferListener> listeners = new CopyOnWriteArrayList<>();
    private final Queue<Consumer<TransferListener>> events = new ConcurrentLinkedQueue<>();
    private final AtomicInteger pendingEvents = new AtomicInteger();

    @Override
    public void addListener(TransferListener listener) {
        listeners.addIfAbsent(Objects.requireNonNull(listener, "listener"));
    }

    @Override
    public void removeListener(TransferListener listener) {
        listeners.remove(listener);
    }

    @Override
    public Transfer sendFile(Path file, String contactId) {
        throw new UnsupportedOperationException(
                "Sending needs the network and crypto integration, which is not available yet");
    }

    /** Registers an incoming offer and tells listeners that it awaits a decision. */
    void registerOffer(Transfer transfer) {
        Objects.requireNonNull(transfer, "transfer");
        if (transfer.getDirection() != Direction.RECEIVE
                || transfer.getStatus() != TransferStatus.AWAITING_ACCEPT) {
            throw new IllegalArgumentException("Expected an incoming transfer awaiting acceptance");
        }

        Entry entry = new Entry(transfer);
        synchronized (entry) {
            if (transfers.putIfAbsent(transfer.getId(), entry) != null) {
                throw new TransferException("Transfer already registered: " + transfer.getId());
            }
            queueStatus(transfer);
        }
        deliverEvents();
    }

    @Override
    public void acceptTransfer(UUID transferId, Path destination) {
        Objects.requireNonNull(destination, "destination");
        update(transferId, entry -> {
            requireStatus(entry, TransferStatus.AWAITING_ACCEPT);
            try {
                entry.incoming = new IncomingTransfer(entry.transfer, destination);
            } catch (IOException | SecurityException e) {
                throw failed(entry, "Could not prepare the destination folder", e);
            }
            queueStatus(entry.transfer);
        });
    }

    @Override
    public void rejectTransfer(UUID transferId) {
        update(transferId, entry -> {
            requireStatus(entry, TransferStatus.AWAITING_ACCEPT);
            entry.transfer.moveTo(TransferStatus.REJECTED);
            finished(entry);
        });
    }

    @Override
    public void cancelTransfer(UUID transferId) {
        update(transferId, entry -> {
            if (entry.incoming == null) {
                entry.transfer.moveTo(TransferStatus.CANCELLED);
            } else {
                try {
                    entry.incoming.cancel();
                } catch (IOException | SecurityException e) {
                    // The transfer is already cancelled. Only the cleanup failed.
                    LOGGER.log(Level.WARNING, "Could not clean up a cancelled transfer", e);
                }
            }
            finished(entry);
        });
    }

    /** Writes one chunk. The caller must have decrypted and authenticated it first. */
    void receiveChunk(UUID transferId, int chunkIndex, byte[] plainChunk) {
        Objects.requireNonNull(plainChunk, "plainChunk");
        update(transferId, entry -> {
            requireStatus(entry, TransferStatus.IN_PROGRESS);
            try {
                entry.incoming.receiveChunk(chunkIndex, plainChunk);
            } catch (IOException e) {
                throw failed(entry, "Could not receive the file", e);
            }
            Transfer copy = entry.transfer.frozenCopy();
            queue(listener -> listener.onProgress(copy));
        });
    }

    /** Publishes the received file. The final ACK may only be sent after this returns. */
    Path completeReceive(UUID transferId) {
        Path[] published = new Path[1];
        update(transferId, entry -> {
            requireStatus(entry, TransferStatus.IN_PROGRESS);
            try {
                published[0] = entry.incoming.finish();
            } catch (IOException e) {
                throw failed(entry, "Could not save the received file", e);
            }
            finished(entry);
        });
        return published[0];
    }

    /** Fails a transfer after an outside problem, such as a lost connection or a bad chunk. */
    void failTransfer(UUID transferId, String message) {
        Objects.requireNonNull(message, "message");
        update(transferId, entry -> {
            if (entry.incoming == null) {
                entry.transfer.moveTo(TransferStatus.FAILED);
            } else {
                try {
                    entry.incoming.close();
                } catch (IOException | SecurityException e) {
                    LOGGER.log(Level.WARNING, "Could not clean up a failed transfer", e);
                }
            }
            failed(entry, message, null);
        });
    }

    private void update(UUID transferId, Consumer<Entry> change) {
        Entry entry = transfers.get(Objects.requireNonNull(transferId, "transferId"));
        if (entry == null) {
            throw new TransferException("Unknown transfer: " + transferId);
        }
        try {
            synchronized (entry) {
                if (transfers.get(transferId) != entry) {
                    throw new TransferException("Transfer is already finished: " + transferId);
                }
                change.accept(entry);
            }
        } finally {
            deliverEvents();
        }
    }

    private static void requireStatus(Entry entry, TransferStatus expected) {
        TransferStatus actual = entry.transfer.getStatus();
        if (actual != expected) {
            throw new TransferException("Expected transfer status " + expected + " but was " + actual);
        }
    }

    private void finished(Entry entry) {
        transfers.remove(entry.transfer.getId(), entry);
        queueStatus(entry.transfer);
    }

    private TransferException failed(Entry entry, String message, Exception cause) {
        finished(entry);
        Transfer copy = entry.transfer.frozenCopy();
        queue(listener -> listener.onError(copy, message));
        return new TransferException(message, cause);
    }

    private void queueStatus(Transfer transfer) {
        Transfer copy = transfer.frozenCopy();
        queue(listener -> listener.onStatusChanged(copy));
    }

    private void queue(Consumer<TransferListener> event) {
        events.add(event);
    }

    // One thread delivers at a time, which keeps events in order. A thread that finds
    // another one delivering leaves its events to that thread.
    private void deliverEvents() {
        if (pendingEvents.getAndIncrement() != 0) {
            return;
        }
        int handled = 1;
        do {
            for (var event = events.poll(); event != null; event = events.poll()) {
                for (TransferListener listener : listeners) {
                    try {
                        event.accept(listener);
                    } catch (RuntimeException | Error e) {
                        LOGGER.log(Level.WARNING, "Transfer listener failed", e);
                    }
                }
            }
            handled = pendingEvents.addAndGet(-handled);
        } while (handled != 0);
    }
}
