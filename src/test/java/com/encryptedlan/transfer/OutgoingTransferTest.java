package com.encryptedlan.transfer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class OutgoingTransferTest {

    private static final int CHUNK = OutgoingTransfer.CHUNK_SIZE;

    @TempDir
    Path directory;

    @ParameterizedTest
    @ValueSource(ints = {0, 1, CHUNK - 1, CHUNK, CHUNK + 1, 3 * CHUNK + 7})
    void sentChunksRebuildTheSameFileOnTheReceivingSide(int size) throws IOException {
        byte[] content = new byte[size];
        new Random(size).nextBytes(content);
        Path received = Files.createDirectory(directory.resolve("received"));
        List<Integer> sizes = new ArrayList<>();

        try (var outgoing = new OutgoingTransfer(file(content), 7L)) {
            Transfer sent = outgoing.getTransfer();
            assertEquals(Direction.SEND, sent.getDirection());
            assertEquals(7L, sent.getContactId());
            assertEquals(size, sent.getTotalBytes());
            outgoing.offered();
            outgoing.accepted();

            Transfer offer = Transfer.incoming(sent.getId(), sent.getFileName(), size);
            offer.moveTo(TransferStatus.AWAITING_ACCEPT);
            try (var incoming = new IncomingTransfer(offer, received)) {
                for (var chunk = outgoing.nextChunk(); chunk.isPresent(); chunk = outgoing.nextChunk()) {
                    incoming.receiveChunk(chunk.get().index(), chunk.get().data());
                    sizes.add(chunk.get().data().length);
                    outgoing.chunkSent(chunk.get().index());
                }
                assertArrayEquals(content, Files.readAllBytes(incoming.finish()));
            }
            assertEquals(TransferStatus.IN_PROGRESS, sent.getStatus());

            outgoing.confirmed();

            assertEquals(TransferStatus.COMPLETED, sent.getStatus());
            assertEquals(size, sent.getBytesDone());
        }
        assertEquals((size + CHUNK - 1) / CHUNK, sizes.size());
        assertTrue(sizes.stream().limit(Math.max(0, sizes.size() - 1)).allMatch(s -> s == CHUNK));
    }

    @Test
    void countsAChunkOnlyAfterItWasSent() throws IOException {
        try (var outgoing = started(new byte[] {1, 2})) {
            assertThrows(IllegalStateException.class, () -> outgoing.chunkSent(0));
            outgoing.nextChunk();

            assertEquals(0, outgoing.getTransfer().getBytesDone());
            assertThrows(IllegalStateException.class, outgoing::nextChunk);
            assertThrows(IllegalStateException.class, () -> outgoing.chunkSent(1));

            outgoing.chunkSent(0);
            assertEquals(2, outgoing.getTransfer().getBytesDone());
            assertThrows(IllegalStateException.class, () -> outgoing.chunkSent(0));
        }
    }

    @Test
    void refusesConfirmationBeforeTheEndOfTheFile() throws IOException {
        try (var outgoing = started(new byte[] {1})) {
            assertThrows(IllegalStateException.class, outgoing::confirmed);
            outgoing.nextChunk();
            assertThrows(IllegalStateException.class, outgoing::confirmed);
            outgoing.chunkSent(0);
            assertThrows(IllegalStateException.class, outgoing::confirmed);
            assertEquals(Optional.empty(), outgoing.nextChunk());

            outgoing.confirmed();
            assertEquals(TransferStatus.COMPLETED, outgoing.getTransfer().getStatus());
        }
    }

    @Test
    void sendsNothingBeforeThePeerAccepts() throws IOException {
        try (var outgoing = new OutgoingTransfer(file(new byte[] {1}), null)) {
            assertThrows(IllegalStateException.class, outgoing::nextChunk);
            outgoing.offered();
            assertThrows(IllegalStateException.class, outgoing::nextChunk);

            outgoing.rejected();
            assertEquals(TransferStatus.REJECTED, outgoing.getTransfer().getStatus());
            assertThrows(IllegalStateException.class, outgoing::accepted);
        }
    }

    @Test
    void cancellationWinsOverAChunkBeingSent() throws IOException {
        try (var outgoing = started(new byte[] {1})) {
            outgoing.nextChunk();
            outgoing.cancel();

            assertThrows(IllegalStateException.class, () -> outgoing.chunkSent(0));
            assertThrows(IllegalStateException.class, outgoing::nextChunk);
            assertEquals(TransferStatus.CANCELLED, outgoing.getTransfer().getStatus());
            assertEquals(0, outgoing.getTransfer().getBytesDone());
        }
    }

    @Test
    void failsWhenTheFileGrowsDuringTheTransfer() throws IOException {
        Path source = file(new byte[] {1});
        try (var outgoing = started(source)) {
            Files.write(source, new byte[] {2}, StandardOpenOption.APPEND);
            outgoing.nextChunk();
            outgoing.chunkSent(0);

            assertThrows(IOException.class, outgoing::nextChunk);
            assertEquals(TransferStatus.FAILED, outgoing.getTransfer().getStatus());
        }
    }

    @Test
    void failsWhenTheFileShrinksDuringTheTransfer() throws IOException {
        Path source = file(new byte[] {1, 2});
        try (var outgoing = started(source)) {
            Files.write(source, new byte[] {1});

            assertThrows(IOException.class, outgoing::nextChunk);
            assertEquals(TransferStatus.FAILED, outgoing.getTransfer().getStatus());
        }
    }

    @Test
    void closingAnUnfinishedTransferFailsItAndReleasesTheFile() throws IOException {
        Path source = file(new byte[] {1});
        var outgoing = started(source);
        outgoing.close();
        outgoing.close();

        assertEquals(TransferStatus.FAILED, outgoing.getTransfer().getStatus());
        assertNotNull(outgoing.getTransfer().getCompletedAt());
        Files.delete(source);
    }

    @Test
    void refusesMissingFilesAndFolders() {
        assertThrows(IOException.class,
                () -> new OutgoingTransfer(directory.resolve("missing"), null));
        assertThrows(IOException.class, () -> new OutgoingTransfer(directory, null));
    }

    private OutgoingTransfer started(byte[] content) throws IOException {
        return started(file(content));
    }

    private static OutgoingTransfer started(Path source) throws IOException {
        var outgoing = new OutgoingTransfer(source, null);
        outgoing.offered();
        outgoing.accepted();
        return outgoing;
    }

    private Path file(byte[] content) throws IOException {
        return Files.write(directory.resolve("source.bin"), content);
    }
}
