package io.nncdevel.utcp.http;

import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.exception.UtcpSerializerValidationException;
import io.nncdevel.utcp.json.JsonCodec;
import io.nncdevel.utcp.registry.UtcpRegistry;
import io.nncdevel.utcp.security.OAuth2TokenClient;
import io.nncdevel.utcp.security.SecureHttpClient;
import io.nncdevel.utcp.spi.CommunicationProtocol;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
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
 * <li>{@code application/json}: the whole body as one value, or the text when it is not JSON;
 * <li>anything else: {@code byte[]} chunks of at most {@code chunk_size} bytes, delivered as they arrive.
 * </ul>
 *
 * <p>
 * The template's {@code timeout} limits the wait for the response headers. Shared by every client of a registry;
 * instances are thread-safe.
 */
public final class StreamableHttpCommunicationProtocol implements CommunicationProtocol {

    private static final String CONTEXT = "streamable HTTP tool invocation";

    private static final String NDJSON = "application/x-ndjson";

    private final SecureHttpClient client;

    private final RequestFactory requests;

    private final ManualDiscovery discovery;

    private final JsonCodec codec;

    /**
     * Creates the protocol with the HTTP client factory and the JSON codec of a registry.
     *
     * @param registry the registry; it must know the core authentication types and the call template types of the tools
     *     of discovered manuals
     */
    public StreamableHttpCommunicationProtocol(UtcpRegistry registry) {
        Objects.requireNonNull(registry, "registry");
        this.codec = registry.jsonCodec();
        this.client = SecureHttpClient.create(registry.httpClientFactory());
        this.requests = new RequestFactory(codec, new OAuth2TokenClient(client, codec));
        this.discovery = new ManualDiscovery(client, requests, codec, registry);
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
     * @throws UtcpException if the call fails, as for {@link #callToolStreaming}
     */
    @Override
    public @Nullable Object callTool(UtcpClient caller, String toolName, Map<String, ?> toolArgs,
            CallTemplate toolCallTemplate) {
        Opened opened = open(cast(toolCallTemplate), toolArgs, toolName);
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
        return open(cast(toolCallTemplate), toolArgs, toolName).stream();
    }

    private Opened open(StreamableHttpCallTemplate template, Map<String, ?> toolArgs, String toolName) {
        RequestSpec spec = template.requestSpec();
        try {
            RequestFactory.PreparedRequest prepared = requests.prepare(spec, toolArgs, Duration.ofMillis(template
                    .timeout()), CONTEXT);
            HttpResponse<InputStream> response = client.send(prepared.request(), HttpResponse.BodyHandlers
                    .ofInputStream(), prepared.credentials(), CONTEXT);
            if (!HttpResponses.isSuccess(response.statusCode())) {
                String body = HttpResponses.readErrorBody(response.body());
                requests.tokenRejected(spec.auth(), response.statusCode());
                throw HttpResponses.statusError("Call of tool '" + toolName + "'", response, body);
            }
            String mediaType = HttpResponses.mediaType(response);
            InputStream body = response.body();
            if (mediaType.equals(NDJSON)) {
                return new Opened(Kind.NDJSON, ToolStream.of(new LineIterator(body), () -> closeQuietly(body)));
            }
            if (RequestFactory.isJson(mediaType)) {
                return new Opened(Kind.JSON, ToolStream.of(Collections.singletonList(parse(readText(body)))));
            }
            return new Opened(Kind.BINARY, ToolStream.of(new ChunkIterator(body, template.chunkSize()),
                    () -> closeQuietly(body)));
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

    private static String readText(InputStream body) throws IOException {
        try (body) {
            return new String(body.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private @Nullable Object parse(String text) {
        try {
            return codec.parseJson(text);
        } catch (UtcpSerializerValidationException e) {
            return text;
        }
    }

    private static byte[] join(List<@Nullable Object> chunks) {
        ByteArrayOutputStream joined = new ByteArrayOutputStream();
        for (Object chunk : chunks) {
            joined.writeBytes((byte[]) Objects.requireNonNull(chunk));
        }
        return joined.toByteArray();
    }

    private static void closeQuietly(InputStream stream) {
        try {
            stream.close();
        } catch (IOException e) {
            // Closing aborts the connection; there is nothing left to report to the caller.
        }
    }

    private static StreamableHttpCallTemplate cast(CallTemplate template) {
        if (template instanceof StreamableHttpCallTemplate streamable) {
            return streamable;
        }
        throw new IllegalArgumentException("The streamable_http protocol needs a StreamableHttpCallTemplate, not "
                + template.getClass().getName());
    }

    /** How the response body is split. */
    private enum Kind {
        JSON, NDJSON, BINARY
    }

    /** An open response and how it is split. */
    private record Opened(Kind kind, ToolStream stream) {
    }

    /** Reads NDJSON lines lazily; blank lines are skipped. */
    private final class LineIterator implements Iterator<@Nullable Object> {

        private final BufferedReader reader;

        private @Nullable String nextLine;

        private boolean done;

        LineIterator(InputStream body) {
            this.reader = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8));
        }

        @Override
        public boolean hasNext() {
            while (nextLine == null && !done) {
                String line = readLine();
                if (line == null) {
                    done = true;
                } else if (!line.isBlank()) {
                    nextLine = line;
                }
            }
            return nextLine != null;
        }

        @Override
        public @Nullable Object next() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }
            String line = Objects.requireNonNull(nextLine);
            nextLine = null;
            return parse(line);
        }

        private @Nullable String readLine() {
            try {
                return reader.readLine();
            } catch (IOException e) {
                throw new UtcpException("Reading the NDJSON stream failed: " + e.getMessage(), e);
            }
        }
    }

    /** Reads binary chunks lazily; each chunk holds the bytes available, at most the chunk size. */
    private static final class ChunkIterator implements Iterator<@Nullable Object> {

        private final InputStream body;

        private final byte[] buffer;

        private byte @Nullable [] nextChunk;

        private boolean done;

        ChunkIterator(InputStream body, int chunkSize) {
            this.body = body;
            this.buffer = new byte[chunkSize];
        }

        @Override
        public boolean hasNext() {
            if (nextChunk == null && !done) {
                int read = read();
                if (read < 0) {
                    done = true;
                } else {
                    nextChunk = Arrays.copyOf(buffer, read);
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
