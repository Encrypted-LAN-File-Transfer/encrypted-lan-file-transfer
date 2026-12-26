package com.encryptedlan.transfer;

import com.encryptedlan.contact.Contact;
import com.encryptedlan.contact.ContactService;
import com.encryptedlan.crypto.CryptoException;
import com.encryptedlan.network.NetworkException;
import com.encryptedlan.network.NetworkService;
import com.encryptedlan.network.PeerConnection;
import com.encryptedlan.network.framing.Message;
import com.encryptedlan.network.framing.MessageType;
import com.encryptedlan.transfer.OutgoingOfferSigner.SignedOffer;
import com.encryptedlan.transfer.TransferServiceImpl.OutgoingPeer;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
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
 * Sends each file on its own connection, from the signed offer to the verified final ACK.
 *
 * <p>Creating this object enables {@link TransferServiceImpl#sendFile}. It opens, reads and
 * closes the connections that it uses. {@link TransferServiceImpl#close()} also closes the
 * connections that are still open.</p>
 */
public final class OutgoingFileSender {

    private static final Logger LOGGER = Logger.getLogger(OutgoingFileSender.class.getName());

    /** How long the peer may take to answer an offer. The receiver gives up first. */
    static final Duration ANSWER_TIMEOUT =
            IncomingConnectionHandler.DECISION_TIMEOUT.plusMinutes(1);
    /** How long an accepted transfer may stay without progress, including the wait for the ACK. */
    static final Duration STALL_TIMEOUT = Duration.ofMinutes(1);
    /** How long the peer has to read the last message and close, before we close. */
    private static final Duration LINGER = Duration.ofSeconds(2);

    private final TransferServiceImpl service;
    private final NetworkService network;
    private final ContactService contacts;
    private final OutgoingOfferSigner signer;
    private final SendPayloadCodec codec;
    private final Duration answerTimeout;
    private final Duration stallTimeout;
    private final Set<Connection> connections = ConcurrentHashMap.newKeySet();

    public OutgoingFileSender(TransferServiceImpl service, NetworkService network,
                              ContactService contacts, OutgoingOfferSigner signer,
                              SendPayloadCodec codec) {
        this(service, network, contacts, signer, codec, ANSWER_TIMEOUT, STALL_TIMEOUT);
    }

    OutgoingFileSender(TransferServiceImpl service, NetworkService network,
                       ContactService contacts, OutgoingOfferSigner signer,
                       SendPayloadCodec codec, Duration answerTimeout, Duration stallTimeout) {
        this.service = Objects.requireNonNull(service, "service");
        this.network = Objects.requireNonNull(network, "network");
        this.contacts = Objects.requireNonNull(contacts, "contacts");
        this.signer = Objects.requireNonNull(signer, "signer");
        this.codec = Objects.requireNonNull(codec, "codec");
        this.answerTimeout = Objects.requireNonNull(answerTimeout, "answerTimeout");
        this.stallTimeout = Objects.requireNonNull(stallTimeout, "stallTimeout");
        service.onClose(this::closeConnections);
        service.useFileSender(this::prepare);
    }

    private OutgoingPeer prepare(Transfer transfer, long contactId) {
        Contact contact = contacts.findById(contactId)
                .orElseThrow(() -> new TransferException("Unknown contact: " + contactId));
        return new Connection(transfer, contact);
    }

    int openConnections() {
        return connections.size();
    }

    // The service has already ended every transfer, so each connection is closing.
    private void closeConnections() {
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

    private final class Connection implements OutgoingPeer {

        private final Transfer transfer;
        private final UUID transferId;
        private final Contact contact;
        // Sends the file and then the last message, so that the reader can always read.
        private final ExecutorService writer = Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, "transfer-send");
            thread.setDaemon(true);
            return thread;
        });
        private final CountDownLatch readerDone = new CountDownLatch(1);
        private volatile boolean accepted;
        private volatile boolean completeSent;
        private volatile long lastProgress;
        private PeerConnection peer;
        private boolean ending;

        private Connection(Transfer transfer, Contact contact) {
            this.transfer = transfer;
            this.transferId = transfer.getId();
            this.contact = contact;
        }

        @Override
        public void start() {
            connections.add(this);
            Thread reader = new Thread(this::run, "transfer-send-reader");
            reader.setDaemon(true);
            reader.start();
        }

        private void run() {
            try {
                PeerConnection connected = network.connect(contact.host(), contact.port());
                if (!attach(connected)) {
                    closePeer(connected);
                    return;
                }
                sendTransfer(connected);
                discardUntilClosed(connected);
            } catch (NetworkException e) {
                LOGGER.log(Level.FINE, "Could not connect to a contact", e);
                fail("Could not connect to the contact");
            } catch (RuntimeException e) {
                LOGGER.log(Level.WARNING, "Unexpected error while sending a file", e);
                fail("Unexpected error");
            } finally {
                readerDone.countDown();
                connections.remove(this);
            }
        }

        /** Keeps the new connection, unless the transfer ended while it was opening. */
        private synchronized boolean attach(PeerConnection connected) {
            if (ending) {
                return false;
            }
            peer = connected;
            return true;
        }

        private void sendTransfer(PeerConnection peer) {
            try (SignedOffer offer = signer.sign(transfer, contact)) {
                peer.send(new Message(MessageType.TRANSFER_OFFER, offer.payload()));
                service.offerSent(transferId);
                markProgress();
                endIfStalled();
                readAnswers(peer, offer);
            } catch (NetworkException e) {
                LOGGER.log(Level.FINE, "Connection lost while sending a file", e);
                fail("The connection was lost");
            } catch (IOException | ProtocolException e) {
                stop(ReceivePayloadCodec.ERROR_INVALID_MESSAGE, "Invalid message", e);
            } catch (CryptoException e) {
                stop(ReceivePayloadCodec.ERROR_INVALID_MESSAGE, "Security check failed", e);
            } catch (TransferException e) {
                // The service already ended the transfer and called ended().
                LOGGER.log(Level.FINE, "The transfer ended while sending", e);
            }
        }

        private void readAnswers(PeerConnection peer, SignedOffer offer)
                throws NetworkException, IOException, ProtocolException, CryptoException {
            while (true) {
                Message message = nextMessage(peer);
                if (isEnding()) {
                    return;
                }
                if (message == null) {
                    fail("The connection was lost");
                    return;
                }

                switch (message.getType()) {
                    case TRANSFER_ACCEPT -> {
                        requireThisTransfer(codec.decodeAccept(message.getPayload()));
                        requireNotAccepted();
                        markProgress();
                        accepted = true;
                        service.sendAccepted(transferId);
                        startSending(peer, offer);
                    }
                    case TRANSFER_REJECT -> {
                        SendPayloadCodec.Reject reject = codec.decodeReject(message.getPayload());
                        requireThisTransfer(reject.transferId());
                        requireNotAccepted();
                        peerRefused(reject.reasonCode());
                        return;
                    }
                    case TRANSFER_ERROR -> {
                        ReceivePayloadCodec.TransferError error =
                                codec.decodeError(message.getPayload());
                        requireThisTransfer(error.transferId());
                        peerStopped(error.code());
                        return;
                    }
                    case TRANSFER_ACK -> {
                        if (!completeSent) {
                            throw new ProtocolException("ACK received before the end of the file");
                        }
                        offer.ack().verify(message.getPayload());
                        service.confirmSend(transferId);
                        return;
                    }
                    default -> throw new ProtocolException("Unexpected " + message.getType());
                }
            }
        }

        /** Reads the next message. A socket timeout is normal here: endIfStalled() sets the limit. */
        private Message nextMessage(PeerConnection peer) throws NetworkException {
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
         * Fails the transfer when it made no progress for too long, then closes the connection.
         * It does not depend on the reader, which a message that arrives very slowly can block.
         */
        private void endIfStalled() {
            if (isEnding()) {
                return;
            }
            Duration limit = accepted ? stallTimeout : answerTimeout;
            long left = limit.toNanos() - (System.nanoTime() - lastProgress);
            if (left <= 0) {
                fail("The receiver stopped answering");
                return;
            }
            // The limit gets shorter once the offer is accepted, so never sleep longer than that.
            CompletableFuture.delayedExecutor(Math.min(left, stallTimeout.toNanos()),
                    TimeUnit.NANOSECONDS).execute(this::endIfStalled);
        }

        private void markProgress() {
            lastProgress = System.nanoTime();
        }

        private void requireThisTransfer(UUID id) throws ProtocolException {
            if (!transferId.equals(id)) {
                throw new ProtocolException("The message is for another transfer");
            }
        }

        private void requireNotAccepted() throws ProtocolException {
            if (accepted) {
                throw new ProtocolException("The offer was already accepted");
            }
        }

        private synchronized void startSending(PeerConnection peer, SignedOffer offer) {
            if (!ending) {
                writer.execute(() -> sendChunks(peer, offer));
            }
        }

        private void sendChunks(PeerConnection peer, SignedOffer offer) {
            try {
                Optional<OutgoingTransfer.Chunk> next;
                while ((next = service.nextChunk(transferId)).isPresent()) {
                    OutgoingTransfer.Chunk chunk = next.get();
                    byte[] encrypted = offer.encrypt(chunk.index(), chunk.data());
                    peer.send(new Message(MessageType.FILE_CHUNK,
                            codec.encodeChunk(transferId, chunk.index(), encrypted)));
                    service.chunkSent(transferId, chunk.index());
                    markProgress();
                }
                // Set before sending, because the ACK can arrive at once.
                completeSent = true;
                peer.send(new Message(MessageType.TRANSFER_COMPLETE,
                        codec.encodeComplete(transferId)));
            } catch (TransferException e) {
                // The transfer ended, and ended() closes the connection.
                LOGGER.log(Level.FINE, "Stopped sending a file", e);
            } catch (NetworkException e) {
                LOGGER.log(Level.FINE, "Connection lost while sending a file", e);
                fail("The connection was lost");
            } catch (CryptoException e) {
                stop(ReceivePayloadCodec.ERROR_CANCELLED, "Could not encrypt the file", e);
            } catch (RuntimeException e) {
                stop(ReceivePayloadCodec.ERROR_CANCELLED, "Unexpected error", e);
            }
        }

        private void peerRefused(int reasonCode) {
            finish(null, null);
            if (reasonCode == ReceivePayloadCodec.REJECT_BY_USER) {
                service.sendRejected(transferId);
            } else {
                fail("The receiver could not accept this offer");
            }
        }

        private void peerStopped(int errorCode) {
            finish(null, null);
            if (errorCode == ReceivePayloadCodec.ERROR_CANCELLED) {
                service.cancelTransfer(transferId);
            } else {
                fail("The receiver reported an error");
            }
        }

        /** Ends the transfer and tells the peer why. */
        private void stop(int errorCode, String message, Exception cause) {
            if (!isEnding()) {
                LOGGER.log(Level.WARNING, "An outgoing transfer was stopped", cause);
            }
            finish(MessageType.TRANSFER_ERROR, codec.encodeError(transferId, errorCode, message));
            fail(message);
        }

        private void fail(String message) {
            finish(null, null);
            try {
                service.failTransfer(transferId, this, message);
            } catch (TransferException alreadyFinished) {
                LOGGER.log(Level.FINE, "Transfer already finished", alreadyFinished);
            }
        }

        // Runs under the transfer lock, so it only queues work.
        @Override
        public void ended(TransferStatus status, boolean serviceClosing) {
            switch (status) {
                case CANCELLED -> finish(MessageType.TRANSFER_ERROR, codec.encodeError(
                        transferId, ReceivePayloadCodec.ERROR_CANCELLED, "Transfer cancelled"));
                case FAILED -> finish(MessageType.TRANSFER_ERROR, serviceClosing
                        ? codec.encodeError(transferId, ReceivePayloadCodec.ERROR_CANCELLED,
                                "Application closed")
                        : codec.encodeError(transferId, ReceivePayloadCodec.ERROR_FILE,
                                "The file could not be read"));
                default -> finish(null, null);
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
            PeerConnection current = peer;
            if (current != null) {
                writer.execute(() -> sendLastAndClose(current, type, payload));
                // A peer that stopped reading can block the writer. Closing releases it.
                CompletableFuture.delayedExecutor(LINGER.toMillis(), TimeUnit.MILLISECONDS)
                        .execute(() -> closePeer(current));
            }
            writer.shutdown();
        }

        private void sendLastAndClose(PeerConnection peer, MessageType type, byte[] payload) {
            try {
                if (type != null) {
                    peer.send(new Message(type, payload));
                    // Closing at once could discard a message that the peer has not read yet.
                    readerDone.await(LINGER.toMillis(), TimeUnit.MILLISECONDS);
                }
            } catch (NetworkException e) {
                LOGGER.log(Level.FINE, "Could not send " + type, e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                closePeer(peer);
            }
        }

        private void discardUntilClosed(PeerConnection peer) {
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
