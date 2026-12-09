package io.nncdevel.utcp.file;

import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.exception.UtcpSecurityException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;

/**
 * Reads text files confined to a root directory, following the path validation rules of the specification's security
 * guide ({@code docs/security.md}, "Text Protocol Security"): paths are made absolute, symbolic links are resolved
 * first, the real path must lie inside the root, any resolution error refuses the read, and the size is bounded.
 */
final class RootConfinedFiles {

    private RootConfinedFiles() {
        throw new AssertionError();
    }

    /**
     * The result of a read.
     *
     * @param path the real path of the file that was read
     * @param text the file's text
     */
    record Content(Path path, String text) {
    }

    /**
     * Reads a UTF-8 text file inside a root directory.
     *
     * @param rootDir the root directory; relative file paths are resolved against it
     * @param filePath the file path, absolute or relative
     * @param maxBytes the maximum file size in bytes
     * @return the real path and the text
     * @throws UtcpSecurityException if the real path of the file is outside the real path of the root directory
     * @throws UtcpException if the path is invalid, the file does not exist, is not a regular file, is larger than
     *     {@code maxBytes}, is not valid UTF-8, or cannot be read
     */
    static Content read(Path rootDir, String filePath, int maxBytes) {
        Path root = realPath(rootDir, "The root directory");
        Path requested;
        try {
            requested = root.resolve(filePath);
        } catch (InvalidPathException e) {
            throw new UtcpException("Invalid file path '" + filePath + "': " + e.getMessage(), e);
        }
        // toRealPath resolves '..' and every symbolic link, so the check below sees where the file really is.
        Path real = realPath(requested, "The file '" + filePath + "'");
        if (!real.startsWith(root)) {
            throw new UtcpSecurityException("The file '" + filePath + "' is outside the root directory " + root);
        }
        if (!Files.isRegularFile(real, LinkOption.NOFOLLOW_LINKS)) {
            throw new UtcpException("The file '" + filePath + "' is not a regular file");
        }
        return new Content(real, decode(filePath, readBounded(real, filePath, maxBytes)));
    }

    private static Path realPath(Path path, String what) {
        try {
            return path.toRealPath();
        } catch (NoSuchFileException e) {
            throw new UtcpException(what + " does not exist", e);
        } catch (IOException e) {
            throw new UtcpException(what + " cannot be resolved: " + e.getMessage(), e);
        }
    }

    private static byte[] readBounded(Path real, String filePath, int maxBytes) {
        // NOFOLLOW_LINKS refuses a link swapped in for the checked file after the check. Reading at most one byte past
        // the limit bounds memory even when the file grows after its size could have been checked.
        try (InputStream in = Files.newInputStream(real, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = in.readNBytes(maxBytes + 1);
            if (bytes.length > maxBytes) {
                throw new UtcpException("The file '" + filePath + "' is larger than " + maxBytes + " bytes");
            }
            return bytes;
        } catch (IOException e) {
            throw new UtcpException("The file '" + filePath + "' cannot be read: " + e.getMessage(), e);
        }
    }

    private static String decode(String filePath, byte[] bytes) {
        try {
            // A fresh decoder reports malformed input instead of replacing it, so corrupt files fail visibly.
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            throw new UtcpException("The file '" + filePath + "' is not valid UTF-8", e);
        }
    }
}
