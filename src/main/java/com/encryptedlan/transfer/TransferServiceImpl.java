package com.encryptedlan.transfer;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Coordinates incoming and outgoing transfers and notifies listeners.
 *
 * <p>Once a transfer is registered, this service owns its state changes. Listeners receive
 * frozen copies, in order, on one thread owned by this service. A slow listener therefore
 * delays later events but never blocks the thread that moves the file.</p>
 *
 * <p>The application must call {@link #close()} when it stops, before it closes the
 * resources used by the listeners.</p>
 */
public final class TransferServiceImpl implements TransferService, AutoCloseable {

    private static final Logger LOGGER = Logger.getLogger(TransferServiceImpl.class.getName());
    private static final long CLOSE_TIMEOUT_SECONDS = 5;

    /**
     * Tells the connection of a transfer about decisions and endings. Both methods run
     * under the transfer lock, so they must return at once and must not call the service.
     */
    interface TransferPeer {
        /** The local user accepted an incoming offer. */
        default void accepted() {
        }

        void ended(TransferStatus status, boolean serviceClosing);
    }

    /** The connection of an outgoing transfer. */
    interface OutgoingPeer extends TransferPeer {
        /** Starts the work on another thread. Called once, after the registration. */
        void start();
    }

    /** Creates the connection of each outgoing transfer. */
    interface FileSender {
        /** Finds the contact, without any network access. */
        OutgoingPeer prepare(Transfer transfer, long contactId);
    }

    private static final TransferPeer NO_PEER = (status, serviceClosing) -> {
    };

    /** A registered transfer. Its monitor protects every state change. */
    private static final class Entry {
        private final Transfer transfer;
        private final TransferPeer peer;
        private final OutgoingTransfer outgoing;
        private IncomingTransfer incoming;

        private Entry(Transfer transfer, OutgoingTransfer outgoing, TransferPeer peer) {
            this.transfer = transfer;
            this.outgoing = outgoing;
            this.peer = peer;
        }
    }

    private final Map<UUID, Entry> transfers = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<TransferListener> listeners = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<Runnable> closeActions = new CopyOnWriteArrayList<>();
    private final ExecutorService eventExecutor;
    private volatile FileSender fileSender;
    private volatile boolean closed;

    public TransferServiceImpl() {
        this(Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, "transfer-events");
            thread.setDaemon(true);
            return thread;
        }));
    }

    /** The executor must run tasks one at a time, in order. This service shuts it down. */
    TransferServiceImpl(ExecutorService eventExecutor) {
        this.eventExecutor = Objects.requireNonNull(eventExecutor, "eventExecutor");
    }

    @Override
    public void addListener(TransferListener listener) {
        listeners.addIfAbsent(Objects.requireNonNull(listener, "listener"));
    }

    @Override
    public void removeListener(TransferListener listener) {
        listeners.remove(listener);
    }

    @Override
    public Transfer sendFile(Path file, long contactId) {
        Objects.requireNonNull(file, "file");
        FileSender sender = fileSender;
        if (sender == null) {
            throw new TransferException("Sending is not configured");
        }

        OutgoingTransfer outgoing;
        try {
            outgoing = new OutgoingTransfer(file, contactId);
        } catch (IOException | IllegalArgumentException | SecurityException e) {
            throw new TransferException("Could not prepare the file to send", e);
        }

        Transfer transfer = outgoing.getTransfer();
        try {
            OutgoingPeer peer = sender.prepare(transfer, contactId);
            Transfer copy = transfer.frozenCopy();
            register(new Entry(transfer, outgoing, peer));
            peer.start();
            return copy;
        } catch (RuntimeException e) {
            closeFile(outgoing);
            throw e;
        }
    }

    /** Sets how files are sent. Without it, {@link #sendFile} is refused. */
    void useFileSender(FileSender sender) {
        fileSender = Objects.requireNonNull(sender, "sender");
    }

    /** The peer has received the offer. */
    void offerSent(UUID transferId) {
        update(transferId, entry -> {
            entry.outgoing.offered();
            queueStatus(entry.transfer);
        });
    }

    /** The peer accepted the offer. */
    void sendAccepted(UUID transferId) {
        update(transferId, entry -> {
            entry.outgoing.accepted();
            queueStatus(entry.transfer);
        });
    }

    /** The peer refused the offer. */
    void sendRejected(UUID transferId) {
        update(transferId, entry -> {
            try {
                entry.outgoing.rejected();
            } catch (IOException e) {
                LOGGER.log(Level.WARNING, "Could not close a file", e);
            }
            finished(entry);
        });
    }

    /** Reads the next chunk to send, or returns empty at the end of the file. */
    Optional<OutgoingTransfer.Chunk> nextChunk(UUID transferId) {
        AtomicReference<Optional<OutgoingTransfer.Chunk>> chunk = new AtomicReference<>();
        update(transferId, entry -> {
            try {
                chunk.set(entry.outgoing.nextChunk());
            } catch (IOException e) {
                throw failed(entry, "Could not read the file", e);
            }
        });
        return chunk.get();
    }

    /** Counts a chunk after it was sent. */
    void chunkSent(UUID transferId, int chunkIndex) {
        update(transferId, entry -> {
            entry.outgoing.chunkSent(chunkIndex);
            queueProgress(entry.transfer);
        });
    }

    /** Completes a sent file. The caller must have verified the final ACK first. */
    void confirmSend(UUID transferId) {
        update(transferId, entry -> {
            try {
                entry.outgoing.confirmed();
            } catch (IOException e) {
                // The transfer is complete. Only the cleanup failed.
                LOGGER.log(Level.WARNING, "Could not close a file", e);
            }
            finished(entry);
        });
    }

    /** Registers an incoming offer and tells listeners that it awaits a decision. */
    void registerOffer(Transfer transfer) {
        registerOffer(transfer, NO_PEER);
    }

    void registerOffer(Transfer transfer, TransferPeer peer) {
        Objects.requireNonNull(transfer, "transfer");
        Objects.requireNonNull(peer, "peer");
        if (transfer.getDirection() != Direction.RECEIVE
                || transfer.getStatus() != TransferStatus.AWAITING_ACCEPT) {
            throw new IllegalArgumentException("Expected an incoming transfer awaiting acceptance");
        }

        register(new Entry(transfer, null, peer));
    }

    private void register(Entry entry) {
        Transfer transfer = entry.transfer;
        synchronized (entry) {
            if (transfers.putIfAbsent(transfer.getId(), entry) != null) {
                throw new TransferException("Transfer already registered: " + transfer.getId());
            }
            // Checked after the insertion, so close() either sees this entry or is seen here.
            if (closed) {
                transfers.remove(transfer.getId(), entry);
                throw new TransferException("Transfer service is closed");
            }
            queueStatus(transfer);
        }
    }

    @Override
    public void acceptTransfer(UUID transferId, Path destination) {
        Objects.requireNonNull(destination, "destination");
        update(transferId, entry -> {
            requireIncoming(entry);
            requireStatus(entry, TransferStatus.AWAITING_ACCEPT);
            try {
                entry.incoming = new IncomingTransfer(entry.transfer, destination);
            } catch (IOException | SecurityException e) {
                throw failed(entry, "Could not prepare the destination folder", e);
            }
            queueStatus(entry.transfer);
            entry.peer.accepted();
        });
    }

    @Override
    public void rejectTransfer(UUID transferId) {
        update(transferId, entry -> {
            requireIncoming(entry);
            requireStatus(entry, TransferStatus.AWAITING_ACCEPT);
            entry.transfer.moveTo(TransferStatus.REJECTED);
            finished(entry);
        });
    }

    @Override
    public void cancelTransfer(UUID transferId) {
        update(transferId, entry -> {
            if (entry.outgoing == null && entry.incoming == null) {
                entry.transfer.moveTo(TransferStatus.CANCELLED);
            } else {
                try {
                    if (entry.incoming != null) {
                        entry.incoming.cancel();
                    } else {
                        if (entry.transfer.getStatus() == TransferStatus.PENDING) {
                            // The agreed states have no direct step from PENDING to CANCELLED.
                            entry.outgoing.offered();
                        }
                        entry.outgoing.cancel();
                    }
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
            queueProgress(entry.transfer);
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
        failTransfer(transferId, null, message);
    }

    /** Same, but only if the transfer belongs to this peer. A null peer matches any transfer. */
    void failTransfer(UUID transferId, TransferPeer peer, String message) {
        Objects.requireNonNull(message, "message");
        update(transferId, entry -> {
            if (peer != null && entry.peer != peer) {
                throw new TransferException("The transfer belongs to another connection");
            }
            if (entry.outgoing != null) {
                closeFile(entry.outgoing);
            } else if (entry.incoming == null) {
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

    /** Adds work to do when the service closes, after the transfers and before the last events. */
    void onClose(Runnable action) {
        closeActions.add(Objects.requireNonNull(action, "action"));
    }

    /**
     * Fails every unfinished transfer, removes its temporary file, closes the
     * connections, and waits a few seconds for listeners to receive the last events. Call it
     * after {@code NetworkService.stop()}. Do not call it from a listener.
     */
    @Override
    public void close() {
        closed = true;
        for (UUID transferId : transfers.keySet()) {
            try {
                failTransfer(transferId, "The application was closed");
            } catch (TransferException alreadyFinished) {
                // Another call finished this transfer first.
            }
        }

        closeActions.forEach(Runnable::run);

        eventExecutor.shutdown();
        try {
            if (!eventExecutor.awaitTermination(CLOSE_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                LOGGER.warning("Some transfer events were not delivered before closing");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void update(UUID transferId, Consumer<Entry> change) {
        Entry entry = transfers.get(Objects.requireNonNull(transferId, "transferId"));
        if (entry == null) {
            throw new TransferException("Unknown transfer: " + transferId);
        }
        synchronized (entry) {
            if (transfers.get(transferId) != entry) {
                throw new TransferException("Transfer is already finished: " + transferId);
            }
            change.accept(entry);
        }
    }

    private static void requireIncoming(Entry entry) {
        if (entry.transfer.getDirection() != Direction.RECEIVE) {
            throw new TransferException("Only the receiver can accept or reject a transfer");
        }
    }

    /** Releases the file. A transfer that is not finished becomes FAILED. */
    private static void closeFile(OutgoingTransfer outgoing) {
        try {
            outgoing.close();
        } catch (IOException e) {
            LOGGER.log(Level.WARNING, "Could not close a file", e);
        }
    }

    private static void requireStatus(Entry entry, TransferStatus expected) {
        TransferStatus actual = entry.transfer.getStatus();
        if (actual != expected) {
            throw new TransferException("Expected transfer status " + expected + " but was " + actual);
        }
    }

    private void finished(Entry entry) {
        end(entry, null);
    }

    private void end(Entry entry, String errorMessage) {
        Transfer copy = entry.transfer.frozenCopy();
        queue(listener -> listener.onStatusChanged(copy));
        if (errorMessage != null) {
            queue(listener -> listener.onError(copy, errorMessage));
        }
        entry.peer.ended(copy.getStatus(), closed);
        // Removed last: close() waits for registered transfers before it stops the events.
        transfers.remove(copy.getId(), entry);
    }

    private TransferException failed(Entry entry, String message, Exception cause) {
        end(entry, message);
        return new TransferException(message, cause);
    }

    private void queueStatus(Transfer transfer) {
        Transfer copy = transfer.frozenCopy();
        queue(listener -> listener.onStatusChanged(copy));
    }

    private void queueProgress(Transfer transfer) {
        Transfer copy = transfer.frozenCopy();
        queue(listener -> listener.onProgress(copy));
    }

    // Called while holding the entry's monitor, so events keep the order of the changes.
    private void queue(Consumer<TransferListener> event) {
        eventExecutor.execute(() -> {
            for (TransferListener listener : listeners) {
                try {
                    event.accept(listener);
                } catch (RuntimeException | Error e) {
                    LOGGER.log(Level.WARNING, "Transfer listener failed", e);
                }
            }
        });
    }
}
