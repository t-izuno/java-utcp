package io.nncdevel.utcp.mcp;

import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.json.JsonMapper;

/**
 * An MCP server built with the SDK's server API, started by the tests as a child process over stdio.
 *
 * <p>
 * Tools: {@code echo} (text), {@code add} (structured output), {@code json_text} and {@code number_text} (text that is
 * JSON), {@code multi} (two text items), {@code image} (non-text content), {@code empty} (no content), {@code fail}
 * ({@code isError}), {@code process} (pid, working directory, and selected environment variables), {@code crash} (exits
 * the process), and {@code resource_shadowed}, whose name equals the tool name of the resource {@code shadowed}.
 * Resources: {@code config}, {@code shadowed}, and {@code crash} (exits the process when read).
 */
public final class StdioTestServer {

    private static final Map<String, Object> OBJECT_SCHEMA = Map.of("type", "object", "properties", Map.of());

    private StdioTestServer() {
    }

    /**
     * Starts the server and serves until the process is stopped.
     *
     * @param args ignored
     * @throws InterruptedException never in practice; the main thread waits forever
     */
    public static void main(String[] args) throws InterruptedException {
        McpJsonMapper mapper = new JacksonMcpJsonMapper(JsonMapper.builder().build());
        McpServer.sync(new StdioServerTransportProvider(mapper))
                .serverInfo("stdio-test-server", "1.0.0")
                .capabilities(McpSchema.ServerCapabilities.builder().tools(true).resources(false, false).build())
                .tools(tool("echo", "Echoes the message", request -> text(String.valueOf(request.arguments().get(
                        "message")))),
                        McpServerFeatures.SyncToolSpecification.builder()
                                .tool(McpSchema.Tool.builder("add", OBJECT_SCHEMA)
                                        .description("Adds two numbers")
                                        .outputSchema(Map.of("type", "object", "properties", Map.of("sum", Map.of(
                                                "type", "number"))))
                                        .build())
                                .callHandler((exchange, request) -> {
                                    long sum = ((Number) request.arguments().get("a")).longValue()
                                            + ((Number) request.arguments().get("b")).longValue();
                                    return McpSchema.CallToolResult.builder()
                                            .structuredContent(Map.of("sum", sum))
                                            .addContent(McpSchema.TextContent.builder(String.valueOf(sum)).build())
                                            .build();
                                })
                                .build(),
                        tool("json_text", "Returns JSON text", request -> text("{\"a\": [1, 2]}")),
                        tool("number_text", "Returns a number as text", request -> text("42")),
                        tool("multi", "Returns two items", request -> McpSchema.CallToolResult.builder()
                                .addContent(McpSchema.TextContent.builder("first").build())
                                .addContent(McpSchema.TextContent.builder("7").build())
                                .build()),
                        tool("image", "Returns an image", request -> McpSchema.CallToolResult.builder()
                                .addContent(McpSchema.ImageContent.builder("aGVsbG8=", "image/png").build())
                                .build()),
                        tool("empty", "Returns no content", request -> McpSchema.CallToolResult.builder().build()),
                        tool("fail", "Always fails", request -> McpSchema.CallToolResult.builder()
                                .addContent(McpSchema.TextContent.builder("boom").build())
                                .isError(true)
                                .build()),
                        tool("process", "Describes the process", request -> McpSchema.CallToolResult.builder()
                                .structuredContent(Map.of("pid", ProcessHandle.current().pid(), "cwd", Path.of("")
                                        .toAbsolutePath().toString(), "envNames", List.copyOf(System.getenv().keySet()),
                                        "configured", String.valueOf(System.getenv("CONFIGURED"))))
                                .build()),
                        tool("crash", "Exits the process", request -> {
                            Runtime.getRuntime().halt(1);
                            return text("unreachable");
                        }),
                        tool("resource_shadowed", "A tool that shadows a resource", request -> text("tool wins")))
                .resources(resource("config", "file:///config.txt", "The configuration", "debug=true"), resource(
                        "shadowed", "file:///shadowed.txt", null, "resource"), crashingResource())
                .build();
        new CountDownLatch(1).await();
    }

    private static McpServerFeatures.SyncToolSpecification tool(String name, String description,
            Function<McpSchema.CallToolRequest, McpSchema.CallToolResult> handler) {
        return McpServerFeatures.SyncToolSpecification.builder()
                .tool(McpSchema.Tool.builder(name, OBJECT_SCHEMA).description(description).build())
                .callHandler((exchange, request) -> handler.apply(request))
                .build();
    }

    private static McpServerFeatures.SyncResourceSpecification crashingResource() {
        return new McpServerFeatures.SyncResourceSpecification(McpSchema.Resource.builder("file:///crash.txt", "crash")
                .mimeType("text/plain")
                .build(), (exchange, request) -> {
                    Runtime.getRuntime().halt(1);
                    throw new IllegalStateException("unreachable");
                });
    }

    private static McpSchema.CallToolResult text(String text) {
        return McpSchema.CallToolResult.builder().addContent(McpSchema.TextContent.builder(text).build()).build();
    }

    private static McpServerFeatures.SyncResourceSpecification resource(String name, String uri,
            @Nullable String description,
            String text) {
        McpSchema.Resource.Builder resource = McpSchema.Resource.builder(uri, name).mimeType("text/plain");
        if (description != null) {
            resource.description(description);
        }
        return new McpServerFeatures.SyncResourceSpecification(resource.build(),
                (exchange, request) -> McpSchema.ReadResourceResult
                        .builder(List.of(McpSchema.TextResourceContents.builder(uri, text)
                                .mimeType("text/plain")
                                .build()))
                        .build());
    }
}
