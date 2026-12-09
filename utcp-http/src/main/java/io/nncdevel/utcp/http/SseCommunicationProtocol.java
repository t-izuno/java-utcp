package io.nncdevel.utcp.http;

import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.json.JsonCodec;
import io.nncdevel.utcp.registry.UtcpRegistry;
import io.nncdevel.utcp.security.OAuth2TokenClient;
import io.nncdevel.utcp.security.SecureHttpClient;
import io.nncdevel.utcp.spi.CommunicationProtocol;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * The {@code sse} communication protocol.
 *
 * <p>
 * Manual discovery fetches a UTCP manual (JSON or YAML) from the URL of an {@link SseCallTemplate} with {@code GET}. A
 * tool call opens an event stream ({@code GET}, or {@code POST} when the call has a body) and delivers the {@code data}
 * of every event that matches {@code event_type}. The behavior follows the error table of the SSE protocol page:
 *
 * <ul>
 * <li>connection errors and error statuses on the first request fail immediately;
 * <li>a {@code 200} response whose {@code Content-Type} is not {@code text/event-stream} fails and is never retried;
 * <li>the server must send response headers within {@link #HANDSHAKE_TIMEOUT}; reading the stream is not time-limited;
 * <li>a dropped stream is reopened as described in {@link SseEventStream}, but only when {@code reconnect} is true and
 * the call sent no body, since re-sending a body could repeat a non-idempotent action.
 * </ul>
 *
 * <p>
 * Shared by every client of a registry; instances are thread-safe.
 */
public final class SseCommunicationProtocol implements CommunicationProtocol {

    /** The longest wait for the response headers of an event stream request. */
    static final Duration HANDSHAKE_TIMEOUT = Duration.ofSeconds(30);

    private static final String EVENT_STREAM = "text/event-stream";

    private static final String CONTEXT = "SSE tool invocation";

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
    public SseCommunicationProtocol(UtcpRegistry registry) {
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
     * @param manualCallTemplate the manual call template; must be an {@link SseCallTemplate}
     * @return the result; failed when the request, the document, or a trust boundary check fails
     * @throws IllegalArgumentException if the call template is not an {@link SseCallTemplate}
     */
    @Override
    public RegisterManualResult registerManual(UtcpClient caller, CallTemplate manualCallTemplate) {
        SseCallTemplate template = cast(manualCallTemplate);
        return discovery.discover(template, template.requestSpec("GET", Map.of()).forDiscovery("GET"), false, null);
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
     * Calls a tool and collects every delivered event until the server ends the stream.
     *
     * @param caller the client
     * @param toolName the tool name
     * @param toolArgs the arguments
     * @param toolCallTemplate the tool call template; must be an {@link SseCallTemplate}
     * @return the list of event data values, in arrival order
     * @throws IllegalArgumentException if the call template is not an {@link SseCallTemplate}
     * @throws UtcpException if the stream cannot be opened or fails, as for {@link #callToolStreaming}
     */
    @Override
    public List<@Nullable Object> callTool(UtcpClient caller, String toolName, Map<String, ?> toolArgs,
            CallTemplate toolCallTemplate) {
        List<@Nullable Object> events = new ArrayList<>();
        try (ToolStream stream = callToolStreaming(caller, toolName, toolArgs, toolCallTemplate)) {
            stream.forEachRemaining(events::add);
        }
        return events;
    }

    /**
     * Calls a tool and delivers its events as they arrive. Close the stream to drop the connection early.
     *
     * @param caller the client
     * @param toolName the tool name
     * @param toolArgs the arguments
     * @param toolCallTemplate the tool call template; must be an {@link SseCallTemplate}
     * @return the stream of event data values
     * @throws IllegalArgumentException if the call template is not an {@link SseCallTemplate}
     * @throws io.nncdevel.utcp.exception.UtcpSecurityException if the request would cross the trust boundary
     * @throws UtcpException if the request fails, the status is not 2xx, or the response is not an event stream; while
     *     iterating, if the stream is malformed or drops without a successful reconnect
     */
    @Override
    public ToolStream callToolStreaming(UtcpClient caller, String toolName, Map<String, ?> toolArgs,
            CallTemplate toolCallTemplate) {
        SseCallTemplate template = cast(toolCallTemplate);
        String bodyField = template.bodyField();
        boolean hasBody = bodyField != null && toolArgs.get(bodyField) != null;
        String method = method(hasBody);
        try {
            return new SseEventStream(lastEventId -> connect(template, method, toolArgs, lastEventId, toolName), codec,
                    template.eventType(), template.reconnect() && !hasBody, template.retryTimeout());
        } catch (IOException e) {
            throw new UtcpException("Call of tool '" + toolName + "' failed: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new UtcpException("Call of tool '" + toolName + "' was interrupted", e);
        }
    }

    /** Returns the request method: a body is sent with POST, otherwise the stream is opened with GET. */
    private static String method(boolean hasBody) {
        if (hasBody) {
            return "POST";
        }
        return "GET";
    }

    private InputStream connect(SseCallTemplate template, String method, Map<String, ?> toolArgs,
            @Nullable String lastEventId, String toolName) throws IOException, InterruptedException {
        Map<String, String> extra = new LinkedHashMap<>();
        extra.put("Accept", EVENT_STREAM);
        if (lastEventId != null && !lastEventId.isEmpty()) {
            // An empty id resets the last event id; the standard then sends no Last-Event-ID header.
            extra.put("Last-Event-ID", lastEventId);
        }
        RequestSpec spec = template.requestSpec(method, extra);
        RequestFactory.PreparedRequest prepared = requests.prepare(spec, toolArgs, HANDSHAKE_TIMEOUT, CONTEXT);
        HttpResponse<InputStream> response = client.send(prepared.request(), HttpResponse.BodyHandlers
                .ofInputStream(), prepared.credentials(), CONTEXT);
        if (!HttpResponses.isSuccess(response.statusCode())) {
            String body = HttpResponses.readErrorBody(response.body());
            requests.tokenRejected(spec.auth(), response.statusCode());
            throw new SseEventStream.HandshakeStatusException(HttpResponses.statusError("Call of tool '" + toolName
                    + "'", response, body));
        }
        String mediaType = HttpResponses.mediaType(response);
        if (!mediaType.equals(EVENT_STREAM)) {
            response.body().close();
            throw new UtcpException("Call of tool '" + toolName + "' expected a text/event-stream response but got '"
                    + mediaType + "'");
        }
        return response.body();
    }

    private static SseCallTemplate cast(CallTemplate template) {
        if (template instanceof SseCallTemplate sse) {
            return sse;
        }
        throw new IllegalArgumentException("The sse protocol needs an SseCallTemplate, not "
                + template.getClass().getName());
    }
}
