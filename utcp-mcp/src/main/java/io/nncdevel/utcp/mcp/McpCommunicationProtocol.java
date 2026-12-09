package io.nncdevel.utcp.mcp;

import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpError;
import io.modelcontextprotocol.spec.McpSchema;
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
 * same server is skipped. Registration fails as a whole when a server cannot be listed, and the sessions already opened
 * for the manual are closed.
 *
 * <p>
 * Calling {@code manual.server.tool} calls the tool on that server and converts the result: structured output when
 * present, otherwise the content, with JSON and numbers in text parsed. A result flagged {@code isError} and an MCP
 * error response are thrown as {@link UtcpException}. MCP has no streaming results, so {@link #callToolStreaming}
 * yields the single result.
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
     * Lists the tools of every server of the manual.
     *
     * @return the tools, or a failed result naming each server that could not be listed
     * @throws IllegalArgumentException if the call template is not an {@link McpCallTemplate}
     */
    @Override
    public RegisterManualResult registerManual(UtcpClient caller, CallTemplate manualCallTemplate) {
        McpCallTemplate template = mcpTemplate(manualCallTemplate);
        List<Tool> tools = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        template.mcpServers().forEach((serverName, server) -> {
            McpSessions.Target target = target(caller, template, serverName, server);
            try {
                tools.addAll(serverTools(template, target));
            } catch (RuntimeException e) {
                LOG.warn("Listing the tools of MCP server '{}' of manual '{}' failed", serverName, template.name(), e);
                errors.add("MCP server '" + serverName + "': " + e);
            }
        });
        if (!errors.isEmpty()) {
            sessions.release(template.name());
            return RegisterManualResult.failure(template, errors);
        }
        return RegisterManualResult.success(template, UtcpManual.of(tools));
    }

    private List<Tool> serverTools(McpCallTemplate template, McpSessions.Target target) {
        String prefix = target.serverName() + NAME_SEPARATOR;
        List<Tool> tools = new ArrayList<>();
        Set<String> toolNames = new HashSet<>();
        for (McpSchema.Tool tool : sessions.call(target, true, client -> client.listTools().tools())) {
            toolNames.add(tool.name());
            tools.add(new Tool(prefix + tool.name(), Objects.requireNonNullElse(tool.description(), ""), schema(tool
                    .inputSchema()), schema(tool.outputSchema()), List.of(), null, template));
        }
        if (!template.registerResourcesAsTools()) {
            return tools;
        }
        for (McpSchema.Resource resource : sessions.call(target, true, McpCommunicationProtocol::resources)) {
            String name = RESOURCE_PREFIX + resource.name();
            if (toolNames.contains(name)) {
                LOG.warn("Resource '{}' of MCP server '{}' is not registered because the server has a tool named '{}'",
                        resource.name(), target.serverName(), name);
                continue;
            }
            tools.add(new Tool(prefix + name, resourceDescription(resource), JsonSchema.of(Map.of("type", "object",
                    "properties", Map.of())), JsonSchema.empty(), List.of(), null, template));
        }
        return tools;
    }

    /** Releases the sessions of the manual. */
    @Override
    public void deregisterManual(UtcpClient caller, CallTemplate manualCallTemplate) {
        sessions.release(manualCallTemplate.name());
    }

    /**
     * Calls a tool, or reads a resource registered as a tool.
     *
     * @return the converted result
     * @throws IllegalArgumentException if the call template is not an {@link McpCallTemplate}, or the tool name does
     *     not name a server of the template or a resource of the server
     * @throws UtcpException if the server answers with an error, the tool reports a failure, or the session fails
     */
    @Override
    public @Nullable Object callTool(UtcpClient caller, String toolName, Map<String, ?> toolArgs,
            CallTemplate toolCallTemplate) {
        McpCallTemplate template = mcpTemplate(toolCallTemplate);
        String qualified = withoutManualPrefix(toolName, template.name());
        String serverName = serverName(template, qualified, toolName);
        String localName = qualified.substring(serverName.length() + 1);
        McpSessions.Target target = target(caller, template, serverName, Objects.requireNonNull(template
                .mcpServers().get(serverName)));
        try {
            Optional<McpSchema.Resource> resource = resourceFor(template, target, localName);
            if (resource.isPresent()) {
                McpSchema.Resource readTarget = resource.get();
                return converter.resourceResult(sessions.call(target, true, client -> client.readResource(readTarget)));
            }
            McpSchema.CallToolRequest request = McpSchema.CallToolRequest.builder(localName)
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

    /** Returns the resource a tool name refers to when the template registers resources as tools. */
    private Optional<McpSchema.Resource> resourceFor(McpCallTemplate template, McpSessions.Target target,
            String localName) {
        if (!template.registerResourcesAsTools() || !localName.startsWith(RESOURCE_PREFIX)) {
            return Optional.empty();
        }
        return resourceTarget(target, localName);
    }

    private static String withoutManualPrefix(String toolName, String manualName) {
        if (!toolName.startsWith(manualName + NAME_SEPARATOR)) {
            return toolName;
        }
        return toolName.substring(manualName.length() + 1);
    }

    /**
     * Finds the resource a {@code resource_} tool name refers to. A tool of the server with exactly that name takes
     * precedence, because registration skipped the resource in that case.
     */
    private Optional<McpSchema.Resource> resourceTarget(McpSessions.Target target, String localName) {
        String resourceName = localName.substring(RESOURCE_PREFIX.length());
        Optional<McpSchema.Resource> resource = sessions.call(target, true, McpCommunicationProtocol::resources)
                .stream()
                .filter(candidate -> resourceName.equals(candidate.name()))
                .findFirst();
        if (resource.isEmpty()) {
            return resource;
        }
        boolean shadowed = sessions.call(target, true, client -> client.listTools().tools())
                .stream()
                .anyMatch(tool -> localName.equals(tool.name()));
        if (shadowed) {
            return Optional.empty();
        }
        return resource;
    }

    private static List<McpSchema.Resource> resources(McpSyncClient client) {
        McpSchema.ServerCapabilities capabilities = client.getServerCapabilities();
        if (capabilities == null || capabilities.resources() == null) {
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
     * Returns the server a tool name starts with. Server and tool names may both contain dots, so the longest
     * configured server name followed by a dot wins.
     */
    private static String serverName(McpCallTemplate template, String qualified, String toolName) {
        String match = null;
        for (String candidate : template.mcpServers().keySet()) {
            boolean prefix = qualified.startsWith(candidate + NAME_SEPARATOR)
                    && qualified.length() > candidate.length() + 1;
            if (prefix && (match == null || candidate.length() > match.length())) {
                match = candidate;
            }
        }
        if (match == null) {
            throw new IllegalArgumentException("Tool '" + toolName + "' does not name a server of manual '"
                    + template.name() + "'; expected 'server.tool' with a server in " + template.mcpServers()
                            .keySet());
        }
        return match;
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

    private static String errorCode(McpError error) {
        McpSchema.JSONRPCResponse.JSONRPCError details = error.getJsonRpcError();
        if (details == null || details.code() == null) {
            return "";
        }
        return " (error " + details.code() + ")";
    }
}
