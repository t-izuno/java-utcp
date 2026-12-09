package io.nncdevel.utcp.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.data.auth.Auth;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.exception.UtcpSecurityException;
import io.nncdevel.utcp.registry.UtcpRegistry;
import io.nncdevel.utcp.security.RedirectRules;
import io.nncdevel.utcp.websocket.TestWebSocketServer.Accept;
import io.nncdevel.utcp.websocket.TestWebSocketServer.Connection;
import io.nncdevel.utcp.websocket.TestWebSocketServer.Status;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class WebSocketCommunicationProtocolTest {

    private final UtcpRegistry registry = UtcpRegistry.fromServiceLoader(getClass().getClassLoader());

    private final WebSocketCommunicationProtocol protocol = new WebSocketCommunicationProtocol(registry);

    private final UtcpClient caller = new UnusedClient();

    @AfterEach
    void closeProtocol() {
        protocol.close();
    }

    private WebSocketCallTemplate template(Map<String, ?> fields) {
        Map<String, Object> map = new HashMap<>(fields);
        map.put("call_template_type", "websocket");
        map.putIfAbsent("name", "ws");
        return (WebSocketCallTemplate) registry.callTemplateFromMap(map);
    }

    private static TestWebSocketServer echoServer() throws IOException {
        return TestWebSocketServer.accepting(connection -> {
            for (String text = connection.receiveText(); text != null; text = connection.receiveText()) {
                connection.sendText(text);
            }
        });
    }

    private static TestWebSocketServer recordingServer(List<String> received, String reply) throws IOException {
        return TestWebSocketServer.accepting(connection -> {
            for (String text = connection.receiveText(); text != null; text = connection.receiveText()) {
                received.add(text);
                connection.sendText(reply);
            }
        });
    }

    // Manual discovery

    @Test
    void registerManual_sendsTheDiscoveryMessageAndFillsMissingToolCallTemplates() throws IOException {
        List<String> received = new CopyOnWriteArrayList<>();
        try (TestWebSocketServer server = TestWebSocketServer.accepting(connection -> {
            received.add(connection.receiveText());
            connection.sendText(manualWithOtherTool("ws://127.0.0.1:1/other"));
        })) {
            WebSocketCallTemplate manualTemplate = template(Map.of("name", "weather", "url", server.url("/ws")));

            RegisterManualResult result = protocol.registerManual(caller, manualTemplate);

            assertThat(result.success()).as("errors: %s", result.errors()).isTrue();
            assertThat(received).hasSize(1);
            assertThat(registry.jsonCodec().parseJson(received.get(0))).isEqualTo(Map.of("type", "utcp"));
            assertThat(result.manual().tools()).hasSize(2);
            assertThat(result.manual().tools().get(0).toolCallTemplate()).isEqualTo(manualTemplate);
            assertThat(((WebSocketCallTemplate) result.manual().tools().get(1).toolCallTemplate()).url())
                    .isEqualTo("ws://127.0.0.1:1/other");
        }
    }

    @Test
    void registerManual_recordsTheHandshakeUrlAsTheDiscoveryUrl() throws IOException {
        try (TestWebSocketServer server = TestWebSocketServer.accepting(connection -> {
            connection.receiveText();
            connection.sendText("{\"tools\": []}");
        })) {
            RegisterManualResult result = protocol.registerManual(caller, template(Map.of("name", "weather", "url",
                    server.url("/ws"))));

            assertThat(result.discoveryUrl()).isEqualTo(URI.create(server.url("/ws")));
        }
    }

    @Test
    void registerManual_acceptsAManualSentAsABinaryMessage() throws IOException {
        try (TestWebSocketServer server = TestWebSocketServer.accepting(connection -> {
            connection.receiveText();
            connection.sendBinary("{\"tools\": []}".getBytes(StandardCharsets.UTF_8));
        })) {
            RegisterManualResult result = protocol.registerManual(caller, template(Map.of("url", server.url("/"))));

            assertThat(result.success()).as("errors: %s", result.errors()).isTrue();
            assertThat(result.manual().tools()).isEmpty();
        }
    }

    @Test
    void registerManual_withNonJsonAnswer_fails() throws IOException {
        try (TestWebSocketServer server = TestWebSocketServer.accepting(connection -> {
            connection.receiveText();
            connection.sendText("not json");
        })) {
            RegisterManualResult result = protocol.registerManual(caller, template(Map.of("url", server.url("/"))));

            assertThat(result.success()).isFalse();
            assertThat(result.errors()).isNotEmpty();
        }
    }

    @Test
    void registerManual_whenTheServerClosesWithoutAManual_fails() throws IOException {
        try (TestWebSocketServer server = TestWebSocketServer.accepting(Connection::receiveText)) {
            RegisterManualResult result = protocol.registerManual(caller, template(Map.of("url", server.url("/"))));

            assertThat(result.success()).isFalse();
            assertThat(result.errors().get(0)).contains("closed the connection without sending a manual");
        }
    }

    @Test
    void registerManual_whenTheHandshakeIsRejected_reportsTheStatus() throws IOException {
        try (TestWebSocketServer server = TestWebSocketServer.start(handshake -> new Status(403, null))) {
            RegisterManualResult result = protocol.registerManual(caller, template(Map.of("url", server.url("/"))));

            assertThat(result.success()).isFalse();
            assertThat(result.errors().get(0)).contains("status 403");
        }
    }

    @Test
    void registerManual_whenTheConnectionFails_reportsTheFailure() throws IOException {
        try (TestWebSocketServer server = failingAfterTheFirstRequest()) {
            RegisterManualResult result = protocol.registerManual(caller, template(Map.of("url", server.url("/"))));

            assertThat(result.success()).isFalse();
            assertThat(result.errors().get(0)).startsWith("The WebSocket connection failed");
        }
    }

    @Test
    void registerManual_whenInterrupted_failsAndKeepsTheInterrupt() throws IOException {
        try (TestWebSocketServer server = echoServer()) {
            WebSocketCallTemplate template = template(Map.of("url", server.url("/")));
            Thread.currentThread().interrupt();

            RegisterManualResult result = protocol.registerManual(caller, template);

            assertThat(Thread.interrupted()).isTrue();
            assertThat(result.errors()).containsExactly("Interrupted during manual discovery");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"ws://example.com/ws", "ws://localhost.evil.com/ws", "ws://127.0.0.1.evil.com/",
            "https://example.com/ws", "ws://user@127.0.0.1/"})
    void registerManual_withUrlOutsideTheTrustBoundary_failsBeforeConnecting(String url) {
        RegisterManualResult result = protocol.registerManual(caller, template(Map.of("url", url)));

        assertThat(result.success()).isFalse();
        assertThat(result.errors().get(0)).contains("not allowed");
    }

    // Tool calls

    @Test
    void callTool_withoutTemplate_sendsTheArgumentsAsJsonAndReturnsTheRawText() throws IOException {
        try (TestWebSocketServer server = echoServer()) {
            Object result = protocol.callTool(caller, "ws.echo", Map.of("a", "x", "n", 1),
                    template(Map.of("url", server.url("/"))));

            assertThat(result).isInstanceOf(String.class);
            assertThat(registry.jsonCodec().parseJson((String) result)).isEqualTo(Map.of("a", "x", "n", 1));
        }
    }

    @Test
    void callTool_withJsonFormat_parsesTheResponse() throws IOException {
        try (TestWebSocketServer server = echoServer()) {
            Object result = protocol.callTool(caller, "ws.echo", Map.of("a", List.of(1, 2)),
                    template(Map.of("url", server.url("/"), "response_format", "json")));

            assertThat(result).isEqualTo(Map.of("a", List.of(1, 2)));
        }
    }

    @Test
    void callTool_withJsonFormatAndInvalidJson_fails() throws IOException {
        try (TestWebSocketServer server = recordingServer(new ArrayList<>(), "oops")) {
            WebSocketCallTemplate template = template(Map.of("url", server.url("/"), "response_format", "json"));

            assertThatThrownBy(() -> protocol.callTool(caller, "ws.t", Map.of(), template))
                    .isInstanceOf(UtcpException.class).hasMessageContaining("not valid JSON");
        }
    }

    @Test
    void callTool_withMessageTemplate_sendsTheSubstitutedMessage() throws IOException {
        List<String> received = new CopyOnWriteArrayList<>();
        try (TestWebSocketServer server = recordingServer(received, "ok")) {
            Object result = protocol.callTool(caller, "ws.t", Map.of("device", "light_01", "value", 75),
                    template(Map.of("url", server.url("/"), "message",
                            "DEVICE:UTCP_ARG_device_UTCP_ARG VAL:UTCP_ARG_value_UTCP_ARG")));

            assertThat(result).isEqualTo("ok");
            assertThat(received).containsExactly("DEVICE:light_01 VAL:75");
        }
    }

    @Test
    void callTool_withHeaderFields_sendsThemInTheHandshakeOnly() throws IOException {
        List<String> received = new CopyOnWriteArrayList<>();
        try (TestWebSocketServer server = recordingServer(received, "ok")) {
            protocol.callTool(caller, "ws.t", Map.of("X-Trace", "abc", "q", "x"), template(Map.of(
                    "url", server.url("/"), "header_fields", List.of("X-Trace", "X-Absent"),
                    "headers", Map.of("X-Static", "1"))));

            assertThat(server.handshakes().get(0).header("X-Trace")).isEqualTo("abc");
            assertThat(server.handshakes().get(0).header("X-Static")).isEqualTo("1");
            assertThat(server.handshakes().get(0).header("X-Absent")).isNull();
            assertThat(registry.jsonCodec().parseJson(received.get(0))).isEqualTo(Map.of("q", "x"));
        }
    }

    @Test
    void callTool_withSubprotocol_requestsIt() throws IOException {
        try (TestWebSocketServer server = echoServer()) {
            protocol.callTool(caller, "ws.t", Map.of(), template(Map.of("url", server.url("/"), "protocol",
                    "utcp-v1")));

            assertThat(server.handshakes().get(0).header("Sec-WebSocket-Protocol")).isEqualTo("utcp-v1");
        }
    }

    @Test
    void callTool_withFragmentedResponse_returnsTheWholeMessage() throws IOException {
        try (TestWebSocketServer server = TestWebSocketServer.accepting(connection -> {
            connection.receiveText();
            connection.sendFragmentedText("hel", "lo ", "world");
        })) {
            Object result = protocol.callTool(caller, "ws.t", Map.of(), template(Map.of("url", server.url("/"),
                    "keep_alive", false)));

            assertThat(result).isEqualTo("hello world");
        }
    }

    static Stream<Arguments> binaryConversions() {
        return Stream.of(
                Arguments.of(Map.of(),
                        Base64.getEncoder().encodeToString("{\"v\": 1}".getBytes(StandardCharsets.UTF_8))),
                Arguments.of(Map.of("response_format", "raw"),
                        Base64.getEncoder().encodeToString("{\"v\": 1}".getBytes(StandardCharsets.UTF_8))),
                Arguments.of(Map.of("response_format", "text"), "{\"v\": 1}"),
                Arguments.of(Map.of("response_format", "json"), Map.of("v", 1)));
    }

    @ParameterizedTest
    @MethodSource("binaryConversions")
    void callTool_withBinaryResponse_convertsItByResponseFormat(Map<String, String> format, Object expected)
            throws IOException {
        try (TestWebSocketServer server = answeringWithBinary("{\"v\": 1}".getBytes(StandardCharsets.UTF_8))) {
            Map<String, Object> fields = new HashMap<>(format);
            fields.put("url", server.url("/"));

            assertThat(protocol.callTool(caller, "ws.t", Map.of(), template(fields))).isEqualTo(expected);
        }
    }

    @Test
    void callTool_withBinaryResponseInvalidAsUtf8AndTextFormat_fails() throws IOException {
        try (TestWebSocketServer server = answeringWithBinary(new byte[]{(byte) 0xC3, 0x28})) {
            WebSocketCallTemplate template = template(Map.of("url", server.url("/"), "response_format", "text"));

            assertThatThrownBy(() -> protocol.callTool(caller, "ws.t", Map.of(), template))
                    .isInstanceOf(UtcpException.class).hasMessageContaining("UTF-8");
        }
    }

    @Test
    void callTool_withObjectTemplate_substitutesNestedStringsAndWritesNonStringsAsJsonText() throws IOException {
        List<String> received = new CopyOnWriteArrayList<>();
        try (TestWebSocketServer server = recordingServer(received, "ok")) {
            protocol.callTool(caller, "ws.t", Map.of("q", "a\"b", "n", Map.of("id", 1)), template(Map.of(
                    "url", server.url("/"), "message", Map.of("type", "request", "params",
                            Map.of("q", "UTCP_ARG_q_UTCP_ARG", "list", List.of("UTCP_ARG_n_UTCP_ARG", 7))))));

            assertThat(registry.jsonCodec().parseJson(received.get(0))).isEqualTo(Map.of("type", "request",
                    "params", Map.of("q", "a\"b", "list", List.of("{\"id\":1}", 7))));
        }
    }

    @Test
    void callTool_withJsonShapedTextTemplate_escapesStringsSoNoFieldCanBeInjected() throws IOException {
        List<String> received = new CopyOnWriteArrayList<>();
        try (TestWebSocketServer server = recordingServer(received, "ok")) {
            protocol.callTool(caller, "ws.t", Map.of("q", "x\",\"admin\":true,\"y\":\""), template(Map.of(
                    "url", server.url("/"), "message", "  {\"q\": \"UTCP_ARG_q_UTCP_ARG\"}")));

            assertThat(registry.jsonCodec().parseJson(received.get(0)))
                    .isEqualTo(Map.of("q", "x\",\"admin\":true,\"y\":\""));
        }
    }

    @Test
    void callTool_withMessageLongerThan16MiB_failsWithTheLimit() throws IOException {
        try (TestWebSocketServer server = answeringWithBinary(new byte[16 * 1024 * 1024 + 1])) {
            WebSocketCallTemplate template = template(Map.of("url", server.url("/"), "keep_alive", false));

            assertThatThrownBy(() -> protocol.callTool(caller, "ws.t", Map.of(), template))
                    .isInstanceOf(UtcpException.class).hasMessageContaining("longer than 16777216 bytes");
        }
    }

    @Test
    void callTool_whenInterruptedWhileWaitingForTheResponse_failsKeepsTheInterruptAndClosesTheConnection()
            throws Exception {
        CountDownLatch requestReceived = new CountDownLatch(1);
        CountDownLatch clientClosed = new CountDownLatch(1);
        try (TestWebSocketServer server = neverAnswering(requestReceived, clientClosed)) {
            WebSocketCallTemplate template = template(Map.of("url", server.url("/"), "message", "m"));
            CallOutcome outcome = new CallOutcome();
            Thread call = Thread.ofVirtual().start(() -> outcome.run(() -> protocol.callTool(caller, "ws.t",
                    Map.of(), template)));
            assertThat(requestReceived.await(5, TimeUnit.SECONDS)).isTrue();

            call.interrupt();
            call.join(Duration.ofSeconds(10));

            assertThat(outcome.error).isInstanceOf(UtcpException.class).hasMessageContaining("interrupted");
            assertThat(outcome.interruptedAfterwards).isTrue();
            assertThat(clientClosed.await(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    void callTool_whenInterruptedBeforeTheHandshakeCompletes_failsAndKeepsTheInterrupt() throws IOException {
        try (TestWebSocketServer server = echoServer()) {
            WebSocketCallTemplate template = template(Map.of("url", server.url("/"), "message", "m",
                    "keep_alive", false));
            Thread.currentThread().interrupt();

            assertThatThrownBy(() -> protocol.callTool(caller, "ws.t", Map.of(), template))
                    .isInstanceOf(UtcpException.class).hasMessageContaining("interrupted");
            assertThat(Thread.interrupted()).isTrue();
        }
    }

    @Test
    void callTool_withTextFormat_returnsTextUnchanged() throws IOException {
        try (TestWebSocketServer server = recordingServer(new ArrayList<>(), "{\"not\": \"parsed\"}")) {
            assertThat(protocol.callTool(caller, "ws.t", Map.of(), template(Map.of("url", server.url("/"),
                    "response_format", "text")))).isEqualTo("{\"not\": \"parsed\"}");
        }
    }

    @Test
    void callTool_whenNoResponseArrives_timesOutAndDiscardsTheConnection() throws IOException {
        try (TestWebSocketServer server = TestWebSocketServer.accepting(connection -> {
            while (connection.receiveText() != null) {
                // Never answers.
            }
        })) {
            WebSocketCallTemplate template = template(Map.of("url", server.url("/"), "timeout", 1));

            assertThatThrownBy(() -> protocol.callTool(caller, "ws.t", Map.of(), template))
                    .isInstanceOf(UtcpException.class).hasMessageContaining("within 1 s");
            assertThatThrownBy(() -> protocol.callTool(caller, "ws.t", Map.of(), template))
                    .isInstanceOf(UtcpException.class);
            assertThat(server.handshakes()).hasSize(2);
        }
    }

    @Test
    void callTool_whenTheServerClosesBeforeResponding_fails() throws IOException {
        try (TestWebSocketServer server = TestWebSocketServer.accepting(Connection::receiveText)) {
            WebSocketCallTemplate template = template(Map.of("url", server.url("/"), "keep_alive", false));

            assertThatThrownBy(() -> protocol.callTool(caller, "ws.t", Map.of(), template))
                    .isInstanceOf(UtcpException.class).hasMessageContaining("before responding");
        }
    }

    @Test
    void callTool_withKeepAlive_reusesOneConnection() throws IOException {
        try (TestWebSocketServer server = echoServer()) {
            WebSocketCallTemplate template = template(Map.of("url", server.url("/"), "message", "UTCP_ARG_v_UTCP_ARG"));

            assertThat(protocol.callTool(caller, "ws.t", Map.of("v", "1"), template)).isEqualTo("1");
            assertThat(protocol.callTool(caller, "ws.t", Map.of("v", "2"), template)).isEqualTo("2");
            assertThat(server.handshakes()).hasSize(1);
        }
    }

    @Test
    void callTool_withoutKeepAlive_opensAConnectionPerCall() throws IOException {
        try (TestWebSocketServer server = echoServer()) {
            WebSocketCallTemplate template = template(Map.of("url", server.url("/"), "keep_alive", false));

            protocol.callTool(caller, "ws.t", Map.of(), template);
            protocol.callTool(caller, "ws.t", Map.of(), template);

            assertThat(server.handshakes()).hasSize(2);
        }
    }

    @Test
    void callTool_afterTheServerClosedAKeptAliveConnection_reconnects() throws IOException, InterruptedException {
        CountDownLatch firstClosed = new CountDownLatch(1);
        try (TestWebSocketServer server = TestWebSocketServer.accepting(connection -> {
            String text = connection.receiveText();
            connection.sendText("answer:" + text);
            connection.close();
            while (connection.receiveText() != null) {
                // Waits for the client's answer to the close frame, sent after it saw the close.
            }
            firstClosed.countDown();
        })) {
            WebSocketCallTemplate template = template(Map.of("url", server.url("/"), "message", "m"));

            assertThat(protocol.callTool(caller, "ws.t", Map.of(), template)).isEqualTo("answer:m");
            assertThat(firstClosed.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(protocol.callTool(caller, "ws.t", Map.of(), template)).isEqualTo("answer:m");
            assertThat(server.handshakes()).hasSize(2);
        }
    }

    @Test
    void close_closesKeptAliveConnectionsAndRefusesFurtherPooledCalls() throws IOException, InterruptedException {
        CountDownLatch clientClosed = new CountDownLatch(1);
        try (TestWebSocketServer server = TestWebSocketServer.accepting(connection -> {
            for (String text = connection.receiveText(); text != null; text = connection.receiveText()) {
                connection.sendText(text);
            }
            clientClosed.countDown();
        })) {
            WebSocketCallTemplate template = template(Map.of("url", server.url("/"), "message", "m"));
            protocol.callTool(caller, "ws.t", Map.of(), template);

            protocol.close();

            assertThat(clientClosed.await(5, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> protocol.callTool(caller, "ws.t", Map.of(), template))
                    .isInstanceOf(UtcpException.class).hasMessageContaining("closed");
        }
    }

    @Test
    void callTool_withPoolFullOfIdleConnections_closesTheLeastRecentlyUsedOne()
            throws IOException, InterruptedException {
        CountDownLatch firstClosed = new CountDownLatch(1);
        try (TestWebSocketServer server = TestWebSocketServer.accepting(connection -> {
            echo(connection);
            firstClosed.countDown();
        })) {
            WebSocketCommunicationProtocol oneConnection = new WebSocketCommunicationProtocol(registry, 1,
                    Duration.ofMinutes(1));
            oneConnection.callTool(caller, "ws.t", Map.of(), template(Map.of("url", server.url("/a"), "message",
                    "m")));

            oneConnection.callTool(caller, "ws.t", Map.of(), template(Map.of("url", server.url("/b"), "message",
                    "m")));

            assertThat(firstClosed.await(5, TimeUnit.SECONDS)).isTrue();
            oneConnection.close();
        }
    }

    @Test
    void callTool_afterTheIdleTimeout_replacesTheKeptAliveConnection() throws IOException, InterruptedException {
        CountDownLatch firstClosed = new CountDownLatch(1);
        try (TestWebSocketServer server = TestWebSocketServer.accepting(connection -> {
            echo(connection);
            firstClosed.countDown();
        })) {
            WebSocketCommunicationProtocol noIdleTime = new WebSocketCommunicationProtocol(registry, 16,
                    Duration.ZERO);
            WebSocketCallTemplate template = template(Map.of("url", server.url("/"), "message", "m"));
            noIdleTime.callTool(caller, "ws.t", Map.of(), template);

            noIdleTime.callTool(caller, "ws.t", Map.of(), template);

            assertThat(server.handshakes()).hasSize(2);
            assertThat(firstClosed.await(5, TimeUnit.SECONDS)).isTrue();
            noIdleTime.close();
        }
    }

    @Test
    void callTool_withPoolFullOfConnectionsInUse_usesAConnectionOfItsOwn() throws Exception {
        CountDownLatch requestReceived = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (TestWebSocketServer server = TestWebSocketServer.start(handshake -> new Accept(
                handshake.target().equals("/busy")
                        ? connection -> answerAfter(connection, requestReceived, release)
                        : WebSocketCommunicationProtocolTest::echo))) {
            WebSocketCommunicationProtocol oneConnection = new WebSocketCommunicationProtocol(registry, 1,
                    Duration.ofMinutes(1));
            WebSocketCallTemplate other = template(Map.of("url", server.url("/other"), "message", "m"));
            Thread busy = Thread.ofVirtual().start(() -> oneConnection.callTool(caller, "ws.t", Map.of(),
                    template(Map.of("url", server.url("/busy"), "message", "m"))));
            assertThat(requestReceived.await(5, TimeUnit.SECONDS)).isTrue();

            Object first = oneConnection.callTool(caller, "ws.t", Map.of(), other);
            Object second = oneConnection.callTool(caller, "ws.t", Map.of(), other);

            assertThat(first).isEqualTo("m");
            assertThat(second).isEqualTo("m");
            assertThat(server.handshakes()).filteredOn(handshake -> handshake.target().equals("/other")).hasSize(2);
            release.countDown();
            busy.join(Duration.ofSeconds(10));
            oneConnection.close();
        }
    }

    @Test
    void callTool_withOAuth2HandshakeRejectedWith401_dropsTheTokenSoTheNextCallFetchesANewOne() throws IOException {
        List<String> issued = new CopyOnWriteArrayList<>();
        HttpServer tokenServer = tokenServerIssuingNumberedTokens(issued);
        try (TestWebSocketServer server = TestWebSocketServer.start(handshake -> "Bearer tok-1".equals(
                handshake.header("Authorization"))
                        ? new Status(401, null)
                        : new Accept(WebSocketCommunicationProtocolTest::echo))) {
            WebSocketCallTemplate template = template(Map.of("url", server.url("/"), "message", "m", "auth",
                    Map.of("auth_type", "oauth2", "client_id", "c", "client_secret", "s",
                            "token_url", "http://127.0.0.1:" + tokenServer.getAddress().getPort() + "/token")));

            assertThatThrownBy(() -> protocol.callTool(caller, "ws.t", Map.of(), template))
                    .isInstanceOf(UtcpException.class).hasMessageContaining("status 401")
                    .hasMessageContaining("OAuth2 token was dropped");
            assertThat(protocol.callTool(caller, "ws.t", Map.of(), template)).isEqualTo("m");
            assertThat(issued).containsExactly("tok-1", "tok-2");
        } finally {
            tokenServer.stop(0);
        }
    }

    @Test
    void callTool_withApiKeyHandshakeRejectedWith401_reportsTheStatusWithoutDroppingAToken() throws IOException {
        try (TestWebSocketServer server = TestWebSocketServer.start(handshake -> new Status(401, null))) {
            WebSocketCallTemplate template = template(Map.of("url", server.url("/"), "auth", apiKey("header",
                    "X-Key")));

            assertThatThrownBy(() -> protocol.callTool(caller, "ws.t", Map.of(), template))
                    .isInstanceOf(HandshakeRejectedException.class).hasMessageContaining("status 401")
                    .hasMessageNotContaining("OAuth2");
        }
    }

    @Test
    void callTool_withWrongTemplateType_isRejected() {
        CallTemplate other = new OtherTemplate();

        assertThatThrownBy(() -> protocol.callTool(caller, "x.t", Map.of(), other))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> protocol.deregisterManual(caller, other))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void deregisterManual_keepsSharedConnectionsOpen() throws IOException {
        try (TestWebSocketServer server = echoServer()) {
            WebSocketCallTemplate template = template(Map.of("url", server.url("/"), "message", "m"));
            protocol.callTool(caller, "ws.t", Map.of(), template);

            protocol.deregisterManual(caller, template);

            assertThat(protocol.callTool(caller, "ws.t", Map.of(), template)).isEqualTo("m");
            assertThat(server.handshakes()).hasSize(1);
        }
    }

    @Test
    void callTool_whenTheOAuth2TokenEndpointIsUnreachable_failsNamingTheTool() throws IOException {
        WebSocketCallTemplate template = template(Map.of("url", "ws://127.0.0.1:1/", "auth",
                oauth2("http://127.0.0.1:" + closedPort() + "/token")));

        assertThatThrownBy(() -> protocol.callTool(caller, "ws.t", Map.of(), template))
                .isInstanceOf(UtcpException.class).hasMessageStartingWith("WebSocket tool call 'ws.t' failed: ")
                .hasCauseInstanceOf(IOException.class);
    }

    @Test
    void callTool_whenNothingListensOnThePort_failsToConnect() throws IOException {
        WebSocketCallTemplate template = template(Map.of("url", "ws://127.0.0.1:" + closedPort() + "/",
                "keep_alive", false));

        assertThatThrownBy(() -> protocol.callTool(caller, "ws.t", Map.of(), template))
                .isInstanceOf(UtcpException.class).hasMessageContaining("Could not open the WebSocket connection");
    }

    @Test
    void callTool_whenTheHandshakeIsNeverAnswered_failsWhenTheTimeoutExpires() throws IOException {
        try (ServerSocket silent = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            WebSocketCallTemplate template = template(Map.of("url", "ws://127.0.0.1:" + silent.getLocalPort() + "/",
                    "keep_alive", false, "timeout", 1));

            assertThatThrownBy(() -> protocol.callTool(caller, "ws.t", Map.of(), template))
                    .isInstanceOf(UtcpException.class).hasMessageContaining("Could not open the WebSocket connection")
                    .hasCauseInstanceOf(HttpTimeoutException.class);
        }
    }

    @Test
    void callTool_withPoolFullOfIdleConnections_closesTheOldestOfThem() throws IOException, InterruptedException {
        List<String> closedTargets = new CopyOnWriteArrayList<>();
        CountDownLatch oneClosed = new CountDownLatch(1);
        try (TestWebSocketServer server = TestWebSocketServer.start(handshake -> new Accept(connection -> {
            echo(connection);
            closedTargets.add(handshake.target());
            oneClosed.countDown();
        }))) {
            WebSocketCommunicationProtocol twoConnections = new WebSocketCommunicationProtocol(registry, 2,
                    Duration.ofMinutes(1));
            twoConnections.callTool(caller, "ws.t", Map.of(), template(Map.of("url", server.url("/a"), "message",
                    "m")));
            twoConnections.callTool(caller, "ws.t", Map.of(), template(Map.of("url", server.url("/b"), "message",
                    "m")));

            twoConnections.callTool(caller, "ws.t", Map.of(), template(Map.of("url", server.url("/c"), "message",
                    "m")));

            assertThat(oneClosed.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(closedTargets).containsExactly("/a");
            twoConnections.close();
        }
    }

    @Test
    void callTool_waitingForAKeptAliveConnectionWhoseCallFails_usesANewConnection() throws Exception {
        CountDownLatch requestReceived = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (TestWebSocketServer server = closingTheFirstConnectionOnRelease(requestReceived, release)) {
            WebSocketCallTemplate template = template(Map.of("url", server.url("/"), "message", "m"));
            CallOutcome failing = new CallOutcome();
            CallOutcome waiting = new CallOutcome();
            Thread failingCall = Thread.ofVirtual().start(() -> failing.run(() -> protocol.callTool(caller, "ws.t",
                    Map.of(), template)));
            assertThat(requestReceived.await(5, TimeUnit.SECONDS)).isTrue();
            Thread waitingCall = Thread.ofVirtual().start(() -> waiting.run(() -> protocol.callTool(caller, "ws.t",
                    Map.of(), template)));
            awaitParked(waitingCall);

            release.countDown();
            failingCall.join(Duration.ofSeconds(10));
            waitingCall.join(Duration.ofSeconds(10));

            assertThat(failing.error).isInstanceOf(UtcpException.class).hasMessageContaining("before responding");
            assertThat(waiting.result).isEqualTo("m");
            assertThat(server.handshakes()).hasSize(2);
        }
    }

    @Test
    void close_whileACallWaitsForTheKeptAliveConnection_failsTheWaitingCall() throws Exception {
        CountDownLatch requestReceived = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (TestWebSocketServer server = TestWebSocketServer.accepting(connection -> answerAfter(connection,
                requestReceived, release))) {
            WebSocketCallTemplate template = template(Map.of("url", server.url("/"), "message", "m"));
            CallOutcome busy = new CallOutcome();
            CallOutcome waiting = new CallOutcome();
            Thread busyCall = Thread.ofVirtual().start(() -> busy.run(() -> protocol.callTool(caller, "ws.t",
                    Map.of(), template)));
            assertThat(requestReceived.await(5, TimeUnit.SECONDS)).isTrue();
            Thread waitingCall = Thread.ofVirtual().start(() -> waiting.run(() -> protocol.callTool(caller, "ws.t",
                    Map.of(), template)));
            awaitParked(waitingCall);
            Thread closing = Thread.ofVirtual().start(protocol::close);
            awaitParked(closing);

            release.countDown();
            busyCall.join(Duration.ofSeconds(10));
            waitingCall.join(Duration.ofSeconds(10));
            closing.join(Duration.ofSeconds(10));

            assertThat(busy.result).isEqualTo("m");
            assertThat(waiting.error).isInstanceOf(UtcpException.class).hasMessage("The WebSocket protocol is closed");
        }
    }

    // Headers and authentication

    @Test
    void callTool_withNonStringHeaderField_sendsItAsJsonText() throws IOException {
        try (TestWebSocketServer server = echoServer()) {
            protocol.callTool(caller, "ws.t", Map.of("X-Count", 5), template(Map.of("url", server.url("/"),
                    "header_fields", List.of("X-Count"))));

            assertThat(server.handshakes().get(0).header("X-Count")).isEqualTo("5");
        }
    }

    @Test
    void callTool_withQueryApiKeyAndUrlFragment_dropsTheFragment() throws IOException {
        try (TestWebSocketServer server = echoServer()) {
            protocol.callTool(caller, "ws.t", Map.of(), template(Map.of("url", server.url("/q#part"), "auth",
                    apiKey("query", "key"))));

            assertThat(server.handshakes().get(0).target()).isEqualTo("/q?key=hidden");
        }
    }

    @Test
    void callTool_withLineBreakInAHeader_isRefusedBeforeConnecting() throws IOException {
        try (TestWebSocketServer server = echoServer()) {
            WebSocketCallTemplate template = template(Map.of("url", server.url("/"),
                    "headers", Map.of("X-A", "v\r\nInjected: 1")));

            assertThatThrownBy(() -> protocol.callTool(caller, "ws.t", Map.of(), template))
                    .isInstanceOf(UtcpSecurityException.class);
            assertThat(server.handshakes()).isEmpty();
        }
    }

    @Test
    void callTool_withAHeaderTheJdkManages_fails() throws IOException {
        try (TestWebSocketServer server = echoServer()) {
            WebSocketCallTemplate template = template(Map.of("url", server.url("/"),
                    "headers", Map.of("Sec-WebSocket-Key", "x")));

            assertThatThrownBy(() -> protocol.callTool(caller, "ws.t", Map.of(), template))
                    .isInstanceOf(UtcpException.class).hasMessageContaining("Invalid WebSocket handshake");
        }
    }

    @Test
    void callTool_withApiKeyAuth_putsTheKeyInTheConfiguredLocation() throws IOException {
        try (TestWebSocketServer server = echoServer()) {
            protocol.callTool(caller, "ws.t", Map.of(), template(Map.of("url", server.url("/h"), "auth",
                    apiKey("header", "X-Key"))));
            protocol.callTool(caller, "ws.t", Map.of(), template(Map.of("url", server.url("/q?x=1"), "auth",
                    apiKey("query", "key"))));
            protocol.callTool(caller, "ws.t", Map.of(), template(Map.of("url", server.url("/c"), "auth",
                    apiKey("cookie", "session"), "headers", Map.of("Cookie", "a=b"))));

            List<TestWebSocketServer.Handshake> handshakes = server.handshakes();
            assertThat(handshakes.get(0).header("X-Key")).isEqualTo("hidden");
            assertThat(handshakes.get(1).target()).isEqualTo("/q?x=1&key=hidden");
            assertThat(handshakes.get(2).header("Cookie")).isEqualTo("a=b; session=hidden");
        }
    }

    @Test
    void callTool_withBasicAuth_sendsAnAuthorizationHeader() throws IOException {
        try (TestWebSocketServer server = echoServer()) {
            protocol.callTool(caller, "ws.t", Map.of(), template(Map.of("url", server.url("/"), "auth",
                    Map.of("auth_type", "basic", "username", "user", "password", "pa:ss"))));

            assertThat(server.handshakes().get(0).header("Authorization")).isEqualTo("Basic "
                    + Base64.getEncoder().encodeToString("user:pa:ss".getBytes(StandardCharsets.UTF_8)));
        }
    }

    @Test
    void callTool_withOAuth2_sendsTheFetchedBearerToken() throws IOException {
        HttpServer tokenServer = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        tokenServer.createContext("/token", exchange -> {
            byte[] body = "{\"access_token\": \"tok-1\", \"expires_in\": 3600}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        tokenServer.start();
        try (TestWebSocketServer server = echoServer()) {
            protocol.callTool(caller, "ws.t", Map.of(), template(Map.of("url", server.url("/"), "auth",
                    Map.of("auth_type", "oauth2", "client_id", "c", "client_secret", "s",
                            "token_url", "http://127.0.0.1:" + tokenServer.getAddress().getPort() + "/token"))));

            assertThat(server.handshakes().get(0).header("Authorization")).isEqualTo("Bearer tok-1");
        } finally {
            tokenServer.stop(0);
        }
    }

    // Redirects of the opening handshake

    @Test
    void callTool_withSameOriginRedirect_keepsCredentials() throws IOException {
        try (TestWebSocketServer server = TestWebSocketServer.start(handshake -> handshake.target().equals("/old")
                ? new Status(302, "/new")
                : new Accept(WebSocketCommunicationProtocolTest::echo))) {
            Object result = protocol.callTool(caller, "ws.t", Map.of(), template(Map.of("url", server.url("/old"),
                    "message", "m", "auth", apiKey("header", "X-Key"))));

            assertThat(result).isEqualTo("m");
            assertThat(server.handshakes()).hasSize(2);
            assertThat(server.handshakes().get(1).target()).isEqualTo("/new");
            assertThat(server.handshakes().get(1).header("X-Key")).isEqualTo("hidden");
        }
    }

    @Test
    void callTool_withCrossOriginRedirect_dropsCredentialHeadersButKeepsSafeOnes() throws IOException {
        try (TestWebSocketServer target = echoServer();
                TestWebSocketServer origin = TestWebSocketServer.start(handshake -> new Status(307,
                        "http://127.0.0.1:" + target.port() + "/moved"))) {
            Object result = protocol.callTool(caller, "ws.t", Map.of("X-Trace", "t"), template(Map.of(
                    "url", origin.url("/start"), "message", "m", "header_fields", List.of("X-Trace"),
                    "auth", apiKey("header", "X-Key"),
                    "headers", Map.of("Accept-Language", "ja", "X-Custom", "1", "Authorization", "Bearer x"))));

            assertThat(result).isEqualTo("m");
            TestWebSocketServer.Handshake moved = target.handshakes().get(0);
            assertThat(moved.target()).isEqualTo("/moved");
            assertThat(moved.header("Accept-Language")).isEqualTo("ja");
            assertThat(moved.header("X-Key")).isNull();
            assertThat(moved.header("X-Custom")).isNull();
            assertThat(moved.header("X-Trace")).isNull();
            assertThat(moved.header("Authorization")).isNull();
        }
    }

    @Test
    void callTool_withCrossOriginRedirect_dropsTheApiKeyQueryParameter() throws IOException {
        try (TestWebSocketServer target = echoServer();
                TestWebSocketServer origin = TestWebSocketServer.start(handshake -> new Status(301,
                        "ws://127.0.0.1:" + target.port() + "/moved?key=hidden&keep=1"))) {
            protocol.callTool(caller, "ws.t", Map.of(), template(Map.of("url", origin.url("/start"), "message", "m",
                    "auth", apiKey("query", "key"))));

            assertThat(origin.handshakes().get(0).target()).isEqualTo("/start?key=hidden");
            assertThat(target.handshakes().get(0).target()).isEqualTo("/moved?keep=1");
        }
    }

    @Test
    void callTool_withRedirectAfterACrossOriginRedirect_keepsDroppingCredentials() throws IOException {
        try (TestWebSocketServer target = TestWebSocketServer.start(handshake -> handshake.target().equals("/moved")
                ? new Status(302, "/final")
                : new Accept(WebSocketCommunicationProtocolTest::echo));
                TestWebSocketServer origin = TestWebSocketServer.start(handshake -> new Status(307,
                        "http://127.0.0.1:" + target.port() + "/moved"))) {
            Object result = protocol.callTool(caller, "ws.t", Map.of(), template(Map.of("url", origin.url("/start"),
                    "message", "m", "auth", apiKey("header", "X-Key"))));

            assertThat(result).isEqualTo("m");
            assertThat(target.handshakes()).extracting(TestWebSocketServer.Handshake::target)
                    .containsExactly("/moved", "/final");
            assertThat(target.handshakes().get(1).header("X-Key")).isNull();
        }
    }

    @Test
    void callTool_withRedirectToADisallowedUrl_isRefused() throws IOException {
        try (TestWebSocketServer server = TestWebSocketServer.start(handshake -> new Status(302,
                "ws://example.com/ws"))) {
            WebSocketCallTemplate template = template(Map.of("url", server.url("/")));

            assertThatThrownBy(() -> protocol.callTool(caller, "ws.t", Map.of(), template))
                    .isInstanceOf(UtcpSecurityException.class).hasMessageContaining("not allowed");
            assertThat(server.handshakes()).hasSize(1);
        }
    }

    @Test
    void callTool_withEndlessRedirects_stopsAtTheLimit() throws IOException {
        try (TestWebSocketServer server = TestWebSocketServer.start(handshake -> new Status(302, "/again"))) {
            WebSocketCallTemplate template = template(Map.of("url", server.url("/")));

            assertThatThrownBy(() -> protocol.callTool(caller, "ws.t", Map.of(), template))
                    .isInstanceOf(UtcpSecurityException.class).hasMessageContaining("Too many redirects");
            assertThat(server.handshakes()).hasSize(RedirectRules.MAX_REDIRECTS + 1);
        }
    }

    @Test
    void callTool_withRedirectStatusButNoLocation_reportsTheStatus() throws IOException {
        try (TestWebSocketServer server = TestWebSocketServer.start(handshake -> new Status(302, null))) {
            WebSocketCallTemplate template = template(Map.of("url", server.url("/")));

            assertThatThrownBy(() -> protocol.callTool(caller, "ws.t", Map.of(), template))
                    .isInstanceOf(UtcpException.class).hasMessageContaining("status 302");
        }
    }

    @Test
    void redirectTarget_fromARemoteOriginIntoLoopback_isRefused() {
        URI remote = URI.create("wss://api.example.com/ws");

        assertThatThrownBy(() -> WebSocketConnector.redirectTarget(remote, "ws://127.0.0.1:8080/admin", "test"))
                .isInstanceOf(UtcpSecurityException.class).hasMessageContaining("never followed into loopback");
        assertThatThrownBy(() -> WebSocketConnector.redirectTarget(remote, "https://[::1]/", "test"))
                .isInstanceOf(UtcpSecurityException.class);
        assertThatThrownBy(() -> WebSocketConnector.redirectTarget(remote, "ht tp://bad", "test"))
                .isInstanceOf(UtcpSecurityException.class).hasMessageContaining("Invalid redirect location");
        assertThat(WebSocketConnector.redirectTarget(remote, "https://other.example.com/x", "test"))
                .isEqualTo(URI.create("wss://other.example.com/x"));
        assertThat(WebSocketConnector.redirectTarget(remote, "/relative", "test"))
                .isEqualTo(URI.create("wss://api.example.com/relative"));
    }

    @Test
    void redirectTarget_withFragmentAndEscapes_dropsTheFragmentAndKeepsTheEscapes() {
        URI remote = URI.create("wss://api.example.com/ws");

        assertThat(WebSocketConnector.redirectTarget(remote, "https://other.example.com/a%20b?q=%26#part", "test"))
                .isEqualTo(URI.create("wss://other.example.com/a%20b?q=%26"));
    }

    @Test
    void connector_withAClientThatFollowsRedirects_isRejected() {
        try (HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build()) {
            assertThatThrownBy(() -> new WebSocketConnector(client)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    // Streaming

    @Test
    void callToolStreaming_yieldsEveryMessageUntilTheServerCloses() throws IOException {
        try (TestWebSocketServer server = TestWebSocketServer.accepting(connection -> {
            connection.receiveText();
            connection.sendText("{\"n\": 1}");
            connection.sendText("{\"n\": 2}");
            connection.sendBinary("{\"n\": 3}".getBytes(StandardCharsets.UTF_8));
        })) {
            List<@Nullable Object> values = new ArrayList<>();
            try (ToolStream stream = protocol.callToolStreaming(caller, "ws.t", Map.of(), template(Map.of(
                    "url", server.url("/"), "response_format", "json")))) {
                stream.forEachRemaining(values::add);
            }

            assertThat(values).containsExactly(Map.of("n", 1), Map.of("n", 2), Map.of("n", 3));
        }
    }

    @Test
    void callToolStreaming_closedEarly_closesTheConnection() throws IOException, InterruptedException {
        CountDownLatch clientClosed = new CountDownLatch(1);
        try (TestWebSocketServer server = TestWebSocketServer.accepting(connection -> {
            connection.receiveText();
            connection.sendText("first");
            connection.sendText("second");
            awaitClientClose(connection, clientClosed);
        })) {
            ToolStream stream = protocol.callToolStreaming(caller, "ws.t", Map.of(), template(Map.of(
                    "url", server.url("/"))));
            assertThat(stream.next()).isEqualTo("first");

            stream.close();

            assertThat(clientClosed.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(stream.hasNext()).isFalse();
        }
    }

    @Test
    void callToolStreaming_whenNoMessageArrives_timesOut() throws IOException {
        try (TestWebSocketServer server = TestWebSocketServer.accepting(connection -> {
            while (connection.receiveText() != null) {
                // Never answers.
            }
        })) {
            try (ToolStream stream = protocol.callToolStreaming(caller, "ws.t", Map.of(), template(Map.of(
                    "url", server.url("/"), "timeout", 1)))) {
                assertThatThrownBy(stream::hasNext).isInstanceOf(UtcpException.class);
                assertThat(stream.hasNext()).isFalse();
            }
        }
    }

    @Test
    void callToolStreaming_afterTheLastMessage_nextThrowsNoSuchElementException() throws IOException {
        try (TestWebSocketServer server = TestWebSocketServer.accepting(connection -> {
            connection.receiveText();
            connection.sendText("only");
        })) {
            try (ToolStream stream = protocol.callToolStreaming(caller, "ws.t", Map.of(), template(Map.of(
                    "url", server.url("/"))))) {
                assertThat(stream.next()).isEqualTo("only");

                assertThatThrownBy(stream::next).isInstanceOf(NoSuchElementException.class);
            }
        }
    }

    @Test
    void callToolStreaming_whenTheConnectionFails_throwsAndEnds() throws IOException {
        try (TestWebSocketServer server = failingAfterTheFirstRequest()) {
            try (ToolStream stream = protocol.callToolStreaming(caller, "ws.t", Map.of(), template(Map.of(
                    "url", server.url("/"))))) {
                assertThatThrownBy(stream::hasNext).isInstanceOf(UtcpException.class)
                        .hasMessageStartingWith("The WebSocket connection failed");
                assertThat(stream.hasNext()).isFalse();
            }
        }
    }

    @Test
    void callToolStreaming_whenInterruptedWhileWaiting_failsKeepsTheInterruptAndClosesTheConnection()
            throws IOException, InterruptedException {
        CountDownLatch requestReceived = new CountDownLatch(1);
        CountDownLatch clientClosed = new CountDownLatch(1);
        try (TestWebSocketServer server = neverAnswering(requestReceived, clientClosed)) {
            ToolStream stream = protocol.callToolStreaming(caller, "ws.t", Map.of(), template(Map.of(
                    "url", server.url("/"))));
            Thread.currentThread().interrupt();

            assertThatThrownBy(stream::hasNext).isInstanceOf(UtcpException.class)
                    .hasMessage("Interrupted while waiting for a WebSocket message");
            assertThat(Thread.interrupted()).isTrue();
            assertThat(clientClosed.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(stream.hasNext()).isFalse();
        }
    }

    @Test
    void callToolStreaming_whenTheMessageCannotBeSentInTime_failsAndClosesTheConnection()
            throws IOException, InterruptedException {
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch clientClosed = new CountDownLatch(1);
        try (TestWebSocketServer server = TestWebSocketServer.accepting(connection -> {
            release.await();
            awaitClientClose(connection, clientClosed);
        })) {
            WebSocketCallTemplate template = template(Map.of("url", server.url("/"), "message",
                    "UTCP_ARG_big_UTCP_ARG", "timeout", 1));
            Map<String, Object> args = Map.of("big", "x".repeat(32 * 1024 * 1024));

            assertThatThrownBy(() -> protocol.callToolStreaming(caller, "ws.t", args, template))
                    .isInstanceOf(UtcpException.class).hasMessageContaining("timed out after 1 s");
            release.countDown();
            assertThat(clientClosed.await(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    void callToolStreaming_whenTheOAuth2TokenEndpointIsUnreachable_failsNamingTheTool() throws IOException {
        WebSocketCallTemplate template = template(Map.of("url", "ws://127.0.0.1:1/", "auth",
                oauth2("http://127.0.0.1:" + closedPort() + "/token")));

        assertThatThrownBy(() -> protocol.callToolStreaming(caller, "ws.t", Map.of(), template))
                .isInstanceOf(UtcpException.class).hasMessageStartingWith("WebSocket tool call 'ws.t' failed: ")
                .hasCauseInstanceOf(IOException.class);
    }

    @Test
    void callToolStreaming_whenInterruptedBeforeTheHandshakeCompletes_failsAndKeepsTheInterrupt()
            throws IOException {
        try (TestWebSocketServer server = echoServer()) {
            WebSocketCallTemplate template = template(Map.of("url", server.url("/")));
            Thread.currentThread().interrupt();

            assertThatThrownBy(() -> protocol.callToolStreaming(caller, "ws.t", Map.of(), template))
                    .isInstanceOf(UtcpException.class).hasMessage("WebSocket tool call 'ws.t' was interrupted");
            assertThat(Thread.interrupted()).isTrue();
        }
    }

    @Test
    void callToolStreaming_withDisallowedUrl_isRefused() {
        WebSocketCallTemplate template = template(Map.of("url", "ws://example.com/"));

        assertThatThrownBy(() -> protocol.callToolStreaming(caller, "ws.t", Map.of(), template))
                .isInstanceOf(UtcpSecurityException.class);
    }

    /** Counts down when the first request arrives, and answers it once released. */
    private static void answerAfter(Connection connection, CountDownLatch requestReceived, CountDownLatch release)
            throws IOException, InterruptedException {
        String text = connection.receiveText();
        requestReceived.countDown();
        release.await();
        connection.sendText(String.valueOf(text));
        awaitClientClose(connection, new CountDownLatch(1));
    }

    /** Answers the first request of a connection with a frame the client must reject, so the connection fails. */
    private static TestWebSocketServer failingAfterTheFirstRequest() throws IOException {
        return TestWebSocketServer.accepting(connection -> {
            connection.receiveText();
            connection.sendReservedOpcodeFrame();
            awaitClientClose(connection, new CountDownLatch(1));
        });
    }

    /**
     * Closes the first connection without answering its request once released, and echoes on every later connection.
     */
    private static TestWebSocketServer closingTheFirstConnectionOnRelease(CountDownLatch requestReceived,
            CountDownLatch release) throws IOException {
        AtomicInteger accepted = new AtomicInteger();
        return TestWebSocketServer.start(handshake -> new Accept(accepted.getAndIncrement() == 0
                ? connection -> {
                    connection.receiveText();
                    requestReceived.countDown();
                    release.await();
                    connection.close();
                    awaitClientClose(connection, new CountDownLatch(1));
                }
                : WebSocketCommunicationProtocolTest::echo));
    }

    /**
     * Waits until a thread is parked. The calling tests start a call that can only park on the lock of a kept-alive
     * connection another call holds, so a parked thread is a waiting call.
     */
    private static void awaitParked(Thread thread) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (thread.getState() != Thread.State.WAITING && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertThat(thread.getState()).isEqualTo(Thread.State.WAITING);
    }

    /** Returns a loopback port nothing listens on. */
    private static int closedPort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        }
    }

    private static Map<String, Object> oauth2(String tokenUrl) {
        return Map.of("auth_type", "oauth2", "client_id", "c", "client_secret", "s", "token_url", tokenUrl);
    }

    /** A token endpoint that issues {@code tok-1}, {@code tok-2}, ... and records every token it issues. */
    private static HttpServer tokenServerIssuingNumberedTokens(List<String> issued) throws IOException {
        HttpServer tokenServer = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        tokenServer.createContext("/token", exchange -> {
            String token = "tok-" + (issued.size() + 1);
            issued.add(token);
            byte[] body = ("{\"access_token\": \"" + token + "\", \"expires_in\": 3600}").getBytes(
                    StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        tokenServer.start();
        return tokenServer;
    }

    /** Answers every text message with the same binary message. */
    private static TestWebSocketServer answeringWithBinary(byte[] answer) throws IOException {
        return TestWebSocketServer.accepting(connection -> {
            for (String text = connection.receiveText(); text != null; text = connection.receiveText()) {
                connection.sendBinary(answer);
            }
        });
    }

    /** Never answers; counts down when the first request arrives and when the client closes the connection. */
    private static TestWebSocketServer neverAnswering(CountDownLatch requestReceived, CountDownLatch clientClosed)
            throws IOException {
        return TestWebSocketServer.accepting(connection -> {
            connection.receiveText();
            requestReceived.countDown();
            awaitClientClose(connection, clientClosed);
        });
    }

    /** Reads until the client closes the connection, then counts down. */
    private static void awaitClientClose(Connection connection, CountDownLatch clientClosed) throws IOException {
        while (connection.receiveText() != null) {
            // Ignores further messages.
        }
        clientClosed.countDown();
    }

    /** What a call on another thread ended with, and whether that thread was interrupted afterwards. */
    private static final class CallOutcome {

        private volatile @Nullable Object result;

        private volatile @Nullable Throwable error;

        private volatile boolean interruptedAfterwards;

        void run(Supplier<@Nullable Object> call) {
            try {
                result = call.get();
            } catch (RuntimeException e) {
                error = e;
            }
            interruptedAfterwards = Thread.currentThread().isInterrupted();
        }
    }

    private static String manualWithOtherTool(String otherUrl) {
        return """
                {"utcp_version": "1.1.0", "manual_version": "1.0.0", "tools": [
                  {"name": "echo", "description": "Echoes", "inputs": {"type": "object"}},
                  {"name": "other", "description": "Other", "tool_call_template":
                    {"call_template_type": "websocket", "name": "other", "url": "%s", "response_format": "json"}}
                ]}""".formatted(otherUrl);
    }

    private static void echo(Connection connection) throws IOException {
        for (String text = connection.receiveText(); text != null; text = connection.receiveText()) {
            connection.sendText(text);
        }
    }

    private static Map<String, Object> apiKey(String location, String name) {
        return Map.of("auth_type", "api_key", "api_key", "hidden", "var_name", name, "location", location);
    }

    /** A call template of another protocol. */
    private record OtherTemplate() implements CallTemplate {

        @Override
        public String name() {
            return "other";
        }

        @Override
        public String callTemplateType() {
            return "other";
        }

        @Override
        public @Nullable Auth auth() {
            return null;
        }

        @Override
        public @Nullable List<String> allowedCommunicationProtocols() {
            return null;
        }
    }
}
