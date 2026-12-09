package io.nncdevel.utcp.http;

import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.json.JsonCodec;
import io.nncdevel.utcp.registry.UtcpRegistry;
import io.nncdevel.utcp.spi.CommunicationProtocol;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * The {@code streamable_http} communication protocol.
 *
 * <p>
 * Manual discovery fetches a UTCP manual (JSON or YAML) from the URL of a {@link StreamableHttpCallTemplate} with its
 * method. A tool call sends one request and splits the response body by its {@code Content-Type}
 * ({@code docs/protocols/streamable-http.md}, "Response Handling"):
 *
 * <ul>
 * <li>{@code application/x-ndjson}: one value per non-blank line, parsed as JSON, or the line text when it is not JSON;
 * a line of more than 16 Mi (16,777,216) characters fails the stream;
 * <li>{@code application/json}: the whole body as one value, or the text when it is not JSON; a body longer than 16 MiB
 * fails the call;
 * <li>anything else: {@code byte[]} chunks of at most {@code chunk_size} bytes, delivered as they arrive.
 * </ul>
 *
 * <p>
 * {@link #callTool} keeps the whole response in memory, so it also fails when the NDJSON lines together exceed 16 Mi
 * characters or the binary chunks together exceed 16 MiB; {@link #callToolStreaming} delivers the parts one at a time
 * and limits only each line.
 *
 * <p>
 * The template's {@code timeout} limits the wait for the response headers. Shared by every client of a registry;
 * instances are thread-safe.
 */
public final class StreamableHttpCommunicationProtocol implements CommunicationProtocol {

    private static final String CONTEXT = "streamable HTTP tool invocation";

    private static final String NDJSON = "application/x-ndjson";

    /** The total limit of a stream whose caller consumes the parts one at a time and keeps none. */
    private static final long NO_TOTAL_LIMIT = Long.MAX_VALUE;

    private final JsonCodec codec;

    private final RequestSender sender;

    private final ManualDiscovery discovery;

    /**
     * Creates the protocol with the HTTP client factory and the JSON codec of a registry.
     *
     * @param registry the registry; it must know the core authentication types and the call template types of the tools
     *     of discovered manuals
     */
    public StreamableHttpCommunicationProtocol(UtcpRegistry registry) {
        Objects.requireNonNull(registry, "registry");
        this.codec = registry.jsonCodec();
        this.sender = new RequestSender(registry);
        this.discovery = new ManualDiscovery(sender, registry);
    }

    /**
     * Fetches a UTCP manual.
     *
     * @param caller the client
     * @param manualCallTemplate the manual call template; must be a {@link StreamableHttpCallTemplate}
     * @return the result; failed when the request, the document, or a trust boundary check fails
     * @throws IllegalArgumentException if the call template is not a {@link StreamableHttpCallTemplate}
     */
    @Override
    public RegisterManualResult registerManual(UtcpClient caller, CallTemplate manualCallTemplate) {
        StreamableHttpCallTemplate template = cast(manualCallTemplate);
        return discovery.discover(template, template.requestSpec().forDiscovery(template.httpMethod()), false, null);
    }

    /**
     * Does nothing: the protocol holds no resources per manual.
     *
     * @param caller the client
     * @param manualCallTemplate the manual call template
     */
    @Override
    public void deregisterManual(UtcpClient caller, CallTemplate manualCallTemplate) {
        // Stateless: nothing to release.
    }

    /**
     * Calls a tool and reads the whole response.
     *
     * @param caller the client
     * @param toolName the tool name
     * @param toolArgs the arguments
     * @param toolCallTemplate the tool call template; must be a {@link StreamableHttpCallTemplate}
     * @return for JSON, the parsed value; for NDJSON, the list of line values; for binary content, all chunks joined
     * into one {@code byte[]}
     * @throws IllegalArgumentException if the call template is not a {@link StreamableHttpCallTemplate}
     * @throws UtcpException if the call fails, as for {@link #callToolStreaming}, or the response does not fit in
     *     memory: NDJSON lines of more than 16 Mi characters or binary chunks of more than 16 MiB in total
     */
    @Override
    public @Nullable Object callTool(UtcpClient caller, String toolName, Map<String, ?> toolArgs,
            CallTemplate toolCallTemplate) {
        Opened opened = open(cast(toolCallTemplate), toolArgs, toolName, HttpResponses.MAX_BODY_SIZE);
        List<@Nullable Object> values = new ArrayList<>();
        try (ToolStream stream = opened.stream()) {
            stream.forEachRemaining(values::add);
        }
        return switch (opened.kind()) {
            case JSON -> firstOrNull(values);
            case NDJSON -> values;
            case BINARY -> join(values);
        };
    }

    /**
     * Calls a tool and delivers the response in parts as it arrives. Close the stream to drop the connection early.
     *
     * @param caller the client
     * @param toolName the tool name
     * @param toolArgs the arguments
     * @param toolCallTemplate the tool call template; must be a {@link StreamableHttpCallTemplate}
     * @return the stream of values or {@code byte[]} chunks
     * @throws IllegalArgumentException if the call template is not a {@link StreamableHttpCallTemplate}
     * @throws io.nncdevel.utcp.exception.UtcpSecurityException if the request would cross the trust boundary
     * @throws UtcpException if the request fails or the status is not 2xx; while iterating, if reading fails
     */
    @Override
    public ToolStream callToolStreaming(UtcpClient caller, String toolName, Map<String, ?> toolArgs,
            CallTemplate toolCallTemplate) {
        return open(cast(toolCallTemplate), toolArgs, toolName, NO_TOTAL_LIMIT).stream();
    }

    /**
     * Sends the request and opens the response.
     *
     * @param maxTotal the most characters of NDJSON lines or bytes of binary chunks the whole response may hold: the
     *     memory limit when every part is kept, {@link #NO_TOTAL_LIMIT} when the caller consumes them one at a time
     */
    private Opened open(StreamableHttpCallTemplate template, Map<String, ?> toolArgs, String toolName,
            long maxTotal) {
        RequestSpec spec = template.requestSpec();
        try {
            HttpResponse<InputStream> response = sender.send(spec, toolArgs, Duration.ofMillis(template.timeout()),
                    CONTEXT);
            if (!HttpResponses.isSuccess(response.statusCode())) {
                throw sender.statusError(spec, "Call of tool '" + toolName + "'", response);
            }
            String mediaType = HttpResponses.mediaType(response);
            InputStream body = response.body();
            if (mediaType.equals(NDJSON)) {
                return new Opened(Kind.NDJSON, ToolStream.of(new LineIterator(HttpResponses.reader(response), maxTotal),
                        () -> HttpResponses.closeQuietly(body)));
            }
            if (HttpResponses.isJson(mediaType)) {
                return new Opened(Kind.JSON, ToolStream.of(Collections.singletonList(HttpResponses.parseJsonOrText(
                        codec, HttpResponses.readBody(response)))));
            }
            return new Opened(Kind.BINARY, ToolStream.of(new ChunkIterator(body, template.chunkSize(), maxTotal),
                    () -> HttpResponses.closeQuietly(body)));
        } catch (IOException e) {
            throw new UtcpException("Call of tool '" + toolName + "' failed: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new UtcpException("Call of tool '" + toolName + "' was interrupted", e);
        }
    }

    private static @Nullable Object firstOrNull(List<@Nullable Object> values) {
        if (values.isEmpty()) {
            return null;
        }
        return values.getFirst();
    }

    private static byte[] join(List<@Nullable Object> chunks) {
        ByteArrayOutputStream joined = new ByteArrayOutputStream();
        for (Object chunk : chunks) {
            joined.writeBytes((byte[]) Objects.requireNonNull(chunk));
        }
        return joined.toByteArray();
    }

    private static StreamableHttpCallTemplate cast(CallTemplate template) {
        return CallTemplateTypes.require(template, StreamableHttpCallTemplate.class, StreamableHttpCallTemplate.TYPE);
    }

    /** How the response body is split. */
    private enum Kind {
        JSON, NDJSON, BINARY
    }

    /** An open response and how it is split. */
    private record Opened(Kind kind, ToolStream stream) {
    }

    /**
     * Reads NDJSON lines lazily; blank lines are skipped. Lines end at LF, CR, or CRLF, as for
     * {@link BufferedReader#readLine()}, which is not used because it buffers a line of any length.
     */
    private final class LineIterator implements Iterator<@Nullable Object> {

        private final BufferedReader reader;

        private @Nullable String nextLine;

        private boolean done;

        private boolean skipLineFeed;

        private long remaining;

        LineIterator(Reader body, long maxTotal) {
            this.reader = new BufferedReader(body);
            this.remaining = maxTotal;
        }

        @Override
        public boolean hasNext() {
            while (nextLine == null && !done) {
                String line = readLine();
                if (line == null) {
                    done = true;
                } else if (!line.isBlank()) {
                    keep(line);
                }
            }
            return nextLine != null;
        }

        private void keep(String line) {
            remaining -= line.length();
            if (remaining < 0) {
                fail("The NDJSON lines of the response are longer than " + HttpResponses.MAX_BODY_SIZE
                        + " characters in total");
            }
            nextLine = line;
        }

        private void fail(String message) {
            done = true;
            HttpResponses.closeQuietly(reader);
            throw new UtcpException(message);
        }

        @Override
        public @Nullable Object next() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }
            String line = Objects.requireNonNull(nextLine);
            nextLine = null;
            return HttpResponses.parseJsonOrText(codec, line);
        }

        private @Nullable String readLine() {
            try {
                return readBoundedLine();
            } catch (IOException e) {
                throw new UtcpException("Reading the NDJSON stream failed: " + e.getMessage(), e);
            }
        }

        /** Returns the next line without its terminator, or {@code null} at the end of the stream. */
        private @Nullable String readBoundedLine() throws IOException {
            int c = reader.read();
            if (skipLineFeed && c == '\n') {
                c = reader.read();
            }
            skipLineFeed = false;
            if (c < 0) {
                return null;
            }
            StringBuilder line = new StringBuilder();
            while (c >= 0 && c != '\n' && c != '\r') {
                if (line.length() == HttpResponses.MAX_BODY_SIZE) {
                    fail("An NDJSON line is longer than " + HttpResponses.MAX_BODY_SIZE + " characters");
                }
                line.append((char) c);
                c = reader.read();
            }
            skipLineFeed = c == '\r';
            return line.toString();
        }
    }

    /** Reads binary chunks lazily; each chunk holds the bytes available, at most the chunk size. */
    private static final class ChunkIterator implements Iterator<@Nullable Object> {

        private final InputStream body;

        private final byte[] buffer;

        private byte @Nullable [] nextChunk;

        private boolean done;

        private long remaining;

        ChunkIterator(InputStream body, int chunkSize, long maxTotal) {
            this.body = body;
            this.buffer = new byte[chunkSize];
            this.remaining = maxTotal;
        }

        @Override
        public boolean hasNext() {
            if (nextChunk == null && !done) {
                int read = read();
                if (read < 0) {
                    done = true;
                } else {
                    keep(read);
                }
            }
            return nextChunk != null;
        }

        @Override
        public @Nullable Object next() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }
            byte[] chunk = nextChunk;
            nextChunk = null;
            return chunk;
        }

        private void keep(int read) {
            remaining -= read;
            if (remaining < 0) {
                done = true;
                HttpResponses.closeQuietly(body);
                throw new UtcpException("The response is longer than " + HttpResponses.MAX_BODY_SIZE
                        + " bytes in total");
            }
            nextChunk = Arrays.copyOf(buffer, read);
        }

        private int read() {
            try {
                int read;
                do {
                    read = body.read(buffer, 0, buffer.length);
                } while (read == 0);
                return read;
            } catch (IOException e) {
                throw new UtcpException("Reading the response stream failed: " + e.getMessage(), e);
            }
        }
    }
}
