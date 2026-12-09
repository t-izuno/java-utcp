package io.nncdevel.utcp.http;

import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.json.JsonCodec;
import io.nncdevel.utcp.registry.UtcpRegistry;
import io.nncdevel.utcp.spi.CommunicationProtocol;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * The {@code http} communication protocol.
 *
 * <p>
 * Manual discovery fetches the URL of an {@link HttpCallTemplate} with its method, headers, and authentication, and
 * accepts a UTCP manual or an OpenAPI 2.0/3.x document (JSON, or YAML when the {@code Content-Type} says so or the path
 * ends in {@code .yaml}/{@code .yml}), which is converted with the template's {@code auth_tools}. A tool call sends one
 * request and returns the parsed JSON body for a JSON {@code Content-Type}, and the body text otherwise; a status
 * outside 2xx or a response body longer than 16 MiB fails the call. An object or array body whose media type is neither
 * JSON nor {@code application/x-www-form-urlencoded} is not sent. The timeouts are those of the HTTP protocol page: 10
 * seconds for discovery and 30 seconds for a tool call, measured until the response headers arrive.
 *
 * <p>
 * The protocol is stateless apart from the OAuth2 token cache and is shared by every client of a registry; instances
 * are thread-safe.
 */
public final class HttpCommunicationProtocol implements CommunicationProtocol {

    /** The timeout of a tool call ("30 seconds for tool execution"). */
    static final Duration TOOL_TIMEOUT = Duration.ofSeconds(30);

    private static final String CONTEXT = "tool invocation";

    private final JsonCodec codec;

    private final RequestSender sender;

    private final ManualDiscovery discovery;

    /**
     * Creates the protocol with the HTTP client factory and the JSON codec of a registry.
     *
     * @param registry the registry; it must know the core authentication types and the {@code http} call template type
     *     so that OpenAPI documents can be converted
     */
    public HttpCommunicationProtocol(UtcpRegistry registry) {
        Objects.requireNonNull(registry, "registry");
        this.codec = registry.jsonCodec();
        this.sender = new RequestSender(registry);
        this.discovery = new ManualDiscovery(sender, registry);
    }

    /**
     * Fetches a UTCP manual or an OpenAPI document.
     *
     * @param caller the client
     * @param manualCallTemplate the manual call template; must be an {@link HttpCallTemplate}
     * @return the result; failed when the request, the document, or a trust boundary check fails
     * @throws IllegalArgumentException if the call template is not an {@link HttpCallTemplate}
     */
    @Override
    public RegisterManualResult registerManual(UtcpClient caller, CallTemplate manualCallTemplate) {
        HttpCallTemplate template = cast(manualCallTemplate);
        return discovery.discover(template, template.requestSpec().forDiscovery(template.httpMethod()), true, template
                .authTools());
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
     * Calls a tool with one HTTP request.
     *
     * @param caller the client
     * @param toolName the tool name
     * @param toolArgs the arguments
     * @param toolCallTemplate the tool call template; must be an {@link HttpCallTemplate}
     * @return the parsed JSON body, or the body text
     * @throws IllegalArgumentException if the call template is not an {@link HttpCallTemplate}
     * @throws io.nncdevel.utcp.exception.UtcpSecurityException if the request would cross the trust boundary
     * @throws UtcpException if a path parameter is missing, the body cannot be encoded, the request fails, the status
     *     is not 2xx, or the response body is longer than 16 MiB
     */
    @Override
    public @Nullable Object callTool(UtcpClient caller, String toolName, Map<String, ?> toolArgs,
            CallTemplate toolCallTemplate) {
        HttpCallTemplate template = cast(toolCallTemplate);
        RequestSpec spec = template.requestSpec();
        try {
            HttpResponse<InputStream> response = sender.send(spec, toolArgs, TOOL_TIMEOUT, CONTEXT);
            if (!HttpResponses.isSuccess(response.statusCode())) {
                throw sender.statusError(spec, "Call of tool '" + toolName + "'", response);
            }
            String body = HttpResponses.readBody(response);
            if (!HttpResponses.isJson(HttpResponses.mediaType(response))) {
                return body;
            }
            return HttpResponses.parseJsonOrText(codec, body);
        } catch (IOException e) {
            throw new UtcpException("Call of tool '" + toolName + "' failed: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new UtcpException("Call of tool '" + toolName + "' was interrupted", e);
        }
    }

    /**
     * Calls a tool and returns its result as a stream of one value; plain HTTP has no partial results.
     *
     * @param caller the client
     * @param toolName the tool name
     * @param toolArgs the arguments
     * @param toolCallTemplate the tool call template; must be an {@link HttpCallTemplate}
     * @return a stream with the single result of {@link #callTool}
     * @throws IllegalArgumentException if the call template is not an {@link HttpCallTemplate}
     * @throws UtcpException if the call fails, as for {@link #callTool}
     */
    @Override
    public ToolStream callToolStreaming(UtcpClient caller, String toolName, Map<String, ?> toolArgs,
            CallTemplate toolCallTemplate) {
        return ToolStream.of(Collections.singletonList(callTool(caller, toolName, toolArgs, toolCallTemplate)));
    }

    private static HttpCallTemplate cast(CallTemplate template) {
        return CallTemplateTypes.require(template, HttpCallTemplate.class, HttpCallTemplate.TYPE);
    }
}
