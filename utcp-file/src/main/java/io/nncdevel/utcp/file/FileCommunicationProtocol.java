package io.nncdevel.utcp.file;

import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.data.UtcpManual;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.exception.UtcpSecurityException;
import io.nncdevel.utcp.exception.UtcpSerializerValidationException;
import io.nncdevel.utcp.json.JsonCodec;
import io.nncdevel.utcp.openapi.OpenApiConverter;
import io.nncdevel.utcp.registry.UtcpRegistry;
import io.nncdevel.utcp.spi.CommunicationProtocol;
import io.nncdevel.utcp.spi.ResponseCap;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * The {@code file} protocol: reads a manual from the file of a {@link FileCallTemplate}, and returns a file's text when
 * a tool with a file call template is called.
 *
 * <p>
 * Files must lie inside {@link UtcpClient#rootDir()}: a relative path is resolved against it, symbolic links are
 * resolved first, and a file whose real path is outside the root is refused with a {@link UtcpSecurityException}. Where
 * the platform provides a {@link SecureDirectoryStream}, the checked real path is then opened one directory at a time
 * from an open handle of the root, refusing symbolic links, so a directory or link swapped in by another process after
 * the check cannot lead the read outside the root; the read fails instead. Where the platform does not provide one (the
 * JDK on Windows, for example), the file is opened by its real path without following a link in its last component, and
 * a parent directory swapped between the check and the open is not detected. Files are read as UTF-8 and may not exceed
 * a size limit. A manual file must have the extension {@code .json} (read as JSON) or {@code .yaml} / {@code .yml}
 * (read as YAML). A document with the top-level field {@code openapi} or {@code swagger} is converted with
 * {@link OpenApiConverter}; any other document must be a UTCP manual. The protocol keeps no state, so one instance is
 * shared by every client.
 *
 * @since 0.1.0
 */
public final class FileCommunicationProtocol implements CommunicationProtocol {

    private final UtcpRegistry registry;
    private final int maxFileSize;

    /**
     * Creates the protocol with the default size limit, {@link ResponseCap#MAX_BUFFERED_BYTES}.
     *
     * @param registry the registry that converts manuals and generated call templates, and whose
     *     {@link UtcpRegistry#jsonCodec()} parses the files; must not be {@code null}
     * @throws NullPointerException if {@code registry} is {@code null}
     */
    public FileCommunicationProtocol(UtcpRegistry registry) {
        this(registry, ResponseCap.MAX_BUFFERED_BYTES);
    }

    /**
     * Creates the protocol with a size limit.
     *
     * @param registry the registry that converts manuals and generated call templates, and whose
     *     {@link UtcpRegistry#jsonCodec()} parses the files; must not be {@code null}
     * @param maxFileSize the maximum size of a file in bytes; must be positive and less than {@link Integer#MAX_VALUE}
     * @throws NullPointerException if {@code registry} is {@code null}
     * @throws IllegalArgumentException if {@code maxFileSize} is out of range
     */
    public FileCommunicationProtocol(UtcpRegistry registry, int maxFileSize) {
        this.registry = Objects.requireNonNull(registry, "registry");
        if (maxFileSize <= 0 || maxFileSize == Integer.MAX_VALUE) {
            throw new IllegalArgumentException("maxFileSize must be positive and less than Integer.MAX_VALUE: "
                    + maxFileSize);
        }
        this.maxFileSize = maxFileSize;
    }

    /**
     * Reads the manual from the template's file.
     *
     * @param caller the client, whose root directory confines the file
     * @param manualCallTemplate the call template; must be a {@link FileCallTemplate}
     * @return the manual, or a failed result when the file is outside the root directory, cannot be read, has an
     * unsupported extension, cannot be parsed, is not a valid manual, or cannot be converted from OpenAPI
     * @throws IllegalArgumentException if the template is not a {@link FileCallTemplate}
     */
    @Override
    public RegisterManualResult registerManual(UtcpClient caller, CallTemplate manualCallTemplate) {
        FileCallTemplate template = fileTemplate(manualCallTemplate);
        try {
            return RegisterManualResult.success(template, toManual(caller.rootDir(), template));
        } catch (UtcpException | IllegalArgumentException e) {
            return RegisterManualResult.failure(template, List.of("Cannot read the file manual '" + template.name()
                    + "': " + e.getMessage()));
        }
    }

    /**
     * Does nothing: the protocol holds no resources per manual.
     *
     * @param caller the client
     * @param manualCallTemplate the call template
     */
    @Override
    public void deregisterManual(UtcpClient caller, CallTemplate manualCallTemplate) {
        // Nothing was acquired at registration.
    }

    /**
     * Returns the text of the tool's file.
     *
     * @param caller the client, whose root directory confines the file
     * @param toolName the tool name
     * @param toolArgs the arguments; ignored
     * @param toolCallTemplate the call template; must be a {@link FileCallTemplate}
     * @return the file's text
     * @throws IllegalArgumentException if the template is not a {@link FileCallTemplate}
     * @throws UtcpSecurityException if the file is outside the root directory
     * @throws UtcpException if the file does not exist, is not a regular file, is too large, is not valid UTF-8, or
     *     cannot be read
     */
    @Override
    public Object callTool(UtcpClient caller, String toolName, Map<String, ?> toolArgs,
            CallTemplate toolCallTemplate) {
        return readConfined(caller.rootDir(), fileTemplate(toolCallTemplate).filePath());
    }

    /**
     * Returns the text of the tool's file as a stream of one element.
     *
     * @param caller the client, whose root directory confines the file
     * @param toolName the tool name
     * @param toolArgs the arguments; ignored
     * @param toolCallTemplate the call template; must be a {@link FileCallTemplate}
     * @return a stream with the file's text
     * @throws IllegalArgumentException if the template is not a {@link FileCallTemplate}
     * @throws UtcpSecurityException if the file is outside the root directory
     * @throws UtcpException if the file cannot be read, as for {@link #callTool}
     */
    @Override
    public ToolStream callToolStreaming(UtcpClient caller, String toolName, Map<String, ?> toolArgs,
            CallTemplate toolCallTemplate) {
        return ToolStream.of(List.of(callTool(caller, toolName, toolArgs, toolCallTemplate)));
    }

    private UtcpManual toManual(Path rootDir, FileCallTemplate template) {
        Path root = realPath(rootDir, "The root directory");
        Path real = confinedRealPath(root, template.filePath());
        Function<String, Map<String, Object>> parser = manualParser(real);
        Map<String, Object> document = parser.apply(readConfined(root, real, template.filePath()));
        if (!OpenApiConverter.isOpenApiDocument(document)) {
            return registry.manualFromMap(document);
        }
        // No specification URL: a file: URL would turn relative server URLs into file URLs that the HTTP protocol
        // cannot call, so relative servers are left relative and fail when called.
        return OpenApiConverter.builder(document, registry).callTemplateName(template.name()).authTools(template
                .authTools()).build().convert();
    }

    /** Chooses the parser by the extension of the real file name, before the file is read. */
    private Function<String, Map<String, Object>> manualParser(Path real) {
        JsonCodec codec = registry.jsonCodec();
        String name = Objects.toString(real.getFileName(), "").toLowerCase(Locale.ROOT);
        if (name.endsWith(".json")) {
            return codec::parseJsonObject;
        }
        if (name.endsWith(".yaml") || name.endsWith(".yml")) {
            return codec::parseYamlObject;
        }
        // The security guide asks to validate file extensions; only the formats a manual can have are read.
        throw new UtcpSerializerValidationException("The manual file must have the extension .json, .yaml or .yml: "
                + real.getFileName());
    }

    /**
     * Returns the real path of a regular file inside the root directory, following the path validation rules of the
     * security guide ({@code docs/security.md}, "Text Protocol Security"): the path is made absolute, symbolic links
     * are resolved first, the real path must lie inside the root, and any resolution error refuses the file.
     *
     * @param root the real path of the root directory
     * @throws UtcpSecurityException if the real path is outside the root directory
     * @throws UtcpException if the path is invalid, or the file does not exist or is not a regular file
     */
    private static Path confinedRealPath(Path root, String filePath) {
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
        // Checked before opening: opening a named pipe would block until another process writes to it.
        if (!Files.isRegularFile(real, LinkOption.NOFOLLOW_LINKS)) {
            throw new UtcpException("The file '" + filePath + "' is not a regular file");
        }
        return real;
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

    /** Checks a file path against the root directory and reads the file. */
    private String readConfined(Path rootDir, String filePath) {
        Path root = realPath(rootDir, "The root directory");
        return readConfined(root, confinedRealPath(root, filePath), filePath);
    }

    /**
     * Reads a checked file as strict UTF-8, refusing it when it is larger than the size limit.
     *
     * @param root the real path of the root directory
     * @param real the real path of the file, inside the root
     * @param filePath the path as configured, for messages
     * @throws UtcpException if the file is too large, is not valid UTF-8, or cannot be read, including when a component
     *     of its path was replaced by a symbolic link after the check
     */
    private String readConfined(Path root, Path real, String filePath) {
        byte[] bytes;
        try (DirectoryStream<Path> rootStream = Files.newDirectoryStream(root)) {
            if (rootStream instanceof SecureDirectoryStream<Path> rootHandle) {
                bytes = readBelow(rootHandle, root.relativize(real));
            } else {
                bytes = readLimited(Files.newInputStream(real, LinkOption.NOFOLLOW_LINKS));
            }
        } catch (IOException e) {
            throw new UtcpException("The file '" + filePath + "' cannot be read: " + e.getMessage(), e);
        }
        return decode(bytes, filePath);
    }

    /**
     * Opens each component of a relative path from the open directory without following symbolic links, so that what is
     * read is the checked file even when a directory on the path was swapped after the check.
     */
    private byte[] readBelow(SecureDirectoryStream<Path> directory, Path relative) throws IOException {
        Path first = relative.getName(0);
        if (relative.getNameCount() > 1) {
            try (SecureDirectoryStream<Path> child = directory.newDirectoryStream(first, LinkOption.NOFOLLOW_LINKS)) {
                return readBelow(child, relative.subpath(1, relative.getNameCount()));
            }
        }
        // The regular-file check is not repeated relative to the handle: only a race can reach it, so no test could
        // cover it, and what it guards against (a named pipe swapped in, which blocks the open) stays inside the root.
        return readLimited(Channels.newInputStream(directory.newByteChannel(first, Set.of(StandardOpenOption.READ,
                LinkOption.NOFOLLOW_LINKS))));
    }

    /**
     * Reads at most one byte past the limit, which bounds memory even when the file grows after its size could have
     * been checked.
     */
    private byte[] readLimited(InputStream stream) throws IOException {
        try (InputStream in = stream) {
            return in.readNBytes(maxFileSize + 1);
        }
    }

    /**
     * Decodes file content as strict UTF-8.
     *
     * @throws UtcpException if the content is larger than the limit or is not valid UTF-8
     */
    private String decode(byte[] bytes, String filePath) {
        if (bytes.length > maxFileSize) {
            throw new UtcpException("The file '" + filePath + "' is larger than " + maxFileSize + " bytes");
        }
        try {
            // A fresh decoder reports malformed input instead of replacing it, so corrupt files fail visibly.
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            throw new UtcpException("The file '" + filePath + "' is not valid UTF-8", e);
        }
    }

    private static FileCallTemplate fileTemplate(CallTemplate callTemplate) {
        if (callTemplate instanceof FileCallTemplate file) {
            return file;
        }
        throw new IllegalArgumentException("The file protocol requires a FileCallTemplate, not " + callTemplate
                .getClass().getName());
    }
}
