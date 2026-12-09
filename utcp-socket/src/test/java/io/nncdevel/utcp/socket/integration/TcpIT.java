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
import io.nncdevel.utcp.socket.TcpServer;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Registers a manual served by a TCP server on loopback, searches its tools, and calls tools of every framing strategy
 * through the public API only.
 */
class TcpIT {

    private static final String OVERSIZED = "x".repeat(100);

    @TempDir
    Path rootDir;

    /** Serves the manual and echoes every other request, framed with a 4-byte big-endian length prefix. */
    private TcpServer manualServer;

    /** Answers {@code got <request>} to every newline-delimited request. */
    private TcpServer delimiterServer;

    /** Answers the 4-byte request {@code PING} with the 4-byte response {@code PONG}. */
    private TcpServer fixedLengthServer;

    /** Reads the 4-byte request {@code LIST}, writes three lines, and closes the connection. */
    private TcpServer streamServer;

    /** Reads until the client closes the connection and never answers. */
    private TcpServer silentServer;

    /** Answers every request with a length-prefixed response longer than the tool accepts. */
    private TcpServer oversizedServer;

    private final List<String> echoedRequests = new CopyOnWriteArrayList<>();

    @BeforeEach
    void startServers() throws IOException {
        manualServer = new TcpServer(this::serveManualAndEcho);
        delimiterServer = new TcpServer(TcpIT::answerDelimited);
        fixedLengthServer = new TcpServer((in, out) -> {
            if ("PING".equals(new String(in.readNBytes(4), StandardCharsets.UTF_8))) {
                out.write("PONG".getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
        });
        streamServer = new TcpServer((in, out) -> {
            in.readNBytes(4);
            out.write("a\nb\nc".getBytes(StandardCharsets.UTF_8));
            out.flush();
        });
        silentServer = new TcpServer((in, out) -> in.readAllBytes());
        oversizedServer = new TcpServer((in, out) -> {
            readLengthPrefixed(in);
            writeLengthPrefixed(out, OVERSIZED.getBytes(StandardCharsets.UTF_8));
        });
    }

    @AfterEach
    void stopServers() throws IOException {
        for (TcpServer server : List.of(manualServer, delimiterServer, fixedLengthServer, streamServer, silentServer,
                oversizedServer)) {
            server.close();
        }
    }

    @Test
    void registersManualFromConfigAndCallsToolsOfEveryFraming() {
        try (UtcpClient client = Utcp.createClient(rootDir, config("127.0.0.1"))) {
            assertThat(client.searchTools("echo arguments", 1)).extracting(Tool::name).containsExactly("sock.echo");
            assertThat(client.searchTools("", 0)).extracting(Tool::name).containsExactlyInAnyOrder("sock.echo",
                    "sock.greet", "sock.ping", "sock.list", "sock.slow", "sock.big");

            assertThat(client.callTool("sock.echo", Map.of("city", "Tokyo"))).isEqualTo("{\"city\":\"Tokyo\"}");
            assertThat(client.callTool("sock.greet", Map.of("name", "Ann"))).isEqualTo("got name=Ann");
            assertThat(client.callTool("sock.ping", Map.of())).isEqualTo("PONG");
            assertThat(client.callTool("sock.list", Map.of())).isEqualTo("a\nb\nc");
        }
        assertThat(echoedRequests).containsExactly("{\"type\":\"utcp\"}", "{\"city\":\"Tokyo\"}");
    }

    @Test
    void registersManualFromConfigFileWithHostVariable() throws IOException {
        Path configFile = rootDir.resolve("utcp.json");
        Files.writeString(configFile, """
                {
                  "variables": {"sock_HOST": "127.0.0.1"},
                  "manual_call_templates": [
                    {"name": "sock", "call_template_type": "tcp", "host": "${HOST}", "port": %d,
                     "framing_strategy": "length_prefix"}
                  ]
                }
                """.formatted(manualServer.port()));

        try (UtcpClient client = Utcp.createClient(rootDir, configFile)) {
            assertThat(client.callTool("sock.echo", Map.of("n", 1))).isEqualTo("{\"n\":1}");
        }
    }

    @Test
    void streamingCallYieldsTheWholeResponseOnce() {
        try (UtcpClient client = Utcp.createClient(rootDir, config("127.0.0.1"));
                ToolStream stream = client.callToolStreaming("sock.greet", Map.of("name", "Bo"))) {
            assertThat(stream).toIterable().containsExactly("got name=Bo");
        }
    }

    @Test
    void registersManualAfterCreationAndDeregistersIt() {
        UtcpRegistry registry = UtcpRegistry.defaultRegistry();
        try (UtcpClient client = Utcp.createClient(rootDir, Map.of())) {
            RegisterManualResult result = client.registerManual(registry.callTemplateFromMap(manualTemplate(
                    "127.0.0.1")));

            assertThat(result.success()).as(String.valueOf(result.errors())).isTrue();
            assertThat(result.discoveryUrl()).hasToString("tcp://127.0.0.1:" + manualServer.port());
            assertThat(client.deregisterManual("sock")).isTrue();
            assertThat(client.searchTools("echo", 10)).isEmpty();
            assertThatThrownBy(() -> client.callTool("sock.echo", Map.of())).isInstanceOf(
                    IllegalArgumentException.class);
        }
    }

    @Test
    void reportsUnreachableServerAsFailedRegistration() throws IOException {
        UtcpRegistry registry = UtcpRegistry.defaultRegistry();
        try (UtcpClient client = Utcp.createClient(rootDir, Map.of())) {
            RegisterManualResult result = client.registerManual(registry.callTemplateFromMap(Map.of("name", "gone",
                    "call_template_type", "tcp", "host", "127.0.0.1", "port", TcpServer.closedPort(),
                    "framing_strategy", "length_prefix", "timeout", 2000)));

            assertThat(result.success()).isFalse();
            assertThat(result.errors()).hasSize(1);
            assertThat(client.searchTools("", 0)).isEmpty();
        }
    }

    @Test
    void reportsServerThatNeverAnswersAsTimeout() {
        try (UtcpClient client = Utcp.createClient(rootDir, config("127.0.0.1"))) {
            assertThatThrownBy(() -> client.callTool("sock.slow", Map.of()))
                    .isInstanceOf(UtcpException.class)
                    .hasMessageContaining("timed out after 300 ms");
        }
    }

    @Test
    void rejectsResponseLargerThanTheToolAccepts() {
        try (UtcpClient client = Utcp.createClient(rootDir, config("127.0.0.1"))) {
            assertThatThrownBy(() -> client.callTool("sock.big", Map.of()))
                    .isInstanceOf(UtcpException.class)
                    .hasMessageContaining("exceeds max_response_size (10 bytes)");
        }
    }

    private Map<String, Object> config(String host) {
        return Map.of("manual_call_templates", List.of(manualTemplate(host)));
    }

    private Map<String, Object> manualTemplate(String host) {
        return Map.of("name", "sock", "call_template_type", "tcp", "host", host, "port", manualServer.port(),
                "framing_strategy", "length_prefix");
    }

    private void serveManualAndEcho(InputStream in, OutputStream out) throws IOException {
        String request = new String(readLengthPrefixed(in), StandardCharsets.UTF_8);
        echoedRequests.add(request);
        String response = request;
        if (request.contains("\"utcp\"")) {
            response = manual();
        }
        writeLengthPrefixed(out, response.getBytes(StandardCharsets.UTF_8));
    }

    private static void answerDelimited(InputStream in, OutputStream out) throws IOException {
        ByteArrayOutputStream request = new ByteArrayOutputStream();
        for (int b = in.read(); b >= 0 && b != '\n'; b = in.read()) {
            request.write(b);
        }
        out.write(("got " + request.toString(StandardCharsets.UTF_8) + "\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    private static byte[] readLengthPrefixed(InputStream in) throws IOException {
        DataInputStream input = new DataInputStream(in);
        return input.readNBytes(input.readInt());
    }

    private static void writeLengthPrefixed(OutputStream out, byte[] payload) throws IOException {
        DataOutputStream output = new DataOutputStream(out);
        output.writeInt(payload.length);
        output.write(payload);
        output.flush();
    }

    private String manual() {
        return """
                {
                  "tools": [
                    {"name": "echo", "description": "Echo the arguments as JSON", "tags": ["echo"],
                     "inputs": {"type": "object", "properties": {"city": {"type": "string"}}},
                     "tool_call_template": {"name": "sock", "call_template_type": "tcp", "host": "127.0.0.1",
                       "port": %d, "framing_strategy": "length_prefix"}},
                    {"name": "greet", "description": "Greet a person",
                     "tool_call_template": {"name": "sock", "call_template_type": "tcp", "host": "127.0.0.1",
                       "port": %d, "framing_strategy": "delimiter", "message_delimiter": "\\\\n",
                       "request_data_format": "text", "request_data_template": "name=UTCP_ARG_name_UTCP_ARG"}},
                    {"name": "ping", "description": "Ping with fixed-length messages",
                     "tool_call_template": {"name": "sock", "call_template_type": "tcp", "host": "127.0.0.1",
                       "port": %d, "framing_strategy": "fixed_length", "fixed_message_length": 4,
                       "request_data_format": "text", "request_data_template": "PING"}},
                    {"name": "list", "description": "List lines until the server closes",
                     "tool_call_template": {"name": "sock", "call_template_type": "tcp", "host": "127.0.0.1",
                       "port": %d, "framing_strategy": "stream", "request_data_format": "text",
                       "request_data_template": "LIST"}},
                    {"name": "slow", "description": "Never answers",
                     "tool_call_template": {"name": "sock", "call_template_type": "tcp", "host": "127.0.0.1",
                       "port": %d, "framing_strategy": "length_prefix", "timeout": 300}},
                    {"name": "big", "description": "Answers too much",
                     "tool_call_template": {"name": "sock", "call_template_type": "tcp", "host": "127.0.0.1",
                       "port": %d, "framing_strategy": "length_prefix", "max_response_size": 10}},
                    {"name": "forbidden", "description": "Uses a protocol the manual does not allow",
                     "tool_call_template": {"name": "sock", "call_template_type": "udp", "host": "127.0.0.1",
                       "port": %d}}
                  ]
                }
                """.formatted(manualServer.port(), delimiterServer.port(), fixedLengthServer.port(),
                streamServer.port(), silentServer.port(), oversizedServer.port(), manualServer.port());
    }
}
