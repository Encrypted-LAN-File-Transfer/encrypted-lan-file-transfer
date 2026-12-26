package com.encryptedlan.transfer;

import static com.encryptedlan.transfer.TestPayloadCodec.codeOf;
import static com.encryptedlan.transfer.TestPayloadCodec.idBytes;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.encryptedlan.contact.Contact;
import com.encryptedlan.contact.ContactService;
import com.encryptedlan.crypto.CryptoServiceImpl;
import com.encryptedlan.crypto.Identity;
import com.encryptedlan.crypto.KeyPairManager;
import com.encryptedlan.crypto.TransferReplayGuard;
import com.encryptedlan.network.NetworkException;
import com.encryptedlan.network.NetworkService;
import com.encryptedlan.network.NetworkServiceImp;
import com.encryptedlan.network.PeerConnection;
import com.encryptedlan.network.framing.Message;
import com.encryptedlan.network.framing.MessageType;
import com.encryptedlan.transfer.IncomingOfferVerifier.VerifiedOffer;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Proxy;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Real sockets on this computer and real crypto. Only the M2 codec and contacts are test doubles. */
@Timeout(30)
class OutgoingFileSenderTest {

    private static final int CHUNK = OutgoingTransfer.CHUNK_SIZE;
    private static final long BOB = 5;
    private static final long ALICE = 7;

    private static Identity alice;
    private static Identity bob;

    @TempDir
    Path folder;

    private final TestPayloadCodec codec = new TestPayloadCodec();
    private final NetworkServiceImp aliceNetwork = new NetworkServiceImp();
    private final NetworkServiceImp bobNetwork = new NetworkServiceImp();
    private final TransferServiceImpl aliceService = new TransferServiceImpl();
    private final Recorder aliceEvents = new Recorder();
    private Path inbox;
    private OutgoingFileSender sender;

    @BeforeAll
    static void createIdentities() throws Exception {
        KeyPairManager keys = new KeyPairManager();
        alice = new Identity(keys.generate());
        bob = new Identity(keys.generate());
    }

    @BeforeEach
    void start() throws IOException {
        inbox = Files.createDirectory(folder.resolve("inbox"));
        aliceService.addListener(aliceEvents);
    }

    @AfterEach
    void stop() throws Exception {
        bobNetwork.stop();
        aliceService.close();
        if (sender != null) {
            waitUntil(() -> sender.openConnections() == 0);
        }
    }

    // Alice's sender with Bob's real receiver.

    @ParameterizedTest
    @ValueSource(ints = {0, 10, CHUNK, 3 * CHUNK + 5, 80 * CHUNK + 1})
    void sendsFileToRealReceiver(int size) throws Exception {
        try (Receiver receiver = new Receiver()) {
            Path file = newFile(size);
            Transfer transfer = aliceService.sendFile(file, BOB);
            assertEquals(TransferStatus.PENDING, transfer.getStatus());
            assertEquals(BOB, transfer.getContactId());

            Transfer offer = receiver.events.await(TransferStatus.AWAITING_ACCEPT);
            assertEquals(transfer.getId(), offer.getId());
            assertEquals("photo.bin", offer.getFileName());
            assertEquals(ALICE, offer.getContactId());
            receiver.service.acceptTransfer(offer.getId(), inbox);

            Transfer sent = aliceEvents.await(TransferStatus.COMPLETED);
            assertEquals(size, sent.getBytesDone());
            assertArrayEquals(Files.readAllBytes(file), Files.readAllBytes(inbox.resolve("photo.bin")));
            receiver.events.await(TransferStatus.COMPLETED);
        }
        assertEquals(List.of(TransferStatus.PENDING, TransferStatus.AWAITING_ACCEPT,
                TransferStatus.IN_PROGRESS, TransferStatus.COMPLETED), aliceEvents.statuses());
    }

    @Test
    void sendsTwoFilesAtTheSameTime() throws Exception {
        try (Receiver receiver = new Receiver()) {
            Path file = newFile(20 * CHUNK);
            aliceService.sendFile(file, BOB);
            aliceService.sendFile(file, BOB);
            for (int i = 0; i < 2; i++) {
                Transfer offer = receiver.events.await(TransferStatus.AWAITING_ACCEPT);
                receiver.service.acceptTransfer(offer.getId(), inbox);
            }
            aliceEvents.await(TransferStatus.COMPLETED);
            aliceEvents.await(TransferStatus.COMPLETED);
            assertArrayEquals(Files.readAllBytes(file), Files.readAllBytes(inbox.resolve("photo.bin")));
            assertArrayEquals(Files.readAllBytes(file), Files.readAllBytes(inbox.resolve("photo (1).bin")));
        }
    }

    @Test
    void endsWhenReceiverRejects() throws Exception {
        try (Receiver receiver = new Receiver()) {
            aliceService.sendFile(newFile(10), BOB);
            receiver.service.rejectTransfer(receiver.events.await(TransferStatus.AWAITING_ACCEPT).getId());
            aliceEvents.await(TransferStatus.REJECTED);
        }
    }

    @Test
    void cancelByReceiverStopsTheSender() throws Exception {
        try (Receiver receiver = new Receiver()) {
            aliceService.sendFile(newFile(400 * CHUNK), BOB);
            UUID id = receiver.events.await(TransferStatus.AWAITING_ACCEPT).getId();
            receiver.service.acceptTransfer(id, inbox);
            receiver.events.firstProgress.await();
            receiver.service.cancelTransfer(id);
            aliceEvents.await(TransferStatus.CANCELLED);
        }
        assertInboxEmpty();
    }

    @Test
    void cancelBySenderStopsTheReceiver() throws Exception {
        try (Receiver receiver = new Receiver()) {
            UUID id = aliceService.sendFile(newFile(400 * CHUNK), BOB).getId();
            receiver.events.await(TransferStatus.AWAITING_ACCEPT);
            receiver.service.acceptTransfer(id, inbox);
            aliceEvents.firstProgress.await();
            aliceService.cancelTransfer(id);
            aliceEvents.await(TransferStatus.CANCELLED);
            receiver.events.await(TransferStatus.CANCELLED);
        }
        assertInboxEmpty();
    }

    @Test
    void cancelBeforeTheAnswerRemovesTheOffer() throws Exception {
        try (Receiver receiver = new Receiver()) {
            UUID id = aliceService.sendFile(newFile(10), BOB).getId();
            receiver.events.await(TransferStatus.AWAITING_ACCEPT);
            aliceEvents.await(TransferStatus.AWAITING_ACCEPT);
            aliceService.cancelTransfer(id);
            receiver.events.await(TransferStatus.CANCELLED);
        }
    }

    @Test
    void closingTheSenderEndsTheTransferOnBothSides() throws Exception {
        try (Receiver receiver = new Receiver()) {
            aliceService.sendFile(newFile(10), BOB);
            receiver.events.await(TransferStatus.AWAITING_ACCEPT);
            aliceEvents.await(TransferStatus.AWAITING_ACCEPT);
            aliceService.close();
            aliceEvents.await(TransferStatus.FAILED);
            receiver.events.await(TransferStatus.CANCELLED);
        }
    }

    @Test
    void receiverRefusesSenderThatIsNotAContact() throws Exception {
        Identity stranger = new Identity(new KeyPairManager().generate());
        try (Receiver receiver = new Receiver()) {
            sender = newSender(aliceNetwork, stranger, receiver.port);
            aliceService.sendFile(newFile(10), BOB);
            aliceEvents.await(TransferStatus.FAILED);
            assertTrue(receiver.events.statuses().isEmpty());
        }
    }

    // Alice's sender with a receiver that the test controls.

    @Test
    void refusesFalseAck() throws Exception {
        try (ManualReceiver receiver = new ManualReceiver()) {
            aliceService.sendFile(newFile(10), BOB);
            receiver.acceptAndReadFile(1);
            byte[] ack = receiver.offer.ack().createAfterPublication();
            ack[ack.length - 1] ^= 1;
            receiver.send(MessageType.TRANSFER_ACK, ack);
            assertEquals(ReceivePayloadCodec.ERROR_INVALID_MESSAGE,
                    codeOf(receiver.expect(MessageType.TRANSFER_ERROR)));
            aliceEvents.await(TransferStatus.FAILED);
        }
    }

    @Test
    void refusesAckBeforeTheEndOfTheFile() throws Exception {
        try (ManualReceiver receiver = new ManualReceiver()) {
            aliceService.sendFile(newFile(10), BOB);
            receiver.readOffer();
            receiver.send(MessageType.TRANSFER_ACK, receiver.offer.ack().createAfterPublication());
            assertEquals(ReceivePayloadCodec.ERROR_INVALID_MESSAGE,
                    codeOf(receiver.expect(MessageType.TRANSFER_ERROR)));
            aliceEvents.await(TransferStatus.FAILED);
        }
    }

    @Test
    void refusesAcceptForAnotherTransfer() throws Exception {
        try (ManualReceiver receiver = new ManualReceiver()) {
            aliceService.sendFile(newFile(10), BOB);
            receiver.readOffer();
            receiver.send(MessageType.TRANSFER_ACCEPT, idBytes(UUID.randomUUID()));
            receiver.expect(MessageType.TRANSFER_ERROR);
            aliceEvents.await(TransferStatus.FAILED);
        }
    }

    @Test
    void failsWhenReceiverDisconnectsBeforeTheAck() throws Exception {
        try (ManualReceiver receiver = new ManualReceiver()) {
            aliceService.sendFile(newFile(10), BOB);
            receiver.acceptAndReadFile(1);
        }
        aliceEvents.await(TransferStatus.FAILED);
    }

    @Test
    void failsWhenReceiverReportsAnError() throws Exception {
        try (ManualReceiver receiver = new ManualReceiver()) {
            UUID id = aliceService.sendFile(newFile(10), BOB).getId();
            receiver.acceptAndReadFile(1);
            receiver.send(MessageType.TRANSFER_ERROR,
                    codec.encodeError(id, ReceivePayloadCodec.ERROR_FILE, ""));
            aliceEvents.await(TransferStatus.FAILED);
        }
    }

    @Test
    void tellsReceiverWhenTheFileChanged() throws Exception {
        try (ManualReceiver receiver = new ManualReceiver()) {
            Path file = newFile(10);
            aliceService.sendFile(file, BOB);
            receiver.readOffer();
            Files.write(file, new byte[3]);
            receiver.send(MessageType.TRANSFER_ACCEPT, idBytes(receiver.offer.header().transferId()));
            assertEquals(ReceivePayloadCodec.ERROR_FILE, codeOf(receiver.expect(MessageType.TRANSFER_ERROR)));
            aliceEvents.await(TransferStatus.FAILED);
        }
    }

    @Test
    void waitsForTheAnswerLongerThanTheSocketTimeout() throws Exception {
        try (ManualReceiver receiver = new ManualReceiver()) {
            sender = newSender(shortReads(), alice, receiver.port());
            aliceService.sendFile(newFile(10), BOB);
            receiver.readOffer();
            Thread.sleep(300);
            receiver.send(MessageType.TRANSFER_ACCEPT, idBytes(receiver.offer.header().transferId()));
            receiver.expect(MessageType.FILE_CHUNK);
            receiver.expect(MessageType.TRANSFER_COMPLETE);
            Thread.sleep(300);
            receiver.send(MessageType.TRANSFER_ACK, receiver.offer.ack().createAfterPublication());
            aliceEvents.await(TransferStatus.COMPLETED);
        }
    }

    @Test
    void failsWithoutAnAnswer() throws Exception {
        try (ManualReceiver receiver = new ManualReceiver()) {
            sender = newSender(shortReads(), alice, receiver.port(),
                    Duration.ofMillis(200), Duration.ofSeconds(20));
            aliceService.sendFile(newFile(10), BOB);
            aliceEvents.await(TransferStatus.FAILED);
        }
    }

    @Test
    void failsWhenTheReceiverStopsReading() throws Exception {
        try (ManualReceiver receiver = new ManualReceiver()) {
            sender = newSender(shortReads(), alice, receiver.port(),
                    Duration.ofSeconds(20), Duration.ofMillis(300));
            aliceService.sendFile(newFile(400 * CHUNK), BOB);
            receiver.readOffer();
            receiver.send(MessageType.TRANSFER_ACCEPT, idBytes(receiver.offer.header().transferId()));
            // Nothing is read from here on, so the socket buffers fill up.
            aliceEvents.await(TransferStatus.FAILED);
            waitUntil(() -> sender.openConnections() == 0);
        }
    }

    @Test
    void failsWhenTheAckArrivesTooSlowly() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            sender = newSender(shortReads(), alice, server.getLocalPort(),
                    Duration.ofSeconds(20), Duration.ofMillis(400));
            UUID id = aliceService.sendFile(newFile(10), BOB).getId();
            try (Socket socket = server.accept()) {
                PeerConnection receiver = new PeerConnection(socket);
                receiver.receive();
                receiver.send(new Message(MessageType.TRANSFER_ACCEPT, idBytes(id)));
                assertEquals(MessageType.FILE_CHUNK, receiver.receive().getType());
                assertEquals(MessageType.TRANSFER_COMPLETE, receiver.receive().getType());

                // One byte before each read timeout, so no read ever times out.
                Thread slowAck = new Thread(() -> sendSlowly(socket));
                slowAck.start();
                aliceEvents.await(TransferStatus.FAILED);
                assertTrue(slowAck.isAlive(), "The transfer only ended with the slow message");
                slowAck.join();
            }
        }
    }

    /** Sends the start of a long ACK frame, one byte at a time, for at most five seconds. */
    private static void sendSlowly(Socket socket) {
        try {
            OutputStream output = socket.getOutputStream();
            output.write(MessageType.TRANSFER_ACK.getCode());
            output.write(new byte[] {0, 0, 4, 0});
            for (int i = 0; i < 500; i++) {
                output.write(0);
                Thread.sleep(10);
            }
        } catch (IOException closed) {
            // Expected: the sender closed the connection.
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // Without any receiver.

    @Test
    void failsWhenContactIsOffline() throws Exception {
        int freePort;
        try (ServerSocket socket = new ServerSocket(0)) {
            freePort = socket.getLocalPort();
        }
        sender = newSender(aliceNetwork, alice, freePort);
        aliceService.sendFile(newFile(10), BOB);
        aliceEvents.await(TransferStatus.FAILED);
        assertEquals("Could not connect to the contact", aliceEvents.errors.poll(10, TimeUnit.SECONDS));
    }

    @Test
    void cancelsWhileConnecting() throws Exception {
        CountDownLatch connecting = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        sender = newSender(new FakeNetwork() {
            @Override
            public PeerConnection connect(String host, int port) throws NetworkException {
                connecting.countDown();
                try {
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                throw new NetworkException("Too late");
            }
        }, alice, 1);
        UUID id = aliceService.sendFile(newFile(10), BOB).getId();
        connecting.await();
        aliceService.cancelTransfer(id);
        aliceEvents.await(TransferStatus.CANCELLED);
        release.countDown();
        waitUntil(() -> sender.openConnections() == 0);
        assertEquals(List.of(TransferStatus.PENDING, TransferStatus.CANCELLED), aliceEvents.statuses());
    }

    @Test
    void refusesUnknownContactMissingFileAndMissingSetup() throws Exception {
        Path file = newFile(10);
        assertThrows(TransferException.class, () -> aliceService.sendFile(file, BOB));
        sender = newSender(aliceNetwork, alice, 1);
        assertThrows(TransferException.class, () -> aliceService.sendFile(file, 99));
        assertThrows(TransferException.class, () -> aliceService.sendFile(file, 0));
        assertThrows(TransferException.class, () -> aliceService.sendFile(folder.resolve("missing"), BOB));
        assertThrows(TransferException.class, () -> aliceService.sendFile(folder, BOB));
        aliceService.close();
        assertThrows(TransferException.class, () -> aliceService.sendFile(file, BOB));
        assertTrue(aliceEvents.statuses().isEmpty());
        // On Windows this fails if a refused call kept the file open.
        Files.delete(file);
    }

    @Test
    void senderCannotAcceptOrRejectItsOwnOffer() throws Exception {
        try (ManualReceiver receiver = new ManualReceiver()) {
            UUID id = aliceService.sendFile(newFile(10), BOB).getId();
            aliceEvents.await(TransferStatus.AWAITING_ACCEPT);
            assertThrows(TransferException.class, () -> aliceService.acceptTransfer(id, inbox));
            assertThrows(TransferException.class, () -> aliceService.rejectTransfer(id));
            aliceService.cancelTransfer(id);
        }
    }

    private Path newFile(int size) throws IOException {
        byte[] content = new byte[size];
        new Random(size).nextBytes(content);
        return Files.write(folder.resolve("photo.bin"), content);
    }

    private void assertInboxEmpty() throws IOException {
        try (var files = Files.list(inbox)) {
            assertEquals(0, files.count());
        }
    }

    private OutgoingFileSender newSender(NetworkService network, Identity identity, int port) {
        return newSender(network, identity, port, OutgoingFileSender.ANSWER_TIMEOUT,
                OutgoingFileSender.STALL_TIMEOUT);
    }

    private OutgoingFileSender newSender(NetworkService network, Identity identity, int port,
                                         Duration answerTimeout, Duration stallTimeout) {
        return new OutgoingFileSender(aliceService, network, contacts(BOB, bob, port),
                new OutgoingOfferSigner(identity, new CryptoServiceImpl()), codec,
                answerTimeout, stallTimeout);
    }

    private static IncomingOfferVerifier newVerifier() {
        return new IncomingOfferVerifier(contacts(ALICE, alice, 1), bob,
                new TransferReplayGuard(Clock.systemUTC(), Duration.ofMinutes(5), 100),
                new CryptoServiceImpl());
    }

    /** An address book with one contact. Only the two lookups used by M7 answer. */
    private static ContactService contacts(long id, Identity identity, int port) {
        Contact contact = new Contact(id, "Contact", identity.publicKey(), identity.fingerprint(),
                "127.0.0.1", port);
        return (ContactService) Proxy.newProxyInstance(ContactService.class.getClassLoader(),
                new Class<?>[] {ContactService.class}, (proxy, method, args) -> {
                    boolean found = switch (method.getName()) {
                        case "findById" -> args[0].equals(id);
                        case "findByFingerprint" -> args[0].equals(contact.fingerprint());
                        default -> throw new UnsupportedOperationException(method.getName());
                    };
                    return found ? Optional.of(contact) : Optional.empty();
                });
    }

    /** Real sockets with a read timeout of 50 ms instead of 30 s. */
    private static NetworkService shortReads() {
        return new FakeNetwork() {
            @Override
            public PeerConnection connect(String host, int port) throws NetworkException {
                try {
                    Socket socket = new Socket(host, port);
                    socket.setSoTimeout(50);
                    return new PeerConnection(socket);
                } catch (IOException e) {
                    throw new NetworkException("Could not connect", e);
                }
            }
        };
    }

    private abstract static class FakeNetwork implements NetworkService {
        @Override
        public void startListening(int port, Consumer<PeerConnection> onIncoming) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int getListeningPort() {
            throw new UnsupportedOperationException();
        }

        @Override
        public void stop() {
        }
    }

    private static void waitUntil(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!condition.getAsBoolean()) {
            assertTrue(System.nanoTime() < deadline, "Condition was not met in time");
            Thread.sleep(10);
        }
    }

    private static final class Recorder implements TransferListener {
        private final BlockingQueue<Transfer> queue = new LinkedBlockingQueue<>();
        private final BlockingQueue<String> errors = new LinkedBlockingQueue<>();
        private final List<TransferStatus> all = new ArrayList<>();
        private final CountDownLatch firstProgress = new CountDownLatch(1);

        @Override
        public void onStatusChanged(Transfer transfer) {
            synchronized (all) {
                all.add(transfer.getStatus());
            }
            queue.add(transfer);
        }

        @Override
        public void onProgress(Transfer transfer) {
            firstProgress.countDown();
        }

        @Override
        public void onError(Transfer transfer, String message) {
            errors.add(message);
        }

        private List<TransferStatus> statuses() {
            synchronized (all) {
                return List.copyOf(all);
            }
        }

        private Transfer await(TransferStatus status) throws InterruptedException {
            while (true) {
                Transfer event = queue.poll(15, TimeUnit.SECONDS);
                assertNotNull(event, "No event with status " + status);
                if (event.getStatus() == status) {
                    return event;
                }
            }
        }
    }

    /** Bob's application: the real service and the real connection handler. */
    private final class Receiver implements AutoCloseable {
        private final TransferServiceImpl service = new TransferServiceImpl();
        private final Recorder events = new Recorder();
        private final int port;

        private Receiver() throws NetworkException {
            service.addListener(events);
            IncomingConnectionHandler handler =
                    new IncomingConnectionHandler(service, newVerifier(), codec);
            bobNetwork.startListening(0, handler::handle);
            port = bobNetwork.getListeningPort();
            sender = newSender(aliceNetwork, alice, port);
        }

        @Override
        public void close() {
            bobNetwork.stop();
            service.close();
        }
    }

    /** Bob's side of the protocol, one message at a time. */
    private final class ManualReceiver implements AutoCloseable {
        private final BlockingQueue<PeerConnection> incoming = new LinkedBlockingQueue<>();
        private PeerConnection connection;
        private VerifiedOffer offer;

        private ManualReceiver() throws NetworkException {
            bobNetwork.startListening(0, incoming::add);
            sender = newSender(aliceNetwork, alice, port());
        }

        private int port() {
            return bobNetwork.getListeningPort();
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

        private void readOffer() throws Exception {
            connection = incoming.poll(10, TimeUnit.SECONDS);
            assertNotNull(connection, "No connection");
            offer = newVerifier().verify(expect(MessageType.TRANSFER_OFFER));
        }

        private void acceptAndReadFile(int chunks) throws Exception {
            readOffer();
            send(MessageType.TRANSFER_ACCEPT, idBytes(offer.header().transferId()));
            for (int i = 0; i < chunks; i++) {
                expect(MessageType.FILE_CHUNK);
            }
            expect(MessageType.TRANSFER_COMPLETE);
        }

        @Override
        public void close() throws NetworkException {
            if (offer != null) {
                offer.close();
            }
            if (connection != null) {
                connection.close();
            }
            for (PeerConnection unused : incoming) {
                unused.close();
            }
        }
    }
}
