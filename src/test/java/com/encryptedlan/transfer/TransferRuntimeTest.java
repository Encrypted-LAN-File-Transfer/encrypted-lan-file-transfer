package com.encryptedlan.transfer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.encryptedlan.contact.Contact;
import com.encryptedlan.contact.ContactService;
import com.encryptedlan.contact.ContactServiceImpl;
import com.encryptedlan.crypto.Identity;
import com.encryptedlan.crypto.KeyPairManager;
import com.encryptedlan.network.NetworkException;
import com.encryptedlan.network.NetworkServiceImp;
import com.encryptedlan.persistence.ContactRepository;
import com.encryptedlan.persistence.Database;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

@Timeout(30)
class TransferRuntimeTest {

    private static Identity alice;
    private static Identity bob;

    @TempDir
    Path folder;

    @BeforeAll
    static void createIdentities() throws Exception {
        KeyPairManager keys = new KeyPairManager();
        alice = new Identity(keys.generate());
        bob = new Identity(keys.generate());
    }

    @Test
    void sendsFilesInBothDirections() throws Exception {
        ContactService aliceContacts = contacts("alice.db");
        ContactService bobContacts = contacts("bob.db");
        Events aliceEvents = new Events();
        Events bobEvents = new Events();
        try (TransferRuntime aliceApp = start(0, alice, aliceContacts, aliceEvents);
             TransferRuntime bobApp = start(0, bob, bobContacts, bobEvents)) {
            Contact toBob = add(aliceContacts, "Bob", bob, bobApp.listeningPort());
            Contact toAlice = add(bobContacts, "Alice", alice, aliceApp.listeningPort());

            exchange(aliceApp, aliceEvents, toBob, bobApp, bobEvents, "one.bin");
            exchange(bobApp, bobEvents, toAlice, aliceApp, aliceEvents, "two.bin");
        }
    }

    @Test
    void reportsAnOccupiedPort() throws Exception {
        Events events = new Events();
        try (ServerSocket occupied = new ServerSocket(0)) {
            assertThrows(NetworkException.class,
                    () -> start(occupied.getLocalPort(), alice, contacts("alice.db"), events));
        }
    }

    @Test
    void closingFailsAWaitingTransferAndFreesThePort() throws Exception {
        ContactService aliceContacts = contacts("alice.db");
        ContactService bobContacts = contacts("bob.db");
        Events aliceEvents = new Events();
        Events bobEvents = new Events();
        TransferRuntime aliceApp = start(0, alice, aliceContacts, aliceEvents);
        int port = aliceApp.listeningPort();
        try (TransferRuntime bobApp = start(0, bob, bobContacts, bobEvents)) {
            Contact toBob = add(aliceContacts, "Bob", bob, bobApp.listeningPort());
            add(bobContacts, "Alice", alice, port);
            aliceApp.service().sendFile(newFile("one.bin"), toBob.id());
            bobEvents.await(TransferStatus.AWAITING_ACCEPT);

            aliceApp.close();

            aliceEvents.await(TransferStatus.FAILED);
            bobEvents.await(TransferStatus.CANCELLED);
        } finally {
            aliceApp.close();
        }
        start(port, alice, aliceContacts, aliceEvents).close();
    }

    private void exchange(TransferRuntime from, Events fromEvents, Contact contact,
                          TransferRuntime to, Events toEvents, String name) throws Exception {
        Path file = newFile(name);
        Path inbox = Files.createDirectory(folder.resolve("inbox-" + name));
        Transfer sent = from.service().sendFile(file, contact.id());
        Transfer offer = toEvents.await(TransferStatus.AWAITING_ACCEPT);
        assertEquals(sent.getId(), offer.getId());
        to.service().acceptTransfer(offer.getId(), inbox);
        toEvents.await(TransferStatus.COMPLETED);
        fromEvents.await(TransferStatus.COMPLETED);
        assertArrayEquals(Files.readAllBytes(file), Files.readAllBytes(inbox.resolve(name)));
    }

    private static TransferRuntime start(int port, Identity identity, ContactService contacts,
                                         Events events) throws NetworkException {
        return TransferRuntime.start(port, identity, contacts, new NetworkServiceImp(),
                new TransferPayloadCodec(), List.of(events));
    }

    private ContactService contacts(String name) throws Exception {
        Database database = new Database(folder.resolve(name));
        database.initialize();
        return new ContactServiceImpl(new ContactRepository(database));
    }

    private static Contact add(ContactService contacts, String alias, Identity identity, int port) {
        return contacts.add(alias, identity.publicKey(), "127.0.0.1", port);
    }

    private Path newFile(String name) throws Exception {
        byte[] content = new byte[3 * OutgoingTransfer.CHUNK_SIZE + 5];
        new Random(content.length).nextBytes(content);
        return Files.write(folder.resolve(name), content);
    }

    private static final class Events implements TransferListener {
        private final BlockingQueue<Transfer> queue = new LinkedBlockingQueue<>();

        @Override
        public void onStatusChanged(Transfer transfer) {
            queue.add(transfer);
        }

        @Override
        public void onProgress(Transfer transfer) {
        }

        @Override
        public void onError(Transfer transfer, String message) {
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
}
