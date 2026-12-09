package io.nncdevel.utcp.websocket.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.Utcp;
import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.registry.UtcpRegistry;
import io.nncdevel.utcp.websocket.TestWebSocketServer;
import io.nncdevel.utcp.websocket.TestWebSocketServer.Accept;
import io.nncdevel.utcp.websocket.TestWebSocketServer.Connection;
import io.nncdevel.utcp.websocket.TestWebSocketServer.Handshake;
import io.nncdevel.utcp.websocket.TestWebSocketServer.Reply;
import io.nncdevel.utcp.websocket.TestWebSocketServer.Status;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Registers a manual served by a WebSocket server on loopback, searches its tools, and calls and streams them through
 * the public API only.
 */
class WebSocketIT {

    private static final long WAIT_SECONDS = 10;

    private static final int SERVER_ERROR = 500;

    @TempDir
    Path rootDir;

    private TestWebSocketServer server;

    /** Opened by the test after it has received the first streamed message; the server sends the rest only then. */
    private final CountDownLatch firstMessageReceived = new CountDownLatch(1);

    @BeforeEach
    void startServer() throws IOException {
        server = TestWebSocketServer.start(this::reply);
    }

    @AfterEach
    void stopServer() throws IOException {
        firstMessageReceived.countDown();
        server.close();
    }

    @Test
    void registersManualFromConfigAndCallsTools() {
        try (UtcpClient client = createClient()) {
            assertThat(client.searchTools("echo arguments", 1)).extracting(Tool::name).containsExactly("ws.echo");

            assertThat(client.callTool("ws.echo", Map.of("city", "Tokyo"))).isEqualTo(Map.of("city", "Tokyo"));
            assertThat(client.callTool("ws.greet", Map.of("name", "Ann"))).isEqualTo("hello Ann");
            assertThat(client.callTool("ws.lookup", Map.of("key", "a\"b", "X-Tenant", "blue"))).isEqualTo(Map.of(
                    "op", "lookup", "key", "a\"b"));
        }
        assertThat(server.handshakes()).filteredOn(handshake -> handshake.target().equals("/echo"))
                .extracting(handshake -> handshake.header("X-Tenant"))
                .contains("blue");
    }

    @Test
    void reusesOneConnectionForCallsWithTheSameHandshake() {
        try (UtcpClient client = createClient()) {
            client.callTool("ws.echo", Map.of("n", 1));
            client.callTool("ws.echo", Map.of("n", 2));
            client.callTool("ws.greet", Map.of("name", "Bo"));
        }
        assertThat(server.handshakes()).filteredOn(handshake -> handshake.target().equals("/echo")).hasSize(1);
    }

    @Test
    void streamsMessagesAsTheyArriveUntilTheServerCloses() {
        try (UtcpClient client = createClient();
                ToolStream stream = client.callToolStreaming("ws.watch", Map.of("job", "j1"))) {
            assertThat(stream.next()).isEqualTo(Map.of("step", "started"));
            firstMessageReceived.countDown();
            assertThat(stream).toIterable().containsExactly(Map.of("step", "done"));
        }
    }

    @Test
    void registersManualAfterCreationAndDeregistersIt() {
        UtcpRegistry registry = UtcpRegistry.defaultRegistry();
        try (UtcpClient client = Utcp.createClient(rootDir, Map.of())) {
            RegisterManualResult result = client.registerManual(registry.callTemplateFromMap(Map.of("name", "ws",
                    "call_template_type", "websocket", "url", server.url("/utcp"))));

            assertThat(result.success()).as(String.valueOf(result.errors())).isTrue();
            assertThat(client.deregisterManual("ws")).isTrue();
            assertThatThrownBy(() -> client.callTool("ws.echo", Map.of())).isInstanceOf(
                    IllegalArgumentException.class);
        }
    }

    @Test
    void reportsRejectedHandshakeAsFailedRegistration() {
        RegisterManualResult result = register(server.url("/broken"));

        assertThat(result.success()).isFalse();
        assertThat(result.errors()).singleElement().asString().contains(String.valueOf(SERVER_ERROR));
    }

    @Test
    void refusesPlainWebSocketToARemoteHost() {
        RegisterManualResult result = register("ws://utcp.example.com/utcp");

        assertThat(result.success()).isFalse();
        assertThat(result.errors()).singleElement().asString().contains("not allowed");
    }

    @Test
    void reportsServerThatNeverAnswersAsTimeout() {
        try (UtcpClient client = createClient()) {
            assertThatThrownBy(() -> client.callTool("ws.slow", Map.of()))
                    .isInstanceOf(UtcpException.class)
                    .hasMessage("No WebSocket message arrived within 1 s");
        }
    }

    private UtcpClient createClient() {
        return Utcp.createClient(rootDir, Map.of("manual_call_templates", List.of(Map.of("name", "ws",
                "call_template_type", "websocket", "url", server.url("/utcp")))));
    }

    private RegisterManualResult register(String url) {
        UtcpRegistry registry = UtcpRegistry.defaultRegistry();
        try (UtcpClient client = Utcp.createClient(rootDir, Map.of())) {
            return client.registerManual(registry.callTemplateFromMap(Map.of("name", "ws", "call_template_type",
                    "websocket", "url", url)));
        }
    }

    private Reply reply(Handshake handshake) {
        return switch (handshake.target()) {
            case "/utcp" -> new Accept(connection -> answerOnce(connection, manual()));
            case "/echo" -> new Accept(WebSocketIT::echoAll);
            case "/events" -> new Accept(this::sendEvents);
            case "/silent" -> new Accept(WebSocketIT::awaitClose);
            default -> new Status(SERVER_ERROR, null);
        };
    }

    private static void answerOnce(Connection connection, String answer) throws IOException {
        if (connection.receiveText() != null) {
            connection.sendText(answer);
        }
    }

    private static void echoAll(Connection connection) throws IOException {
        for (String text = connection.receiveText(); text != null; text = connection.receiveText()) {
            connection.sendText(text);
        }
    }

    private static void awaitClose(Connection connection) throws IOException {
        while (connection.receiveText() != null) {
            // Never answers; the client gives up and closes the connection.
        }
    }

    private void sendEvents(Connection connection) throws IOException {
        if (connection.receiveText() == null) {
            return;
        }
        connection.sendText("{\"step\": \"started\"}");
        try {
            if (!firstMessageReceived.await(WAIT_SECONDS, TimeUnit.SECONDS)) {
                throw new IOException("The client did not receive the first message in time");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Interrupted while waiting for the client");
        }
        connection.sendText("{\"step\": \"done\"}");
    }

    private String manual() {
        return """
                {
                  "tools": [
                    {"name": "echo", "description": "Echo the arguments as JSON",
                     "tool_call_template": {"call_template_type": "websocket", "url": "%1$s",
                       "response_format": "json"}},
                    {"name": "greet", "description": "Greet a person",
                     "tool_call_template": {"call_template_type": "websocket", "url": "%1$s",
                       "message": "hello UTCP_ARG_name_UTCP_ARG", "response_format": "text"}},
                    {"name": "lookup", "description": "Look up a key for a tenant",
                     "tool_call_template": {"call_template_type": "websocket", "url": "%1$s",
                       "message": {"op": "lookup", "key": "UTCP_ARG_key_UTCP_ARG"}, "header_fields": ["X-Tenant"],
                       "response_format": "json"}},
                    {"name": "watch", "description": "Watch the progress of a job",
                     "tool_call_template": {"call_template_type": "websocket", "url": "%2$s",
                       "response_format": "json"}},
                    {"name": "slow", "description": "Never answers",
                     "tool_call_template": {"call_template_type": "websocket", "url": "%3$s", "timeout": 1}}
                  ]
                }
                """.formatted(server.url("/echo"), server.url("/events"), server.url("/silent"));
    }
}
