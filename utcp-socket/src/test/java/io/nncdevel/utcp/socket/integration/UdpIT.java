package io.nncdevel.utcp.socket.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.Utcp;
import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Registers a manual served by a UDP server on loopback, searches its tools, and calls them through the public API
 * only.
 */
class UdpIT {

    private static final byte[] RAW = {(byte) 0xFF, 0, 1};

    @TempDir
    Path rootDir;

    private UdpServer server;

    @BeforeEach
    void startServer() throws IOException {
        server = new UdpServer(this::answer);
    }

    @AfterEach
    void stopServer() {
        server.close();
    }

    @Test
    void registersManualFromConfigAndCallsTools() {
        try (UtcpClient client = createClient()) {
            assertThat(client.searchTools("echo arguments", 1)).extracting(Tool::name).containsExactly("dgram.echo");

            assertThat(client.callTool("dgram.echo", Map.of("city", "Kyoto"))).isEqualTo("{\"city\":\"Kyoto\"}");
            assertThat(client.callTool("dgram.parts", Map.of())).isEqualTo("first-second");
            assertThat(client.callTool("dgram.greet", Map.of("name", "Ann"))).isEqualTo("hello Ann");
            assertThat(client.callTool("dgram.raw", Map.of())).isEqualTo(Base64.getEncoder().encodeToString(RAW));
            assertThat(client.callTool("dgram.notify", Map.of())).isEqualTo("");
        }
        assertThat(server.received()).startsWith("{\"type\":\"utcp\"}", "{\"city\":\"Kyoto\"}", "PARTS",
                "GREET Ann", "RAW");
    }

    @Test
    void streamingCallYieldsTheWholeResponseOnce() {
        try (UtcpClient client = createClient();
                ToolStream stream = client.callToolStreaming("dgram.parts", Map.of())) {
            assertThat(stream).toIterable().containsExactly("first-second");
        }
    }

    @Test
    void registersManualAfterCreationAndDeregistersIt() {
        UtcpRegistry registry = UtcpRegistry.defaultRegistry();
        try (UtcpClient client = Utcp.createClient(rootDir, Map.of())) {
            RegisterManualResult result = client.registerManual(registry.callTemplateFromMap(manualTemplate(server
                    .port())));

            assertThat(result.success()).as(String.valueOf(result.errors())).isTrue();
            assertThat(result.discoveryUrl()).hasToString("udp://127.0.0.1:" + server.port());
            assertThat(client.deregisterManual("dgram")).isTrue();
            assertThatThrownBy(() -> client.callTool("dgram.echo", Map.of())).isInstanceOf(
                    IllegalArgumentException.class);
        }
    }

    @Test
    void reportsMissingDatagramsAsTimeout() {
        try (UtcpClient client = createClient()) {
            assertThatThrownBy(() -> client.callTool("dgram.short", Map.of()))
                    .isInstanceOf(UtcpException.class)
                    .hasMessageContaining("Received 1 of 2 UDP datagrams");
        }
    }

    @Test
    void reportsServerThatNeverAnswersAsFailedRegistration() throws IOException {
        UtcpRegistry registry = UtcpRegistry.defaultRegistry();
        try (UdpServer silent = new UdpServer(request -> List.of());
                UtcpClient client = Utcp.createClient(rootDir, Map.of())) {
            RegisterManualResult result = client.registerManual(registry.callTemplateFromMap(Map.of("name",
                    "silent", "call_template_type", "udp", "host", "127.0.0.1", "port", silent.port(), "timeout",
                    300)));

            assertThat(result.success()).isFalse();
            assertThat(result.errors()).singleElement().asString().contains("Received 0 of 1");
            assertThat(silent.received()).containsExactly("{\"type\":\"utcp\"}");
        }
    }

    private UtcpClient createClient() {
        return Utcp.createClient(rootDir, Map.of("manual_call_templates", List.of(manualTemplate(server.port()))));
    }

    private static Map<String, Object> manualTemplate(int port) {
        return Map.of("name", "dgram", "call_template_type", "udp", "host", "127.0.0.1", "port", port);
    }

    private List<byte[]> answer(String request) {
        if (request.contains("\"utcp\"")) {
            return List.of(utf8(manual()));
        }
        if (request.startsWith("GREET ")) {
            return List.of(utf8("hello " + request.substring("GREET ".length())));
        }
        return switch (request) {
            case "PARTS" -> List.of(utf8("first-"), utf8("second"));
            case "RAW" -> List.of(RAW);
            case "NOTIFY" -> List.of();
            case "SHORT" -> List.of(utf8("only one"));
            default -> List.of(utf8(request));
        };
    }

    private static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private String manual() {
        return """
                {
                  "tools": [
                    {"name": "echo", "description": "Echo the arguments as JSON",
                     "tool_call_template": {"name": "dgram", "call_template_type": "udp", "host": "127.0.0.1",
                       "port": %1$d}},
                    {"name": "parts", "description": "Answer in two datagrams",
                     "tool_call_template": {"name": "dgram", "call_template_type": "udp", "host": "127.0.0.1",
                       "port": %1$d, "number_of_response_datagrams": 2, "request_data_format": "text",
                       "request_data_template": "PARTS"}},
                    {"name": "greet", "description": "Greet a person",
                     "tool_call_template": {"name": "dgram", "call_template_type": "udp", "host": "127.0.0.1",
                       "port": %1$d, "request_data_format": "text",
                       "request_data_template": "GREET UTCP_ARG_name_UTCP_ARG"}},
                    {"name": "raw", "description": "Answer raw bytes",
                     "tool_call_template": {"name": "dgram", "call_template_type": "udp", "host": "127.0.0.1",
                       "port": %1$d, "request_data_format": "text", "request_data_template": "RAW",
                       "response_byte_format": null}},
                    {"name": "notify", "description": "Send without an answer",
                     "tool_call_template": {"name": "dgram", "call_template_type": "udp", "host": "127.0.0.1",
                       "port": %1$d, "number_of_response_datagrams": 0, "request_data_format": "text",
                       "request_data_template": "NOTIFY"}},
                    {"name": "short", "description": "Answer fewer datagrams than expected",
                     "tool_call_template": {"name": "dgram", "call_template_type": "udp", "host": "127.0.0.1",
                       "port": %1$d, "number_of_response_datagrams": 2, "timeout": 300,
                       "request_data_format": "text", "request_data_template": "SHORT"}}
                  ]
                }
                """.formatted(server.port());
    }
}
