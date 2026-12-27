package com.encryptedlan.transfer;

import static com.encryptedlan.transfer.PayloadBytes.codeOf;
import static com.encryptedlan.transfer.PayloadBytes.idBytes;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.encryptedlan.contact.Contact;
import com.encryptedlan.contact.ContactService;
import com.encryptedlan.crypto.ChunkMetadata;
import com.encryptedlan.crypto.CryptoException;
import com.encryptedlan.crypto.CryptoServiceImpl;
import com.encryptedlan.crypto.Identity;
import com.encryptedlan.crypto.KeyPairManager;
import com.encryptedlan.crypto.RsaOaepKeyWrapper;
import com.encryptedlan.crypto.SessionKey;
import com.encryptedlan.crypto.TransferReplayGuard;
import com.encryptedlan.network.NetworkException;
import com.encryptedlan.network.NetworkServiceImp;
import com.encryptedlan.network.PeerConnection;
import com.encryptedlan.network.framing.Message;
import com.encryptedlan.network.framing.MessageType;
import com.encryptedlan.transfer.protocol.FinalAckAuthenticator;
import com.encryptedlan.transfer.protocol.TransferHeader;
import com.encryptedlan.transfer.protocol.TransferHeaderAuthenticator;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.spec.MGF1ParameterSpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import javax.crypto.SecretKey;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Real sockets on this computer and real crypto. Only the contacts are test doubles. */
@Timeout(30)
class IncomingConnectionHandlerTest {

    private static final int CHUNK = 65536;
    private static final long CONTACT_ID = 7;

    private static Identity sender;
    private static Identity recipient;
    private static Identity stranger;

    @TempDir
    Path folder;

    private final BlockingQueue<Transfer> events = new LinkedBlockingQueue<>();
    private final NetworkServiceImp receiverNetwork = new NetworkServiceImp();
    private final NetworkServiceImp senderNetwork = new NetworkServiceImp();
    private TransferServiceImpl service;
    private IncomingConnectionHandler handler;
    private int port;

    @BeforeAll
    static void createIdentities() throws Exception {
        KeyPairManager keys = new KeyPairManager();
        sender = new Identity(keys.generate());
        recipient = new Identity(keys.generate());
        stranger = new Identity(keys.generate());
    }

    @BeforeEach
    void start() throws Exception {
        service = new TransferServiceImpl();
        service.addListener(new TransferListener() {
            @Override
            public void onStatusChanged(Transfer transfer) {
                events.add(transfer);
            }

            @Override
            public void onProgress(Transfer transfer) {
            }

            @Override
            public void onError(Transfer transfer, String message) {
            }
        });
        handler = newHandler(service, IncomingConnectionHandler.DECISION_TIMEOUT,
                IncomingConnectionHandler.STALL_TIMEOUT);
        receiverNetwork.startListening(0, handler::handle);
        port = receiverNetwork.getListeningPort();
    }

    @AfterEach
    void stop() {
        receiverNetwork.stop();
        service.close();
        assertEquals(0, handler.openConnections());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 10, CHUNK, 3 * CHUNK + 5})
    void receivesFileAndSendsAckAfterPublication(int size) throws Exception {
        try (Sender peer = new Sender(size)) {
            Transfer offered = peer.offerAndWait();
            assertEquals(CONTACT_ID, offered.getContactId());
            assertEquals("photo.bin", offered.getFileName());

            service.acceptTransfer(peer.id, folder);
            assertArrayEquals(peer.codec.encodeAccept(peer.id), peer.expect(MessageType.TRANSFER_ACCEPT));
            peer.sendChunks();
            peer.send(MessageType.TRANSFER_COMPLETE, idBytes(peer.id));

            byte[] ack = peer.expect(MessageType.TRANSFER_ACK);
            assertArrayEquals(peer.content, Files.readAllBytes(folder.resolve("photo.bin")));
            assertTrue(peer.ack.verify(ack));
            awaitStatus(TransferStatus.COMPLETED);
        }
        assertOnlyFiles(1);
        waitUntil(() -> handler.openConnections() == 0);
    }

    @Test
    void receivesTwoFilesAtTheSameTime() throws Exception {
        Path other = Files.createDirectory(folder.resolve("other"));
        try (Sender first = new Sender(CHUNK + 1); Sender second = new Sender(20)) {
            first.offerAndWait();
            second.offerAndWait();
            service.acceptTransfer(first.id, folder);
            service.acceptTransfer(second.id, other);
            first.expect(MessageType.TRANSFER_ACCEPT);
            second.expect(MessageType.TRANSFER_ACCEPT);
            first.sendChunk(0);
            second.sendChunk(0);
            second.send(MessageType.TRANSFER_COMPLETE, idBytes(second.id));
            assertTrue(second.ack.verify(second.expect(MessageType.TRANSFER_ACK)));
            first.sendChunk(1);
            first.send(MessageType.TRANSFER_COMPLETE, idBytes(first.id));
            assertTrue(first.ack.verify(first.expect(MessageType.TRANSFER_ACK)));
            assertArrayEquals(first.content, Files.readAllBytes(folder.resolve("photo.bin")));
            assertArrayEquals(second.content, Files.readAllBytes(other.resolve("photo.bin")));
        }
    }

    @Test
    void tellsSenderWhenUserRejects() throws Exception {
        try (Sender peer = new Sender(10)) {
            peer.offerAndWait();
            service.rejectTransfer(peer.id);
            assertEquals(ReceivePayloadCodec.REJECT_BY_USER, codeOf(peer.expect(MessageType.TRANSFER_REJECT)));
            awaitStatus(TransferStatus.REJECTED);
        }
    }

    @Test
    void tellsSenderWhenUserCancels() throws Exception {
        try (Sender peer = new Sender(2 * CHUNK)) {
            peer.acceptInto(folder);
            peer.sendChunk(0);
            service.cancelTransfer(peer.id);
            assertEquals(ReceivePayloadCodec.ERROR_CANCELLED, codeOf(peer.expect(MessageType.TRANSFER_ERROR)));
            awaitStatus(TransferStatus.CANCELLED);
        }
        assertOnlyFiles(0);
    }

    @ParameterizedTest
    @ValueSource(ints = {ReceivePayloadCodec.ERROR_CANCELLED, ReceivePayloadCodec.ERROR_FILE})
    void followsErrorSentBySender(int code) throws Exception {
        try (Sender peer = new Sender(2 * CHUNK)) {
            peer.acceptInto(folder);
            peer.sendChunk(0);
            peer.send(MessageType.TRANSFER_ERROR, peer.codec.encodeError(peer.id, code, ""));
            awaitStatus(code == ReceivePayloadCodec.ERROR_CANCELLED
                    ? TransferStatus.CANCELLED : TransferStatus.FAILED);
            assertNull(peer.connection.receive());
        }
        assertOnlyFiles(0);
    }

    @Test
    void refusesModifiedChunk() throws Exception {
        try (Sender peer = new Sender(10)) {
            peer.acceptInto(folder);
            byte[] payload = peer.chunkPayload(0);
            payload[payload.length - 1] ^= 1;
            peer.send(MessageType.FILE_CHUNK, payload);
            assertEquals(ReceivePayloadCodec.ERROR_DECRYPTION, codeOf(peer.expect(MessageType.TRANSFER_ERROR)));
            awaitStatus(TransferStatus.FAILED);
        }
        assertOnlyFiles(0);
    }

    @Test
    void refusesChunkOutOfOrder() throws Exception {
        try (Sender peer = new Sender(2 * CHUNK)) {
            peer.acceptInto(folder);
            byte[] first = peer.chunkPayload(0);
            byte[] second = peer.chunkPayload(1);
            assertNotNull(first);
            peer.send(MessageType.FILE_CHUNK, second);
            assertEquals(ReceivePayloadCodec.ERROR_INVALID_MESSAGE, codeOf(peer.expect(MessageType.TRANSFER_ERROR)));
            awaitStatus(TransferStatus.FAILED);
        }
        assertOnlyFiles(0);
    }

    @Test
    void refusesMalformedChunk() throws Exception {
        try (Sender peer = new Sender(10)) {
            peer.acceptInto(folder);
            peer.send(MessageType.FILE_CHUNK, new byte[3]);
            assertEquals(ReceivePayloadCodec.ERROR_INVALID_MESSAGE, codeOf(peer.expect(MessageType.TRANSFER_ERROR)));
            awaitStatus(TransferStatus.FAILED);
        }
        assertOnlyFiles(0);
    }

    @Test
    void refusesChunkBeforeAcceptance() throws Exception {
        try (Sender peer = new Sender(10)) {
            peer.offerAndWait();
            peer.sendChunk(0);
            assertEquals(ReceivePayloadCodec.ERROR_INVALID_MESSAGE, codeOf(peer.expect(MessageType.TRANSFER_ERROR)));
            awaitStatus(TransferStatus.FAILED);
        }
        assertOnlyFiles(0);
    }

    @Test
    void refusesCompleteWithMissingChunk() throws Exception {
        try (Sender peer = new Sender(2 * CHUNK)) {
            peer.acceptInto(folder);
            peer.sendChunk(0);
            peer.send(MessageType.TRANSFER_COMPLETE, idBytes(peer.id));
            peer.expect(MessageType.TRANSFER_ERROR);
            awaitStatus(TransferStatus.FAILED);
        }
        assertOnlyFiles(0);
    }

    @Test
    void refusesUnknownSenderWithoutShowingTheOffer() throws Exception {
        try (Sender peer = new Sender(10, stranger)) {
            peer.sendOffer();
            assertEquals(ReceivePayloadCodec.REJECT_INVALID_OFFER, codeOf(peer.expect(MessageType.TRANSFER_REJECT)));
        }
        assertTrue(events.isEmpty());
    }

    @Test
    void refusesReplayedOfferAndKeepsTheFirstTransfer() throws Exception {
        PeerConnection replay = senderNetwork.connect("127.0.0.1", port);
        try (Sender peer = new Sender(10); AutoCloseable closeReplay = replay::close) {
            peer.offerAndWait();
            replay.send(new Message(MessageType.TRANSFER_OFFER, peer.offer));
            Message answer = replay.receive();
            assertEquals(MessageType.TRANSFER_REJECT, answer.getType());
            assertEquals(ReceivePayloadCodec.REJECT_INVALID_OFFER, codeOf(answer.getPayload()));

            service.acceptTransfer(peer.id, folder);
            peer.expect(MessageType.TRANSFER_ACCEPT);
            peer.sendChunks();
            peer.send(MessageType.TRANSFER_COMPLETE, idBytes(peer.id));
            assertTrue(peer.ack.verify(peer.expect(MessageType.TRANSFER_ACK)));
        }
        assertOnlyFiles(1);
    }

    @Test
    void closesConnectionThatDoesNotStartWithAnOffer() throws Exception {
        PeerConnection peer = senderNetwork.connect("127.0.0.1", port);
        try (AutoCloseable closePeer = peer::close) {
            peer.send(new Message(MessageType.TRANSFER_COMPLETE, idBytes(UUID.randomUUID())));
            assertNull(peer.receive());
        }
        assertTrue(events.isEmpty());
    }

    @Test
    void failsTransferWhenSenderDisconnects() throws Exception {
        try (Sender peer = new Sender(2 * CHUNK)) {
            peer.acceptInto(folder);
            peer.sendChunk(0);
        }
        awaitStatus(TransferStatus.FAILED);
        assertOnlyFiles(0);
    }

    @Test
    void closingTheServiceTellsTheSenderAndClosesTheConnection() throws Exception {
        try (Sender peer = new Sender(2 * CHUNK)) {
            peer.acceptInto(folder);
            peer.sendChunk(0);
            receiverNetwork.stop();
            Thread closing = new Thread(service::close);
            closing.start();
            assertEquals(ReceivePayloadCodec.ERROR_CANCELLED, codeOf(peer.expect(MessageType.TRANSFER_ERROR)));
            peer.connection.close();
            closing.join();
            awaitStatus(TransferStatus.FAILED);
        }
        assertEquals(0, handler.openConnections());
        assertOnlyFiles(0);
    }

    @Test
    void waitsForTheUserLongerThanTheSocketTimeout() throws Exception {
        try (Sender peer = new Sender(10, sender, () -> connectTo(handler, 100))) {
            peer.offerAndWait();
            Thread.sleep(400);
            service.acceptTransfer(peer.id, folder);
            peer.expect(MessageType.TRANSFER_ACCEPT);
            peer.sendChunks();
            peer.send(MessageType.TRANSFER_COMPLETE, idBytes(peer.id));
            assertTrue(peer.ack.verify(peer.expect(MessageType.TRANSFER_ACK)));
        }
    }

    @Test
    void failsWhenSenderStopsSendingAfterAcceptance() throws Exception {
        IncomingConnectionHandler impatient =
                newHandler(service, Duration.ofSeconds(20), Duration.ofMillis(300));
        try (Sender peer = new Sender(10, sender, () -> connectTo(impatient, 100))) {
            peer.acceptInto(folder);
            awaitStatus(TransferStatus.FAILED);
        }
        assertOnlyFiles(0);
    }

    @Test
    void failsWhenAChunkArrivesTooSlowly() throws Exception {
        IncomingConnectionHandler impatient =
                newHandler(service, Duration.ofSeconds(20), Duration.ofMillis(400));
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
             Socket client = new Socket(server.getInetAddress(), server.getLocalPort())) {
            Socket accepted = server.accept();
            accepted.setSoTimeout(100);
            Sender peer = new Sender(10, sender, () -> {
                impatient.handle(new PeerConnection(accepted));
                return new PeerConnection(client);
            });
            peer.acceptInto(folder);

            // One byte before each read timeout, so no read ever times out.
            Thread slowChunk = new Thread(() -> sendSlowly(client, MessageType.FILE_CHUNK));
            slowChunk.start();
            awaitStatus(TransferStatus.FAILED);
            assertTrue(slowChunk.isAlive(), "The transfer only ended with the slow message");
            slowChunk.join();
        }
        assertOnlyFiles(0);
    }

    @Test
    void closesConnectionWhenTheOfferArrivesTooSlowly() throws Exception {
        IncomingConnectionHandler impatient =
                newHandler(service, Duration.ofSeconds(20), Duration.ofMillis(400));
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
             Socket client = new Socket(server.getInetAddress(), server.getLocalPort())) {
            Socket accepted = server.accept();
            accepted.setSoTimeout(100);
            impatient.handle(new PeerConnection(accepted));
            Thread slowOffer = new Thread(() -> sendSlowly(client, MessageType.TRANSFER_OFFER));
            slowOffer.start();
            waitUntil(() -> impatient.openConnections() == 0);
            assertTrue(slowOffer.isAlive(), "The connection only closed with the slow message");
            slowOffer.join();
        }
        assertTrue(events.isEmpty());
    }

    /** Sends the start of a long frame, one byte at a time, for at most five seconds. */
    private static void sendSlowly(Socket socket, MessageType type) {
        try {
            OutputStream output = socket.getOutputStream();
            output.write(type.getCode());
            output.write(new byte[] {0, 0, 4, 0});
            for (int i = 0; i < 500; i++) {
                output.write(0);
                Thread.sleep(10);
            }
        } catch (IOException closed) {
            // Expected: the receiver closed the connection.
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void failsWhenTheUserNeverDecides() throws Exception {
        IncomingConnectionHandler impatient =
                newHandler(service, Duration.ofMillis(250), Duration.ofSeconds(20));
        try (Sender peer = new Sender(10, sender, () -> connectTo(impatient, 100))) {
            peer.offerAndWait();
            awaitStatus(TransferStatus.FAILED);
            waitUntil(() -> impatient.openConnections() == 0);
        }
    }

    private static IncomingConnectionHandler newHandler(TransferServiceImpl service,
                                                       Duration decisionTimeout,
                                                       Duration stallTimeout) {
        IncomingOfferVerifier verifier = new IncomingOfferVerifier(contacts(), recipient,
                new TransferReplayGuard(Clock.systemUTC(), Duration.ofMinutes(5), 100),
                new CryptoServiceImpl());
        return new IncomingConnectionHandler(service, verifier, new TransferPayloadCodec(),
                decisionTimeout, stallTimeout);
    }

    /** Only the lookup used by the handler answers. The sender is the only contact. */
    private static ContactService contacts() {
        Contact contact = new Contact(CONTACT_ID, "Alice", sender.publicKey(), sender.fingerprint(),
                "127.0.0.1", 1);
        return (ContactService) Proxy.newProxyInstance(ContactService.class.getClassLoader(),
                new Class<?>[] {ContactService.class}, (proxy, method, args) -> {
                    if (!method.getName().equals("findByFingerprint")) {
                        throw new UnsupportedOperationException(method.getName());
                    }
                    return contact.fingerprint().equals(args[0]) ? Optional.of(contact) : Optional.empty();
                });
    }

    /** A connection whose receiving side has a short read timeout. */
    private static PeerConnection connectTo(IncomingConnectionHandler handler, int timeoutMillis)
            throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            Socket client = new Socket(server.getInetAddress(), server.getLocalPort());
            Socket accepted = server.accept();
            accepted.setSoTimeout(timeoutMillis);
            handler.handle(new PeerConnection(accepted));
            return new PeerConnection(client);
        }
    }

    private Transfer awaitStatus(TransferStatus status) throws InterruptedException {
        while (true) {
            Transfer event = events.poll(10, TimeUnit.SECONDS);
            assertNotNull(event, "No event with status " + status);
            if (event.getStatus() == status) {
                return event;
            }
        }
    }

    private static void waitUntil(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!condition.getAsBoolean()) {
            assertTrue(System.nanoTime() < deadline, "Condition was not met in time");
            Thread.sleep(10);
        }
    }

    private void assertOnlyFiles(int count) throws IOException {
        try (var files = Files.list(folder)) {
            assertEquals(count, files.count());
        }
    }

    /** The other computer: signs, encrypts and sends a file. */
    private final class Sender implements AutoCloseable {
        private final UUID id = UUID.randomUUID();
        private final TransferPayloadCodec codec = new TransferPayloadCodec();
        private final CryptoServiceImpl crypto = new CryptoServiceImpl();
        private final byte[] content;
        private final byte[] offer;
        private final FinalAckAuthenticator ack;
        private final PeerConnection connection;

        private Sender(int size) throws Exception {
            this(size, sender);
        }

        private Sender(int size, Identity identity) throws Exception {
            this(size, identity, () -> senderNetwork.connect("127.0.0.1", port));
        }

        private Sender(int size, Identity identity, Callable<PeerConnection> connect)
                throws Exception {
            content = new byte[size];
            new Random(size).nextBytes(content);
            SecretKey key = new SessionKey().getKey();
            byte[] wrapped = new RsaOaepKeyWrapper(new OAEPParameterSpec("SHA-256", "MGF1",
                    MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT))
                    .wrapKey(key, recipient.publicKey());
            TransferHeader header = new TransferHeader(id, "photo.bin", size, CHUNK,
                    Instant.ofEpochMilli(System.currentTimeMillis()), identity.fingerprint(),
                    recipient.fingerprint(), ChunkMetadata.generatePrefix(), wrapped);
            offer = TransferHeaderAuthenticator.sign(header, identity);
            ack = FinalAckAuthenticator.forSender(header, key);
            crypto.initContext(id, key, header.noncePrefix(), size, CHUNK);
            connection = connect.call();
        }

        private void send(MessageType type, byte[] payload) throws NetworkException {
            connection.send(new Message(type, payload));
        }

        private byte[] expect(MessageType type) throws NetworkException {
            Message message = connection.receive();
            assertNotNull(message, "Connection closed instead of " + type);
            assertEquals(type, message.getType());
            return message.getPayload();
        }

        private void sendOffer() throws NetworkException {
            send(MessageType.TRANSFER_OFFER, offer);
        }

        private Transfer offerAndWait() throws Exception {
            sendOffer();
            Transfer offered = awaitStatus(TransferStatus.AWAITING_ACCEPT);
            assertEquals(id, offered.getId());
            return offered;
        }

        private void acceptInto(Path destination) throws Exception {
            offerAndWait();
            service.acceptTransfer(id, destination);
            expect(MessageType.TRANSFER_ACCEPT);
        }

        private byte[] chunkPayload(int index) throws CryptoException {
            int start = index * CHUNK;
            byte[] encrypted = crypto.encryptChunk(id, index,
                    Arrays.copyOfRange(content, start, Math.min(start + CHUNK, content.length)));
            return codec.encodeChunk(id, index, encrypted);
        }

        private void sendChunk(int index) throws Exception {
            send(MessageType.FILE_CHUNK, chunkPayload(index));
        }

        private void sendChunks() throws Exception {
            for (int index = 0; index * CHUNK < content.length; index++) {
                sendChunk(index);
            }
        }

        @Override
        public void close() throws NetworkException {
            ack.close();
            crypto.removeContext(id);
            connection.close();
        }
    }
}
