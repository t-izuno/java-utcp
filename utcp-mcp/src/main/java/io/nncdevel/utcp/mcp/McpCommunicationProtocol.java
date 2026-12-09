package io.nncdevel.utcp.mcp;

import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpError;
import io.modelcontextprotocol.spec.McpSchema;
import io.nncdevel.utcp.annotation.SharedMutableState;
import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.JsonSchema;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.data.UtcpManual;
import io.nncdevel.utcp.data.auth.OAuth2Auth;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.json.JsonCodec;
import io.nncdevel.utcp.security.OAuth2TokenClient;
import io.nncdevel.utcp.security.SecureHttpClient;
import io.nncdevel.utcp.spi.CommunicationProtocol;
import io.nncdevel.utcp.spi.HttpClientFactory;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * The {@code mcp} communication protocol: exposes the tools and, optionally, the resources of MCP servers as UTCP tools
 * ({@code docs/protocols/mcp.md}).
 *
 * <p>
 * Registering a manual opens a persistent session with each server of its {@link McpCallTemplate} and lists the
 * server's tools, named {@code server.tool}. With {@code register_resources_as_tools}, each resource becomes a tool
 * named {@code server.resource_<name>} without inputs that reads it; a resource whose tool name equals a tool of the
 * same server is skipped. Registration fails as a whole when a server cannot be listed or when two tools of different
 * servers get the same name (server and tool names may contain dots), and the sessions already opened for the manual
 * are closed.
 *
 * <p>
 * Calling {@code manual.server.tool} calls the tool or reads the resource that the name was registered for, on the
 * server that listed it; a name this protocol did not register for the manual is rejected. The result is converted:
 * structured output when present, otherwise the content, with JSON and numbers in text parsed. A result flagged
 * {@code isError} and an MCP error response are thrown as {@link UtcpException}. MCP has no streaming results, so
 * {@link #callToolStreaming} yields the single result.
 *
 * <p>
 * The manual's OAuth2 client credentials are sent as the bearer token to HTTP servers that carry no credentials of
 * their own; the token endpoint is validated by the destination rule, never followed through a redirect, and must
 * return an {@code access_token} of visible ASCII ({@code docs/security.md}, "Client-Enforced Trust Boundary").
 *
 * <p>
 * The protocol holds sessions and child processes, so it is created for each client and closed with it. Instances are
 * thread-safe.
 *
 * @since 0.1.0
 */
public final class McpCommunicationProtocol implements CommunicationProtocol {

    /**
     * The default time to wait for a server to start and initialize, and for each response. It equals the MCP Java
     * SDK's default request timeout.
     */
    public static final Duration DEFAULT_REQUEST_TIMEOUT = Duration.ofSeconds(20);

    private static final Logger LOG = LoggerFactory.getLogger(McpCommunicationProtocol.class);

    private static final String RESOURCE_PREFIX = "resource_";

    private static final char NAME_SEPARATOR = '.';

    private final McpSessions sessions;

    private final McpResultConverter converter;

    @SharedMutableState(reason = "The tools of the owning client's manuals, keyed by manual name, each mapping the"
            + " exposed name to its server and MCP name. Written by registration and deregistration, read by calls;"
            + " each value is immutable, so a call sees either the old or the new manual.")
    private final ConcurrentHashMap<String, Map<String, McpToolTarget>> registeredTools = new ConcurrentHashMap<>();

    /**
     * Creates a protocol with {@link #DEFAULT_REQUEST_TIMEOUT}.
     *
     * @param httpClientFactory the factory of the user's HTTP client settings, for HTTP servers and token requests
     * @param codec the codec that parses JSON in text results and token responses
     */
    public McpCommunicationProtocol(HttpClientFactory httpClientFactory, JsonCodec codec) {
        this(httpClientFactory, codec, DEFAULT_REQUEST_TIMEOUT);
    }

    /**
     * Creates a protocol.
     *
     * <p>
     * The timeout also bounds how long a call waits when a server stops answering, for example because its process
     * died: the SDK reports such a failure only when the request times out.
     *
     * @param httpClientFactory the factory of the user's HTTP client settings, for HTTP servers and token requests
     * @param codec the codec that parses JSON in text results and token responses
     * @param requestTimeout how long to wait for a server to start and initialize, and for each response; must be
     *     positive
     * @throws IllegalArgumentException if {@code requestTimeout} is not positive
     */
    public McpCommunicationProtocol(HttpClientFactory httpClientFactory, JsonCodec codec, Duration requestTimeout) {
        Objects.requireNonNull(httpClientFactory, "httpClientFactory");
        Objects.requireNonNull(codec, "codec");
        if (requestTimeout.isNegative() || requestTimeout.isZero()) {
            throw new IllegalArgumentException("requestTimeout must be positive: " + requestTimeout);
        }
        OAuth2TokenClient tokenClient = new OAuth2TokenClient(SecureHttpClient.create(httpClientFactory), codec);
        McpConnector connector = new McpConnector(httpClientFactory, tokenClient, JsonMapper.builder().build(),
                requestTimeout);
        this.sessions = new McpSessions(connector);
        this.converter = new McpResultConverter(codec, connector.mapper());
    }

    /**
     * Lists the tools of every server of the manual and remembers which server and MCP name each exposed tool name
     * stands for.
     *
     * @return the tools, or a failed result naming each server that could not be listed and each exposed tool name that
     * two tools share
     * @throws IllegalArgumentException if the call template is not an {@link McpCallTemplate}
     */
    @Override
    public RegisterManualResult registerManual(UtcpClient caller, CallTemplate manualCallTemplate) {
        McpCallTemplate template = mcpTemplate(manualCallTemplate);
        Map<String, ExposedTool> exposed = new LinkedHashMap<>();
        List<String> errors = new ArrayList<>();
        template.mcpServers().forEach((serverName, server) -> {
            McpSessions.Target target = target(caller, template, serverName, server);
            try {
                serverTools(template, target).forEach(tool -> expose(exposed, tool, errors));
            } catch (RuntimeException e) {
                LOG.warn("Listing the tools of MCP server '{}' of manual '{}' failed", serverName, template.name(), e);
                errors.add("MCP server '" + serverName + "': " + e);
            }
        });
        if (!errors.isEmpty()) {
            registeredTools.remove(template.name());
            sessions.release(template.name());
            return RegisterManualResult.failure(template, errors);
        }
        Map<String, McpToolTarget> targets = new LinkedHashMap<>();
        exposed.forEach((name, tool) -> targets.put(name, tool.target()));
        registeredTools.put(template.name(), Map.copyOf(targets));
        return RegisterManualResult.success(template, UtcpManual.of(exposed.values().stream()
                .map(ExposedTool::tool)
                .toList()));
    }

    /**
     * Adds a tool unless another server already exposes the same name. Server and tool names may both contain dots, so
     * {@code a} with tool {@code b.c} and {@code a.b} with tool {@code c} are both {@code a.b.c}; registering either
     * would let a call meant for one reach the other.
     */
    private static void expose(Map<String, ExposedTool> exposed, ExposedTool tool, List<String> errors) {
        String name = tool.tool().name();
        ExposedTool existing = exposed.putIfAbsent(name, tool);
        if (existing != null) {
            errors.add("Tool name '" + name + "' stands for '" + existing.target().localName() + "' of MCP server '"
                    + existing.target().serverName() + "' and for '" + tool.target().localName()
                    + "' of MCP server '" + tool.target().serverName() + "'");
        }
    }

    private List<ExposedTool> serverTools(McpCallTemplate template, McpSessions.Target target) {
        String serverName = target.serverName();
        String prefix = serverName + NAME_SEPARATOR;
        List<ExposedTool> tools = new ArrayList<>();
        Set<String> toolNames = new HashSet<>();
        for (McpSchema.Tool tool : sessions.call(target, true, client -> client.listTools().tools())) {
            toolNames.add(tool.name());
            tools.add(new ExposedTool(new Tool(prefix + tool.name(), Objects.requireNonNullElse(tool.description(), ""),
                    schema(tool.inputSchema()), schema(tool.outputSchema()), List.of(), null, template),
                    new McpToolTarget(serverName, tool.name(), null)));
        }
        if (!template.registerResourcesAsTools()) {
            return tools;
        }
        for (McpSchema.Resource resource : sessions.call(target, true, McpCommunicationProtocol::resources)) {
            String name = RESOURCE_PREFIX + resource.name();
            if (toolNames.contains(name)) {
                LOG.warn("Resource '{}' of MCP server '{}' is not registered because the server has a tool named '{}'",
                        resource.name(), serverName, name);
                continue;
            }
            tools.add(new ExposedTool(new Tool(prefix + name, resourceDescription(resource), JsonSchema.of(Map.of(
                    "type", "object", "properties", Map.of())), JsonSchema.empty(), List.of(), null, template),
                    new McpToolTarget(serverName, name, resource)));
        }
        return tools;
    }

    /** Releases the sessions of the manual. */
    @Override
    public void deregisterManual(UtcpClient caller, CallTemplate manualCallTemplate) {
        registeredTools.remove(manualCallTemplate.name());
        sessions.release(manualCallTemplate.name());
    }

    /**
     * Calls a tool, or reads a resource registered as a tool, on the server that listed it when the manual was
     * registered.
     *
     * @return the converted result
     * @throws IllegalArgumentException if the call template is not an {@link McpCallTemplate}, the tool name is not one
     *     this protocol registered for the manual, or the template no longer has the tool's server
     * @throws UtcpException if the server answers with an error, the tool reports a failure, or the session fails
     */
    @Override
    public @Nullable Object callTool(UtcpClient caller, String toolName, Map<String, ?> toolArgs,
            CallTemplate toolCallTemplate) {
        McpCallTemplate template = mcpTemplate(toolCallTemplate);
        McpToolTarget registered = registeredTarget(template, toolName);
        String serverName = registered.serverName();
        McpServerConfig server = template.mcpServers().get(serverName);
        if (server == null) {
            throw new IllegalArgumentException("Tool '" + toolName + "' belongs to MCP server '" + serverName
                    + "', which manual '" + template.name() + "' no longer configures");
        }
        McpSessions.Target target = target(caller, template, serverName, server);
        try {
            McpSchema.Resource resource = registered.resource();
            if (resource != null) {
                return converter.resourceResult(sessions.call(target, true, client -> client.readResource(resource)));
            }
            McpSchema.CallToolRequest request = McpSchema.CallToolRequest.builder(registered.localName())
                    .arguments(arguments(toolArgs))
                    .build();
            return converter.toolResult(sessions.call(target, false, client -> client.callTool(request)), toolName);
        } catch (McpError e) {
            throw new UtcpException("MCP server '" + serverName + "' rejected the call of '" + toolName + "'"
                    + errorCode(e) + ": " + e.getMessage(), e);
        }
    }

    /**
     * Calls the tool and yields its result as the only element, because MCP tool calls do not stream
     * ({@code docs/protocols/mcp.md}, "Limitations").
     *
     * @return a stream of one element
     */
    @Override
    public ToolStream callToolStreaming(UtcpClient caller, String toolName, Map<String, ?> toolArgs,
            CallTemplate toolCallTemplate) {
        return ToolStream.of(Collections.singletonList(callTool(caller, toolName, toolArgs, toolCallTemplate)));
    }

    /** Closes every session and stops the server processes this protocol started. */
    @Override
    public void close() {
        sessions.close();
    }

    private static String withoutManualPrefix(String toolName, String manualName) {
        if (!toolName.startsWith(manualName + NAME_SEPARATOR)) {
            return toolName;
        }
        return toolName.substring(manualName.length() + 1);
    }

    /**
     * Lists the resources of a server that declares the resources capability. A server without capabilities has none:
     * the SDK refuses to list tools for it, so it is not reached here unless a server answers a reopened session
     * differently from the one its tools were listed on.
     */
    private static List<McpSchema.Resource> resources(McpSyncClient client) {
        boolean declaresResources = Optional.ofNullable(client.getServerCapabilities())
                .map(McpSchema.ServerCapabilities::resources)
                .isPresent();
        if (!declaresResources) {
            return List.of();
        }
        return client.listResources().resources();
    }

    private static McpSessions.Target target(UtcpClient caller, McpCallTemplate template, String serverName,
            McpServerConfig server) {
        return new McpSessions.Target(template.name(), serverName, new McpSessions.Connection(server,
                bearerAuth(template, server)), caller.rootDir());
    }

    /** Returns the template's OAuth2 credentials for an HTTP server without credentials of its own. */
    private static @Nullable OAuth2Auth bearerAuth(McpCallTemplate template, McpServerConfig server) {
        if (server instanceof McpServerConfig.Http http && !http.hasOwnCredentials()) {
            return template.auth();
        }
        return null;
    }

    /**
     * Returns what a tool name was registered for. The client passes {@code manual.server.tool}; the server is not
     * re-derived from the name, because a server name can be a dot-prefix of another.
     */
    private McpToolTarget registeredTarget(McpCallTemplate template, String toolName) {
        String exposedName = withoutManualPrefix(toolName, template.name());
        McpToolTarget registered = registeredTools.getOrDefault(template.name(), Map.of()).get(exposedName);
        if (registered == null) {
            throw new IllegalArgumentException("Tool '" + toolName + "' is not a registered tool of manual '"
                    + template.name() + "'");
        }
        return registered;
    }

    private static McpCallTemplate mcpTemplate(CallTemplate callTemplate) {
        if (callTemplate instanceof McpCallTemplate mcp) {
            return mcp;
        }
        throw new IllegalArgumentException("The mcp protocol needs an McpCallTemplate, got " + callTemplate.getClass()
                .getName());
    }

    private static JsonSchema schema(@Nullable Map<String, Object> schema) {
        if (schema == null) {
            return JsonSchema.empty();
        }
        return JsonSchema.of(schema);
    }

    private static String resourceDescription(McpSchema.Resource resource) {
        String description = resource.description();
        if (description == null) {
            description = resource.name();
        }
        return "Read resource: " + description + ". URI: " + resource.uri();
    }

    private static Map<String, Object> arguments(Map<String, ?> toolArgs) {
        return new LinkedHashMap<>(toolArgs);
    }

    /**
     * The server and the MCP name an exposed tool name stands for.
     *
     * @param serverName the configured server name
     * @param localName the tool name on the server, or {@code resource_<name>} for a resource
     * @param resource the resource to read, or {@code null} for a tool
     */
    private record McpToolTarget(String serverName, String localName, McpSchema.@Nullable Resource resource) {
    }

    /** A tool to register and what its name stands for. */
    private record ExposedTool(Tool tool, McpToolTarget target) {
    }

    private static String errorCode(McpError error) {
        // The SDK creates every McpError from a JSON-RPC error object, but a server may leave out its code.
        Integer code = error.getJsonRpcError().code();
        if (code == null) {
            return "";
        }
        return " (error " + code + ")";
    }
}
