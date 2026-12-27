package com.encryptedlan.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class SafeFileNameTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "report.pdf",
            "photo 2026.jpg",
            "archive.tar.gz",
            "noextension",
            ".gitignore",
            "a..b",
            "résumé.docx",
            "文件.txt",
            "folder-\uD83D\uDCC1.txt",
            "CONSOLE.txt",
            "COM10.txt"
    })
    void acceptsOrdinaryNames(String name) {
        assertEquals(name, SafeFileName.validate(name));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
            ".",
            "..",
            "../secret.txt",
            "..\\secret.txt",
            "../../etc/passwd",
            "sub/file.txt",
            "sub\\file.txt",
            "/etc/passwd",
            "C:\\Windows\\win.ini",
            "C:file.txt",
            "file.txt:stream",
            "bad|name",
            "what?.txt",
            "star*.txt",
            "a<b>.txt",
            "quote\".txt",
            "nul\0byte.txt",
            "new\nline.txt",
            "tab\there.txt",
            " leading.txt",
            "trailing ",
            "trailingdot.",
            "CON",
            "con",
            "NUL.txt",
            "Aux.tar.gz",
            "COM1",
            "LPT9.log",
            "CON .txt",
            "COM¹",
            "COM².txt",
            "COM³",
            "LPT¹.log",
            "LPT²",
            "LPT³",
            "file\u202Efdp.exe",
            "file\u200E.txt",
            "file\u2067.txt",
            "file\u061C.txt",
            "broken-\uD83D.txt",
            "broken-\uDCC1.txt"
    })
    void rejectsUnsafeNames(String name) {
        assertThrows(TransferException.class, () -> SafeFileName.validate(name));
    }

    @Test
    void rejectsMalformedNameBeforeStagingBytes(@TempDir Path directory) throws IOException {
        assertThrows(TransferException.class, () -> {
            try (var ignored = new IncomingFileWriter(directory, "bad-\uD83D.txt", 0)) {
                // Opening this writer must fail before the temporary file can be created.
            }
        });
        try (var files = Files.list(directory)) {
            assertEquals(0, files.count());
        }
    }

    @Test
    void rejectsNamesLongerThan255Bytes() {
        String tooLong = "a".repeat(SafeFileName.MAX_NAME_BYTES + 1);
        assertThrows(TransferException.class, () -> SafeFileName.validate(tooLong));
    }

    @Test
    void acceptsNameOfExactly255Bytes() {
        String limit = "a".repeat(SafeFileName.MAX_NAME_BYTES);
        assertEquals(limit, SafeFileName.validate(limit));
    }

    @Test
    void countsBytesNotCharacters() {
        // 128 two-byte characters = 256 bytes, but only 128 chars.
        String name = "é".repeat(128);
        assertThrows(TransferException.class, () -> SafeFileName.validate(name));
    }

    @Test
    void normalizesToNfc() {
        String decomposed = "e\u0301.txt";   // "e" + combining acute
        assertEquals("\u00e9.txt", SafeFileName.validate(decomposed));
    }

    @Test
    void resolvesInsideTheDestinationDirectory(@TempDir Path dir) {
        Path target = SafeFileName.resolveInside(dir, "report.pdf");

        assertEquals(dir.toAbsolutePath().normalize(), target.getParent());
        assertEquals("report.pdf", target.getFileName().toString());
    }

    @Test
    void neverResolvesOutsideTheDestinationDirectory(@TempDir Path dir) {
        assertThrows(TransferException.class,
                () -> SafeFileName.resolveInside(dir, "../escape.txt"));
        assertThrows(TransferException.class,
                () -> SafeFileName.resolveInside(dir, ".."));
    }

    @Test
    void addsNumericSuffixWhenFileExists(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve("report.pdf"), "existing");

        Path first = SafeFileName.resolveInside(dir, "report.pdf");
        assertEquals("report (1).pdf", first.getFileName().toString());

        Files.writeString(first, "second");

        Path second = SafeFileName.resolveInside(dir, "report.pdf");
        assertEquals("report (2).pdf", second.getFileName().toString());
    }

    @Test
    void suffixGoesBeforeTheLastExtensionOnly(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve("archive.tar.gz"), "x");

        Path target = SafeFileName.resolveInside(dir, "archive.tar.gz");
        assertEquals("archive.tar (1).gz", target.getFileName().toString());
    }

    @Test
    void suffixWorksForNamesWithoutExtension(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve("README"), "x");
        Files.writeString(dir.resolve(".env"), "x");

        assertEquals("README (1)",
                SafeFileName.resolveInside(dir, "README").getFileName().toString());
        assertEquals(".env (1)",
                SafeFileName.resolveInside(dir, ".env").getFileName().toString());
    }

    @Test
    void neverReturnsAnExistingFile(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve("a.txt"), "x");
        Files.writeString(dir.resolve("a (1).txt"), "x");

        Path target = SafeFileName.resolveInside(dir, "a.txt");

        assertTrue(Files.notExists(target));
        assertEquals("a (2).txt", target.getFileName().toString());
    }

    @Test
    void shortensStemWhenSuffixWouldExceedLimit(@TempDir Path dir) throws IOException {
        String name = "a".repeat(SafeFileName.MAX_NAME_BYTES - 4) + ".txt";
        Files.writeString(dir.resolve(name), "existing");

        Path target = SafeFileName.resolveInside(dir, name);
        String result = target.getFileName().toString();

        assertTrue(result.getBytes(StandardCharsets.UTF_8).length <= SafeFileName.MAX_NAME_BYTES);
        assertEquals("a".repeat(247) + " (1).txt", result);
        assertTrue(Files.notExists(target));
    }

    @Test
    void shortensMultibyteStemAtCodePointBoundary(@TempDir Path dir) throws IOException {
        String name = "é".repeat(125) + ".txt"; // 254 UTF-8 bytes
        Files.writeString(dir.resolve(name), "existing");

        String result = SafeFileName.resolveInside(dir, name).getFileName().toString();
        assertEquals("é".repeat(123) + " (1).txt", result);
        assertTrue(result.getBytes(StandardCharsets.UTF_8).length <= SafeFileName.MAX_NAME_BYTES);
    }

    @Test
    void danglingSymlinkCountsAsTaken(@TempDir Path dir) throws IOException {
        try {
            Files.createSymbolicLink(dir.resolve("a.txt"), dir.resolve("missing"));
        } catch (UnsupportedOperationException | IOException | SecurityException e) {
            Assumptions.assumeTrue(false, "Symbolic links unavailable: " + e);
        }
        assertEquals("a (1).txt",
                SafeFileName.resolveInside(dir, "a.txt").getFileName().toString());
    }

    @Test
    void rejectsNullDirectory() {
        assertThrows(TransferException.class,
                () -> SafeFileName.resolveInside(null, "a.txt"));
    }
}
