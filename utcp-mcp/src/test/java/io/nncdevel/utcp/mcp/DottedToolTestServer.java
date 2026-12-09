package io.nncdevel.utcp.mcp;

import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import tools.jackson.databind.json.JsonMapper;

/**
 * An MCP server over stdio whose tools {@code identify} and {@code b.identify} both return the value of the environment
 * variable {@code CONFIGURED}, so a test can tell which server a call reached. The dotted name lets a server {@code a}
 * expose {@code a.b.identify}, which starts with the name of a server {@code a.b}.
 */
public final class DottedToolTestServer {

    private DottedToolTestServer() {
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
                .serverInfo("dotted-tool-test-server", "1.0.0")
                .capabilities(McpSchema.ServerCapabilities.builder().tools(true).build())
                .tools(identify("identify"), identify("b.identify"))
                .build();
        new CountDownLatch(1).await();
    }

    private static McpServerFeatures.SyncToolSpecification identify(String name) {
        return McpServerFeatures.SyncToolSpecification.builder()
                .tool(McpSchema.Tool.builder(name, Map.of("type", "object", "properties", Map.of()))
                        .description("Returns CONFIGURED")
                        .build())
                .callHandler((exchange, request) -> McpSchema.CallToolResult.builder()
                        .addContent(McpSchema.TextContent.builder(String.valueOf(System.getenv("CONFIGURED")))
                                .build())
                        .build())
                .build();
    }
}
