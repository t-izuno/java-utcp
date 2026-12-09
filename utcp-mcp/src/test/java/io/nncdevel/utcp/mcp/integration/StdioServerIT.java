package io.nncdevel.utcp.mcp.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.Utcp;
import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.data.UtcpClientConfig;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.mcp.McpCallTemplate;
import io.nncdevel.utcp.mcp.McpCommunicationProtocol;
import io.nncdevel.utcp.mcp.StdioTestServer;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Starts an MCP server built with the MCP Java SDK as a child process over stdio, registers it as a manual, and calls
 * its tools and resources through the public API only.
 */
class StdioServerIT {

    private static final long EXIT_WAIT_SECONDS = 10;

    private static final Duration SHORT_TIMEOUT = Duration.ofSeconds(3);

    @TempDir
    Path rootDir;

    @Test
    void registersServerFromConfigFileAndCallsTools() throws IOException {
        Files.createDirectories(rootDir.resolve("work"));
        Map<String, Object> server = serverEntry();
        server.put("cwd", "work");
        server.put("env", Map.of("CONFIGURED", "${SECRET}"));
        Path configFile = rootDir.resolve("utcp.json");
        Files.writeString(configFile, UtcpRegistry.defaultRegistry().jsonCodec().writeJson(Map.of("variables", Map.of(
                "local_SECRET", "from-config"), "manual_call_templates", List.of(manual("local", server, true)))));

        try (UtcpClient client = Utcp.createClient(rootDir, configFile)) {
            assertThat(client.searchTools("adds two numbers", 1)).extracting(Tool::name).containsExactly(
                    "local.test.add");

            assertThat(client.callTool("local.test.echo", Map.of("message", "hello"))).isEqualTo("hello");
            assertThat(client.callTool("local.test.add", Map.of("a", 2, "b", 3))).isEqualTo(Map.of("sum", 5));
            assertThat(client.callTool("local.test.multi", Map.of())).isEqualTo(List.of("first", 7));
            assertThat(client.callTool("local.test.resource_config", Map.of())).isEqualTo(Map.of("contents", List.of(
                    Map.of("uri", "file:///config.txt", "mimeType", "text/plain", "text", "debug=true"))));

            Map<?, ?> process = (Map<?, ?>) client.callTool("local.test.process", Map.of());
            assertThat(process.get("configured")).isEqualTo("from-config");
            assertThat(Path.of((String) process.get("cwd")).toRealPath()).isEqualTo(rootDir.resolve("work")
                    .toRealPath());
        }
    }

    @Test
    void streamingCallYieldsTheSingleResult() {
        try (UtcpClient client = createClient();
                ToolStream stream = client.callToolStreaming("local.test.echo", Map.of("message", "once"))) {
            assertThat(stream).toIterable().containsExactly("once");
        }
    }

    @Test
    void reportsErrorResultOfTheServerAsException() {
        try (UtcpClient client = createClient()) {
            assertThatThrownBy(() -> client.callTool("local.test.fail", Map.of()))
                    .isInstanceOf(UtcpException.class)
                    .hasMessageContaining("boom");
        }
    }

    @Test
    void deregisteringTheManualStopsTheServerProcess() throws Exception {
        try (UtcpClient client = createClient()) {
            Map<?, ?> process = (Map<?, ?>) client.callTool("local.test.process", Map.of());
            ProcessHandle server = ProcessHandle.of(((Number) process.get("pid")).longValue()).orElseThrow();

            assertThat(client.deregisterManual("local")).isTrue();

            server.onExit().get(EXIT_WAIT_SECONDS, TimeUnit.SECONDS);
            assertThat(server.isAlive()).isFalse();
            assertThatThrownBy(() -> client.callTool("local.test.echo", Map.of("message", "gone"))).isInstanceOf(
                    IllegalArgumentException.class);
        }
    }

    /**
     * A command that cannot start is reported only when the session times out, so the client is created with a registry
     * whose protocol gives up after a short time.
     */
    @Test
    void reportsCommandThatCannotStartAsFailedRegistration() {
        UtcpRegistry registry = UtcpRegistry.defaultRegistry();
        registry.registerCommunicationProtocolFactory(McpCallTemplate.TYPE, () -> new McpCommunicationProtocol(registry
                .httpClientFactory(), registry.jsonCodec(), SHORT_TIMEOUT), true);
        Map<String, Object> server = new LinkedHashMap<>();
        server.put("command", rootDir.resolve("missing-server").toString());
        try (UtcpClient client = Utcp.createClient(rootDir, UtcpClientConfig.defaults(), registry)) {
            RegisterManualResult result = client.registerManual(registry.callTemplateFromMap(manual("broken", server,
                    false)));

            assertThat(result.success()).isFalse();
            assertThat(result.errors()).singleElement().asString().startsWith("MCP server 'test'");
            assertThat(client.searchTools("", 0)).isEmpty();
        }
    }

    @Test
    void closingTheClientStopsTheServerProcess() throws Exception {
        UtcpClient client = createClient();
        Map<?, ?> process = (Map<?, ?>) client.callTool("local.test.process", Map.of());
        ProcessHandle server = ProcessHandle.of(((Number) process.get("pid")).longValue()).orElseThrow();

        client.close();

        server.onExit().get(Duration.ofSeconds(EXIT_WAIT_SECONDS).toMillis(), TimeUnit.MILLISECONDS);
        assertThat(server.isAlive()).isFalse();
    }

    private UtcpClient createClient() {
        return Utcp.createClient(rootDir, Map.of("manual_call_templates", List.of(manual("local", serverEntry(),
                false))));
    }

    private static Map<String, Object> serverEntry() {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("command", Path.of(System.getProperty("java.home"), "bin", "java").toString());
        entry.put("args", List.of("-cp", System.getProperty("java.class.path"), StdioTestServer.class.getName()));
        return entry;
    }

    private static Map<String, Object> manual(String name, Map<String, Object> server, boolean resources) {
        Map<String, Object> manual = new LinkedHashMap<>();
        manual.put("name", name);
        manual.put("call_template_type", "mcp");
        manual.put("config", Map.of("mcpServers", Map.of("test", server)));
        manual.put("register_resources_as_tools", resources);
        return manual;
    }
}
