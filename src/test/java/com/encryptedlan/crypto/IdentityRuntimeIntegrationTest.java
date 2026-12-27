package com.encryptedlan.crypto;

import static org.junit.jupiter.api.Assertions.*;

import com.encryptedlan.contact.Contact;
import com.encryptedlan.contact.ContactService;
import com.encryptedlan.contact.ContactServiceImpl;
import com.encryptedlan.network.NetworkServiceImp;
import com.encryptedlan.persistence.ContactRepository;
import com.encryptedlan.persistence.Database;
import com.encryptedlan.persistence.TransferHistoryListener;
import com.encryptedlan.persistence.TransferRecordRepository;
import com.encryptedlan.transfer.Direction;
import com.encryptedlan.transfer.Transfer;
import com.encryptedlan.transfer.TransferListener;
import com.encryptedlan.transfer.TransferPayloadCodec;
import com.encryptedlan.transfer.TransferRuntime;
import com.encryptedlan.transfer.TransferStatus;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.PublicKey;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/** Verifies the disk identity / trusted key / runtime handoff without a JavaFX fixture. */
@Timeout(60)
class IdentityRuntimeIntegrationTest {
    @TempDir
    Path directory;

    @Test
    void reloadedIdentitiesAndExchangedPublicKeysTransferAndPersistHistory() throws Exception {
        KeyPairManager keys = new KeyPairManager();
        Identity alice = createThenReload(keys, "alice");
        Identity bob = createThenReload(keys, "bob");
        PublicKey alicePublic = exchangePublicKey(keys, alice, "alice.pub");
        PublicKey bobPublic = exchangePublicKey(keys, bob, "bob.pub");
        Database aliceDatabase = database("alice.db");
        Database bobDatabase = database("bob.db");
        ContactService aliceContacts = contacts(aliceDatabase);
        ContactService bobContacts = contacts(bobDatabase);
        TransferRecordRepository aliceHistory = new TransferRecordRepository(aliceDatabase);
        TransferRecordRepository bobHistory = new TransferRecordRepository(bobDatabase);
        Events aliceEvents = new Events();
        Events bobEvents = new Events();

        try (TransferRuntime sender = TransferRuntime.start(0, alice, aliceContacts,
                    new NetworkServiceImp(), new TransferPayloadCodec(),
                    List.of(new TransferHistoryListener(aliceHistory), aliceEvents));
             TransferRuntime receiver = TransferRuntime.start(0, bob, bobContacts,
                    new NetworkServiceImp(), new TransferPayloadCodec(),
                    List.of(new TransferHistoryListener(bobHistory), bobEvents))) {
            Contact recipient = aliceContacts.add("Bob", bobPublic, "127.0.0.1", receiver.listeningPort());
            Contact origin = bobContacts.add("Alice", alicePublic, "127.0.0.1", sender.listeningPort());
            // Reload from SQLite through fresh service objects, not an in-memory contact fixture.
            assertEquals(bob.fingerprint(), contacts(aliceDatabase)
                    .findById(recipient.id()).orElseThrow().fingerprint());
            assertEquals(alice.fingerprint(), contacts(bobDatabase)
                    .findById(origin.id()).orElseThrow().fingerprint());

            byte[] content = new byte[65536 + 13]; // A full chunk and a partial final chunk.
            new Random(7).nextBytes(content);
            Path source = Files.write(directory.resolve("fixture.bin"), content);
            Path inbox = Files.createDirectory(directory.resolve("inbox"));
            Transfer sent = sender.service().sendFile(source, recipient.id());
            Transfer offered = bobEvents.await(TransferStatus.AWAITING_ACCEPT);
            assertEquals(sent.getId(), offered.getId());
            receiver.service().acceptTransfer(offered.getId(), inbox);
            bobEvents.await(TransferStatus.COMPLETED);
            aliceEvents.await(TransferStatus.COMPLETED);

            assertEquals(-1L, Files.mismatch(source, inbox.resolve(source.getFileName())));
            assertHistory(aliceHistory, sent.getId(), recipient.id(), Direction.SEND, content.length);
            assertHistory(bobHistory, sent.getId(), origin.id(), Direction.RECEIVE, content.length);
        }
    }

    private Identity createThenReload(KeyPairManager keys, String name) throws Exception {
        Path file = directory.resolve(name + ".p12");
        char[] passphrase = UUID.randomUUID().toString().toCharArray();
        try {
            String expected = keys.createIdentity(file, passphrase).fingerprint();
            Identity reloaded = keys.loadIdentity(file, passphrase);
            assertEquals(expected, reloaded.fingerprint());
            return reloaded;
        } finally {
            Arrays.fill(passphrase, '\0');
        }
    }

    private PublicKey exchangePublicKey(KeyPairManager keys, Identity identity, String name)
            throws Exception {
        Path publicFile = directory.resolve(name);
        keys.savePublicKey(identity.publicKey(), publicFile);
        PublicKey imported = keys.loadPublicKey(publicFile);
        // Simulates the explicit, trusted-channel fingerprint comparison before contact approval.
        assertEquals(identity.fingerprint(), Fingerprint.of(imported));
        return imported;
    }

    private Database database(String name) throws Exception {
        Database database = new Database(directory.resolve(name));
        database.initialize();
        return database;
    }

    private static ContactService contacts(Database database) {
        return new ContactServiceImpl(new ContactRepository(database));
    }

    private static void assertHistory(TransferRecordRepository repository, UUID id, long contactId,
                                      Direction direction, long size) throws Exception {
        var records = repository.findAll();
        assertEquals(1, records.size());
        var record = records.get(0);
        assertEquals(id, record.transferId());
        assertEquals(Long.valueOf(contactId), record.contactId());
        assertEquals(direction, record.direction());
        assertEquals(TransferStatus.COMPLETED, record.status());
        assertEquals(size, record.fileSize());
        assertEquals(size, record.bytesDone());
        assertNotNull(record.completedAt());
    }

    private static final class Events implements TransferListener {
        private final BlockingQueue<Transfer> events = new LinkedBlockingQueue<>();

        @Override public void onStatusChanged(Transfer transfer) { events.add(transfer); }
        @Override public void onProgress(Transfer transfer) { }
        @Override public void onError(Transfer transfer, String message) { }

        Transfer await(TransferStatus expected) throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
            while (true) {
                long remaining = deadline - System.nanoTime();
                assertTrue(remaining > 0, "Transfer event deadline expired: " + expected);
                Transfer transfer = events.poll(remaining, TimeUnit.NANOSECONDS);
                assertNotNull(transfer, "Missing transfer event: " + expected);
                if (transfer.getStatus() == expected) {
                    return transfer;
                }
                assertFalse(transfer.getStatus().isTerminal(),
                        () -> "Unexpected terminal status: " + transfer.getStatus());
            }
        }
    }
}
