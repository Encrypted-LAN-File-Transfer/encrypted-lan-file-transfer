package com.encryptedlan.transfer;

import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.Locale;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * Validates file names received from a remote peer and turns them into
 * safe local paths.
 *
 * <p>A remote file name is untrusted input. It must never be able to
 * leave the destination directory, overwrite an existing file, or use a
 * name that the operating system treats specially.</p>
 *
 * <p>Unsafe remote names are rejected, not silently sanitized. When a safe
 * name is already taken, a numbered suffix is added and the stem may be
 * shortened to respect the byte limit. This class only selects a path;
 * the receiving code must prevent overwrites when publishing the file.</p>
 *
 * <p>Utility class: it has no state and cannot be instantiated.</p>
 */
public final class SafeFileName {

    /** Maximum length of a file name, in UTF-8 bytes. */
    public static final int MAX_NAME_BYTES = 255;

    /** Upper bound on the numeric suffix tried when a name already exists. */
    private static final int MAX_SUFFIX = 1000;

    /** Characters forbidden by Windows (":" also opens alternate data streams). */
    private static final String FORBIDDEN_CHARS = "<>:\"|?*";

    /** Windows device names, reserved with or without an extension. */
    private static final Set<String> RESERVED_NAMES = Set.of(
            "CON", "PRN", "AUX", "NUL",
            "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
            "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9",
            "COM¹", "COM²", "COM³", "LPT¹", "LPT²", "LPT³");

    private SafeFileName() {
    }

    /**
     * Validates a file name received from a remote peer, including its UTF-8 encoding.
     *
     * @param remoteName the name announced by the peer
     * @return the validated name, normalized to Unicode NFC
     * @throws TransferException if the name is unsafe
     */
    public static String validate(String remoteName) {

        if (remoteName == null || remoteName.isEmpty()) {
            throw new TransferException("File name is empty");
        }

        String name = Normalizer.normalize(remoteName, Normalizer.Form.NFC);

        int encodedSize;
        try {
            encodedSize = StandardCharsets.UTF_8.newEncoder()
                    .encode(CharBuffer.wrap(name)).remaining();
        } catch (CharacterCodingException malformedName) {
            throw new TransferException("File name contains malformed Unicode", malformedName);
        }
        if (encodedSize > MAX_NAME_BYTES) {
            throw new TransferException(
                    "File name is longer than " + MAX_NAME_BYTES + " bytes");
        }

        if (name.equals(".") || name.equals("..")) {
            throw new TransferException("File name is a relative path component");
        }

        if (name.endsWith(".") || name.endsWith(" ") || name.startsWith(" ")) {
            // Windows silently strips these, which changes the final name.
            throw new TransferException(
                    "File name must not start with a space or end with a space or dot");
        }

        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);

            if (c == '/' || c == '\\') {
                throw new TransferException("File name contains a path separator");
            }
            if (Character.isISOControl(c)) {
                throw new TransferException("File name contains a control character");
            }
            if (isBidiControl(c)) {
                throw new TransferException("File name contains a bidirectional control character");
            }
            if (FORBIDDEN_CHARS.indexOf(c) >= 0) {
                throw new TransferException(
                        "File name contains a forbidden character: " + c);
            }
        }

        if (isReservedDeviceName(name)) {
            throw new TransferException("File name is a reserved device name");
        }

        return name;
    }

    /**
     * Returns a path for the validated name inside {@code directory}, adding a
     * numeric suffix ("report (1).pdf") if the name is already taken.
     *
     * <p>The destination directory may itself be a user-selected symbolic
     * link. This method checks the lexical parent, not the real path.</p>
     *
     * <p>This method only <em>chooses</em> a path. Another process can create
     * the file afterwards, so the caller must use an operation that claims
     * the final name without replacing an existing entry.</p>
     *
     * @param directory   the destination directory chosen by the user
     * @param remoteName  the name announced by the peer (validated here)
     * @return an absolute, normalized path located directly inside {@code directory}
     * @throws TransferException if the name is unsafe, the resulting path would
     *                           leave the directory, or no free name was found
     */
    public static Path resolveInside(Path directory, String remoteName) {
        return candidatesInside(directory, remoteName)
                .filter(candidate -> !exists(candidate))
                .findFirst()
                .orElseThrow(() -> new TransferException("No free file name found for: " + remoteName));
    }

    /** Provides candidate paths in order without making any availability checks. */
    static Stream<Path> candidatesInside(Path directory, String remoteName) {
        if (directory == null) {
            throw new TransferException("Destination directory is null");
        }

        String name = validate(remoteName);
        Path base = directory.toAbsolutePath().normalize();
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name;
        String extension = dot > 0 ? name.substring(dot) : "";

        Stream<Path> alternatives = IntStream.rangeClosed(1, MAX_SUFFIX)
                .mapToObj(index -> numbered(stem, index, extension))
                .takeWhile(numbered -> numbered != null)
                .map(numbered -> place(base, validate(numbered)));
        return Stream.concat(Stream.of(place(base, name)), alternatives);
    }

    /** Builds a suffix while retaining complete Unicode code points only. */
    private static String numbered(String stem, int index, String extension) {
        String suffix = " (" + index + ")" + extension;
        int budget = MAX_NAME_BYTES - suffix.getBytes(StandardCharsets.UTF_8).length;
        if (budget <= 0) {
            return null;
        }

        StringBuilder prefix = new StringBuilder();
        int used = 0;
        for (int offset = 0; offset < stem.length(); ) {
            int codePoint = stem.codePointAt(offset);
            int bytes = new String(Character.toChars(codePoint))
                    .getBytes(StandardCharsets.UTF_8).length;
            if (used + bytes > budget) {
                break;
            }
            prefix.appendCodePoint(codePoint);
            used += bytes;
            offset += Character.charCount(codePoint);
        }
        return prefix.length() == 0 ? null : prefix + suffix;
    }

    private static boolean isBidiControl(char c) {
        // Includes LRM/RLM, embedding/override controls, isolates and ALM.
        return c == '\u200E' || c == '\u200F' || c == '\u061C'
                || (c >= '\u202A' && c <= '\u202E')
                || (c >= '\u2066' && c <= '\u2069');
    }

    private static Path place(Path base, String name) {

        Path candidate = base.resolve(name).normalize();

        // Defence in depth: validate() already rejects separators and "..".
        if (!base.equals(candidate.getParent())) {
            throw new TransferException("File name would leave the destination directory");
        }
        return candidate;
    }

    private static boolean exists(Path path) {
        // NOFOLLOW_LINKS: a dangling symbolic link still counts as taken.
        return Files.exists(path, LinkOption.NOFOLLOW_LINKS);
    }

    private static boolean isReservedDeviceName(String name) {

        int dot = name.indexOf('.');
        String stem = dot >= 0 ? name.substring(0, dot) : name;

        // Windows ignores trailing spaces before the extension ("CON .txt").
        return RESERVED_NAMES.contains(stem.stripTrailing().toUpperCase(Locale.ROOT));
    }
}
