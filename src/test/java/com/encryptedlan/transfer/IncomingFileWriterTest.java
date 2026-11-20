package com.encryptedlan.transfer;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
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
}