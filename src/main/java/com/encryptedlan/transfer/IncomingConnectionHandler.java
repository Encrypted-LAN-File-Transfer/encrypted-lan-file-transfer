package com.encryptedlan.transfer;

import com.encryptedlan.crypto.CryptoException;
import com.encryptedlan.network.NetworkException;
import com.encryptedlan.network.PeerConnection;
import com.encryptedlan.network.framing.Message;
import com.encryptedlan.network.framing.MessageType;
import com.encryptedlan.transfer.IncomingOfferVerifier.VerifiedOffer;
import com.encryptedlan.transfer.TransferServiceImpl.TransferPeer;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Receives one file on each incoming connection, from the signed offer to the final ACK.
 *
 * <p>M1 passes {@link #handle(PeerConnection)} to {@code NetworkService.startListening}.
 * From then on this class owns the connection: it is the only reader, and it closes the
 * connection after the last message. {@link TransferServiceImpl#close()} also closes the
 * connections that are still open.</p>
 */
public final class IncomingConnectionHandler {

    private static final Logger LOGGER = Logger.getLogger(IncomingConnectionHandler.class.getName());

    /** How long an offer may wait for the user. */
    static final Duration DECISION_TIMEOUT = Duration.ofMinutes(5);
    /** How long the peer may take to send the offer, and then each chunk. */
    static final Duration STALL_TIMEOUT = Duration.ofMinutes(1);
    /** How long the peer has to read the last message and close, before we close. */
    private static final Duration LINGER = Duration.ofSeconds(2);

    private final TransferServiceImpl service;
    private final IncomingOfferVerifier verifier;
    private final ReceivePayloadCodec codec;
    private final Duration decisionTimeout;
    private final Duration stallTimeout;
    private final Set<Connection> connections = ConcurrentHashMap.newKeySet();
    private volatile boolean closed;

    public IncomingConnectionHandler(TransferServiceImpl service, IncomingOfferVerifier verifier,
                                     ReceivePayloadCodec codec) {
        this(service, verifier, codec, DECISION_TIMEOUT, STALL_TIMEOUT);
    }

    IncomingConnectionHandler(TransferServiceImpl service, IncomingOfferVerifier verifier,
                              ReceivePayloadCodec codec, Duration decisionTimeout,
                              Duration stallTimeout) {
        this.service = Objects.requireNonNull(service, "service");
        this.verifier = Objects.requireNonNull(verifier, "verifier");
        this.codec = Objects.requireNonNull(codec, "codec");
        this.decisionTimeout = Objects.requireNonNull(decisionTimeout, "decisionTimeout");
        this.stallTimeout = Objects.requireNonNull(stallTimeout, "stallTimeout");
        service.onClose(this::closeConnections);
    }

    /** Takes ownership of the connection and returns at once. */
    public void handle(PeerConnection peer) {
        Connection connection = new Connection(Objects.requireNonNull(peer, "peer"));
        connections.add(connection);
        // Checked after the insertion, so closeConnections() sees it or we see the flag.
        if (closed) {
            connections.remove(connection);
            closePeer(peer);
            return;
        }
        Thread reader = new Thread(connection::run, "transfer-receive");
        reader.setDaemon(true);
        reader.start();
    }

    int openConnections() {
        return connections.size();
    }

    private void closeConnections() {
        closed = true;
        for (Connection connection : connections) {
            connection.finish(null, null);
        }
        long deadline = System.nanoTime() + LINGER.plusSeconds(1).toNanos();
        for (Connection connection : connections) {
            connection.awaitClosed(deadline - System.nanoTime());
        }
    }

    private static void closePeer(PeerConnection peer) {
        try {
            peer.close();
        } catch (NetworkException e) {
            LOGGER.log(Level.FINE, "Could not close a connection cleanly", e);
        }
    }

    /** A received message breaks the agreed protocol. */
    private static final class ProtocolException extends Exception {
        private ProtocolException(String message) {
            super(message);
        }
    }

    private final class Connection implements TransferPeer {

        private final PeerConnection peer;
        // Sends in order, away from the reader and from the thread that decides.
        private final ExecutorService writer = Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, "transfer-reply");
            thread.setDaemon(true);
            return thread;
        });
        private final CountDownLatch readerDone = new CountDownLatch(1);
        private volatile UUID transferId;
        private volatile boolean waitingForUser;
        private volatile boolean accepted;
        private volatile long lastProgress = System.nanoTime();
        private boolean ending;

        private Connection(PeerConnection peer) {
            this.peer = peer;
        }

        private void run() {
            try {
                endIfStalled();
                receiveTransfer();
                discardUntilClosed();
            } catch (RuntimeException e) {
                LOGGER.log(Level.WARNING, "Unexpected error on an incoming connection", e);
                finish(null, null);
                failTransfer("Unexpected error");
            } finally {
                readerDone.countDown();
            }
        }

        private void receiveTransfer() {
            byte[] payload;
            try {
                Message first = peer.receive();
                if (first == null || first.getType() != MessageType.TRANSFER_OFFER) {
                    finish(null, null);
                    return;
                }
                payload = first.getPayload();
                transferId = IncomingOfferVerifier.readTransferId(payload);
            } catch (NetworkException | CryptoException e) {
                LOGGER.log(Level.FINE, "No valid offer was received", e);
                finish(null, null);
                return;
            }

            try (VerifiedOffer offer = verifier.verify(payload)) {
                Transfer transfer = Transfer.incoming(transferId, offer.header().fileName(),
                        offer.header().fileSize(), offer.contactId());
                transfer.moveTo(TransferStatus.AWAITING_ACCEPT);
                markProgress();
                waitingForUser = true;
                service.registerOffer(transfer, this);
                receiveFile(offer);
            } catch (CryptoException | TransferException e) {
                LOGGER.log(Level.WARNING, "An incoming offer was refused", e);
                finish(MessageType.TRANSFER_REJECT, codec.encodeReject(
                        transferId, ReceivePayloadCodec.REJECT_INVALID_OFFER));
            }
        }

        private void receiveFile(VerifiedOffer offer) {
            try {
                int nextChunk = 0;
                while (true) {
                    Message message = nextMessage();
                    if (isEnding()) {
                        return;
                    }
                    if (message == null) {
                        finish(null, null);
                        failTransfer("The connection was lost");
                        return;
                    }
                    if (message.getType() == MessageType.TRANSFER_ERROR) {
                        peerStopped(codec.decodeError(message.getPayload()));
                        return;
                    }
                    if (!accepted) {
                        throw new ProtocolException("Message received before acceptance");
                    }

                    switch (message.getType()) {
                        case FILE_CHUNK -> receiveChunk(offer, message.getPayload(), nextChunk++);
                        case TRANSFER_COMPLETE -> {
                            requireThisTransfer(codec.decodeComplete(message.getPayload()));
                            completeTransfer(offer);
                            return;
                        }
                        default -> throw new ProtocolException("Unexpected " + message.getType());
                    }
                }
            } catch (NetworkException e) {
                // If the connection is ending, whoever closed it also ends the transfer.
                if (!isEnding()) {
                    LOGGER.log(Level.FINE, "Connection lost during a transfer", e);
                    finish(null, null);
                    failTransfer("The connection was lost");
                }
            } catch (IOException | ProtocolException e) {
                stop(ReceivePayloadCodec.ERROR_INVALID_MESSAGE, "Invalid message", e);
            } catch (CryptoException e) {
                stop(ReceivePayloadCodec.ERROR_DECRYPTION, "A chunk could not be verified", e);
            } catch (TransferException e) {
                // The service already ended the transfer and called ended().
                LOGGER.log(Level.FINE, "The transfer ended while receiving", e);
            }
        }

        private void receiveChunk(VerifiedOffer offer, byte[] payload, int expectedIndex)
                throws IOException, ProtocolException, CryptoException {
            ReceivePayloadCodec.FileChunk chunk = codec.decodeChunk(payload);
            requireThisTransfer(chunk.transferId());
            if (chunk.index() != expectedIndex) {
                throw new ProtocolException("Unexpected chunk index");
            }
            service.receiveChunk(transferId, chunk.index(),
                    offer.decrypt(chunk.index(), chunk.encrypted()));
            markProgress();
        }

        private void completeTransfer(VerifiedOffer offer) {
            Path file = service.completeReceive(transferId);
            LOGGER.log(Level.FINE, "Received {0}", file);
            // The file is published. An ACK failure must not change its status.
            try {
                finish(MessageType.TRANSFER_ACK, offer.ack().createAfterPublication());
            } catch (CryptoException e) {
                LOGGER.log(Level.WARNING, "Could not create the final ACK", e);
                finish(null, null);
            }
        }

        private void peerStopped(ReceivePayloadCodec.TransferError error) throws ProtocolException {
            requireThisTransfer(error.transferId());
            finish(null, null);
            if (error.code() == ReceivePayloadCodec.ERROR_CANCELLED) {
                try {
                    service.cancelTransfer(transferId);
                } catch (TransferException alreadyFinished) {
                    LOGGER.log(Level.FINE, "Transfer already finished", alreadyFinished);
                }
            } else {
                failTransfer("The sender reported an error");
            }
        }

        /** Reads the next message. A socket timeout is normal here: endIfStalled() sets the limit. */
        private Message nextMessage() throws NetworkException {
            while (true) {
                try {
                    return peer.receive();
                } catch (NetworkException e) {
                    boolean timedOut = e.getCause() instanceof SocketTimeoutException;
                    if (!timedOut || isEnding()) {
                        throw e;
                    }
                }
            }
        }

        /**
         * Closes the connection when it made no progress for too long, and fails its transfer.
         * It does not depend on the reader, which a message that arrives very slowly can block.
         */
        private void endIfStalled() {
            if (isEnding()) {
                return;
            }
            Duration limit = waitingForUser ? decisionTimeout : stallTimeout;
            long left = limit.toNanos() - (System.nanoTime() - lastProgress);
            if (left <= 0) {
                finish(null, null);
                failTransfer(waitingForUser
                        ? "The offer was not answered in time" : "The sender stopped sending");
                return;
            }
            // The limit changes with each step, so never sleep longer than the shortest one.
            long shortest = Math.min(stallTimeout.toNanos(), decisionTimeout.toNanos());
            CompletableFuture.delayedExecutor(Math.min(left, shortest), TimeUnit.NANOSECONDS)
                    .execute(this::endIfStalled);
        }

        private void markProgress() {
            lastProgress = System.nanoTime();
        }

        private void requireThisTransfer(UUID id) throws ProtocolException {
            if (!transferId.equals(id)) {
                throw new ProtocolException("The message is for another transfer");
            }
        }

        /** Ends the transfer because of what the peer sent. */
        private void stop(int errorCode, String message, Exception cause) {
            LOGGER.log(Level.WARNING, "An incoming transfer was stopped", cause);
            finish(MessageType.TRANSFER_ERROR, codec.encodeError(transferId, errorCode, message));
            failTransfer(message);
        }

        private void failTransfer(String message) {
            if (transferId == null) {
                return;
            }
            try {
                service.failTransfer(transferId, this, message);
            } catch (TransferException alreadyFinished) {
                LOGGER.log(Level.FINE, "Transfer already finished", alreadyFinished);
            }
        }

        // The two callbacks run under the transfer lock, so they only queue work.

        @Override
        public synchronized void accepted() {
            if (!ending) {
                markProgress();
                waitingForUser = false;
                accepted = true;
                byte[] payload = codec.encodeAccept(transferId);
                writer.execute(() -> send(MessageType.TRANSFER_ACCEPT, payload));
            }
        }

        @Override
        public void ended(TransferStatus status, boolean serviceClosing) {
            switch (status) {
                case REJECTED -> finish(MessageType.TRANSFER_REJECT, codec.encodeReject(
                        transferId, ReceivePayloadCodec.REJECT_BY_USER));
                case CANCELLED -> finish(MessageType.TRANSFER_ERROR, codec.encodeError(
                        transferId, ReceivePayloadCodec.ERROR_CANCELLED, "Transfer cancelled"));
                case FAILED -> finish(MessageType.TRANSFER_ERROR, serviceClosing
                        ? codec.encodeError(transferId, ReceivePayloadCodec.ERROR_CANCELLED,
                                "Application closed")
                        : codec.encodeError(transferId, ReceivePayloadCodec.ERROR_FILE,
                                "The file could not be saved"));
                default -> {
                    // COMPLETED: the reader sends the ACK once publication has returned.
                }
            }
        }

        private synchronized boolean isEnding() {
            return ending;
        }

        /** Sends an optional last message, then closes. Only the first call has an effect. */
        private synchronized void finish(MessageType type, byte[] payload) {
            if (ending) {
                return;
            }
            ending = true;
            writer.execute(() -> {
                try {
                    // Closing at once could discard a message that the peer has not read yet.
                    if (type != null && send(type, payload)) {
                        readerDone.await(LINGER.toMillis(), TimeUnit.MILLISECONDS);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    closePeer(peer);
                    connections.remove(this);
                }
            });
            writer.shutdown();
        }

        private boolean send(MessageType type, byte[] payload) {
            try {
                peer.send(new Message(type, payload));
                return true;
            } catch (NetworkException e) {
                // The reader sees the closed connection and ends the transfer.
                LOGGER.log(Level.FINE, "Could not send " + type, e);
                return false;
            }
        }

        private void discardUntilClosed() {
            try {
                while (peer.receive() != null) {
                    // The transfer is over. Wait for the peer to close.
                }
            } catch (NetworkException e) {
                LOGGER.log(Level.FINEST, "Connection closed", e);
            }
        }

        private void awaitClosed(long nanos) {
            try {
                writer.awaitTermination(Math.max(0, nanos), TimeUnit.NANOSECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
