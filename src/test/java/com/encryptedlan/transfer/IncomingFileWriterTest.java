package com.encryptedlan.transfer;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class IncomingFileWriterTest {

    @TempDir
    Path directory;

    @Test
    void publishesCompleteFile() throws IOException {
        byte[] content = {65, 66, 67};
        Path received;

        try (IncomingFileWriter writer =
                     new IncomingFileWriter(directory, "exemple.txt", content.length)) {
            writer.write(content);
            received = writer.finish();
            try (var files = Files.list(directory)) {
                assertEquals(List.of(received), files.toList());
            }
        }

        assertEquals("exemple.txt", received.getFileName().toString());
        assertArrayEquals(content, Files.readAllBytes(received));
        try (var files = Files.list(directory)) {
            assertEquals(1, files.count());
        }
    }

    @Test
    void removesTemporaryFileWhenReceptionIsIncomplete() throws IOException {
        try (IncomingFileWriter writer =
                     new IncomingFileWriter(directory, "exemple.txt", 3)) {
            writer.write(new byte[] {65});
            assertThrows(IOException.class, writer::finish);
        }

        try (var files = Files.list(directory)) {
            assertEquals(0, files.count());
        }
    }

    @Test
    void preservesExistingFileWithSameName() throws IOException {
        Path existing = directory.resolve("exemple.txt");
        Files.writeString(existing, "Ancien contenu");
        Path received;

        try (IncomingFileWriter writer =
                     new IncomingFileWriter(directory, "exemple.txt", 1)) {
            writer.write(new byte[] {65});
            received = writer.finish();
        }

        assertNotEquals(existing.toRealPath(), received.toRealPath());
        assertEquals("Ancien contenu", Files.readString(existing));
        assertArrayEquals(new byte[] {65}, Files.readAllBytes(received));
    }

    @Test
    void publishesConcurrentReceivesUnderDistinctNames() throws Exception {
        var readyToPublish = new CyclicBarrier(2);
        try (var first = new IncomingFileWriter(directory, "same.txt", 1);
             var second = new IncomingFileWriter(directory, "same.txt", 1);
             var executor = Executors.newFixedThreadPool(2)) {
            first.write(new byte[] {65});
            second.write(new byte[] {66});

            var firstPublish = executor.submit(() -> {
                readyToPublish.await(5, TimeUnit.SECONDS);
                return first.finish();
            });
            var secondPublish = executor.submit(() -> {
                readyToPublish.await(5, TimeUnit.SECONDS);
                return second.finish();
            });
            Path firstFile = firstPublish.get(10, TimeUnit.SECONDS);
            Path secondFile = secondPublish.get(10, TimeUnit.SECONDS);

            assertNotEquals(firstFile, secondFile);
            assertArrayEquals(new byte[] {65}, Files.readAllBytes(firstFile));
            assertArrayEquals(new byte[] {66}, Files.readAllBytes(secondFile));
            try (var files = Files.list(directory)) {
                assertEquals(List.of("same (1).txt", "same.txt"), files
                        .map(path -> path.getFileName().toString()).sorted().toList());
            }
        }
    }

    @Test
    void choosesAnotherNameWhenTheTargetIsADanglingSymlink() throws IOException {
        Path existing = directory.resolve("same.txt");
        Path missing = directory.resolve("missing");
        try {
            Files.createSymbolicLink(existing, missing);
        } catch (UnsupportedOperationException | IOException | SecurityException unavailable) {
            Assumptions.assumeTrue(false, "Symbolic links unavailable: " + unavailable);
        }

        try (var writer = new IncomingFileWriter(directory, "same.txt", 1)) {
            writer.write(new byte[] {65});
            Path received = writer.finish();
            assertEquals("same (1).txt", received.getFileName().toString());
            assertArrayEquals(new byte[] {65}, Files.readAllBytes(received));
            assertEquals(missing, Files.readSymbolicLink(existing));
            assertFalse(Files.exists(missing));
        }
    }
}
