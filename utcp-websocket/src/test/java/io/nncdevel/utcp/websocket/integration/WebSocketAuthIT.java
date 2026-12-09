package io.nncdevel.utcp.websocket.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.nncdevel.utcp.Utcp;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.registry.UtcpRegistry;
import io.nncdevel.utcp.websocket.TestWebSocketServer;
import io.nncdevel.utcp.websocket.TestWebSocketServer.Accept;
import io.nncdevel.utcp.websocket.TestWebSocketServer.Connection;
import io.nncdevel.utcp.websocket.TestWebSocketServer.Handshake;
import io.nncdevel.utcp.websocket.TestWebSocketServer.Reply;
import io.nncdevel.utcp.websocket.TestWebSocketServer.Status;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Sends API key, HTTP basic and OAuth2 client credentials authentication in the opening handshake of WebSocket tools
 * and of manual discovery, with the credentials taken from variables.
 */
class WebSocketAuthIT {

    private static final int OK = 200;

    private static final int UNAUTHORIZED = 401;

    private static final String API_KEY = "k-123";

    private static final String BASIC = "Basic " + Base64.getEncoder().encodeToString("reader:pw".getBytes(
            StandardCharsets.UTF_8));

    /** The only token that {@code /oauth-strict} refuses. */
    private static final String REFUSED_TOKEN = "Bearer tok-1";

    @TempDir
    Path rootDir;

    private TestWebSocketServer server;

    private HttpServer tokenServer;

    private final AtomicInteger tokensIssued = new AtomicInteger();

    @BeforeEach
    void startServers() throws IOException {
        server = TestWebSocketServer.start(this::reply);
        tokenServer = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        tokenServer.createContext("/token", this::issueToken);
        tokenServer.start();
    }

    @AfterEach
    void stopServers() throws IOException {
        tokenServer.stop(0);
        server.close();
    }

    @Test
    void sendsApiKeyAsHeaderAndAsQueryParameter() {
        try (UtcpClient client = createClient()) {
            assertThat(client.callTool("secure.key_header", Map.of())).isEqualTo(Map.of("ok", "header"));
            assertThat(client.callTool("secure.key_query", Map.of())).isEqualTo(Map.of("ok", "query"));
        }
    }

    @Test
    void sendsBasicCredentials() {
        try (UtcpClient client = createClient()) {
            assertThat(client.callTool("secure.basic", Map.of())).isEqualTo(Map.of("ok", "basic"));
        }
    }

    @Test
    void fetchesOAuth2TokenOnceAndReusesIt() {
        try (UtcpClient client = createClient()) {
            assertThat(client.callTool("secure.oauth", Map.of("n", 1))).isEqualTo(Map.of("ok", "Bearer tok-1"));
            assertThat(client.callTool("secure.oauth", Map.of("n", 2))).isEqualTo(Map.of("ok", "Bearer tok-1"));
        }
        assertThat(tokensIssued).hasValue(1);
    }

    @Test
    void fetchesNewOAuth2TokenAfterTheHandshakeIsRejected() {
        try (UtcpClient client = createClient()) {
            assertThatThrownBy(() -> client.callTool("secure.oauth_strict", Map.of()))
                    .isInstanceOf(UtcpException.class)
                    .hasMessageContaining(String.valueOf(UNAUTHORIZED));

            assertThat(client.callTool("secure.oauth_strict", Map.of())).isEqualTo(Map.of("ok", "Bearer tok-2"));
        }
        assertThat(tokensIssued).hasValue(2);
    }

    @Test
    void reportsToolWithoutCredentialsAsRejected() {
        try (UtcpClient client = createClient()) {
            assertThatThrownBy(() -> client.callTool("secure.anonymous", Map.of()))
                    .isInstanceOf(UtcpException.class)
                    .hasMessageContaining(String.valueOf(UNAUTHORIZED));
        }
    }

    @Test
    void authenticatesManualDiscovery() {
        UtcpRegistry registry = UtcpRegistry.defaultRegistry();
        try (UtcpClient client = Utcp.createClient(rootDir, Map.of())) {
            RegisterManualResult anonymous = client.registerManual(registry.callTemplateFromMap(Map.of("name",
                    "anonymous", "call_template_type", "websocket", "url", server.url("/protected-utcp"))));
            RegisterManualResult authenticated = client.registerManual(registry.callTemplateFromMap(Map.of("name",
                    "authenticated", "call_template_type", "websocket", "url", server.url("/protected-utcp"),
                    "auth", Map.of("auth_type", "basic", "username", "reader", "password", "pw"))));

            assertThat(anonymous.success()).isFalse();
            assertThat(anonymous.errors()).singleElement().asString().contains(String.valueOf(UNAUTHORIZED));
            assertThat(authenticated.success()).as(String.valueOf(authenticated.errors())).isTrue();
        }
    }

    private UtcpClient createClient() {
        return Utcp.createClient(rootDir, Map.of("variables", Map.of("secure_API_KEY", API_KEY, "secure_USER",
                "reader", "secure_PASSWORD", "pw", "secure_CLIENT_SECRET", "secret"), "manual_call_templates",
                List
                        .of(Map.of("name", "secure", "call_template_type", "websocket", "url", server.url(
                                "/utcp")))));
    }

    private Reply reply(Handshake handshake) {
        String target = handshake.target();
        String authorization = handshake.header("Authorization");
        if (target.equals("/utcp")) {
            return answer(manual());
        }
        if (target.equals("/protected-utcp")) {
            return authorized(BASIC.equals(authorization), manual());
        }
        if (target.equals("/key")) {
            return authorized(API_KEY.equals(handshake.header("X-Api-Key")), "{\"ok\": \"header\"}");
        }
        if (target.equals("/query?api_key=" + API_KEY)) {
            return answer("{\"ok\": \"query\"}");
        }
        if (target.equals("/basic")) {
            return authorized(BASIC.equals(authorization), "{\"ok\": \"basic\"}");
        }
        if (target.equals("/oauth")) {
            return authorized(authorization != null, "{\"ok\": \"" + authorization + "\"}");
        }
        if (target.equals("/oauth-strict")) {
            return authorized(authorization != null && !REFUSED_TOKEN.equals(authorization), "{\"ok\": \""
                    + authorization + "\"}");
        }
        return new Status(UNAUTHORIZED, null);
    }

    private static Reply authorized(boolean granted, String answer) {
        if (!granted) {
            return new Status(UNAUTHORIZED, null);
        }
        return answer(answer);
    }

    private static Reply answer(String answer) {
        return new Accept(connection -> answerAll(connection, answer));
    }

    private static void answerAll(Connection connection, String answer) throws IOException {
        while (connection.receiveText() != null) {
            connection.sendText(answer);
        }
    }

    private void issueToken(HttpExchange exchange) throws IOException {
        byte[] body = ("{\"access_token\": \"tok-" + tokensIssued.incrementAndGet()
                + "\", \"token_type\": \"Bearer\", \"expires_in\": 3600}").getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(OK, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    private String manual() {
        String tokenUrl = "http://127.0.0.1:" + tokenServer.getAddress().getPort() + "/token";
        String oauth = """
                {"auth_type": "oauth2", "token_url": "%s", "client_id": "client-a",
                 "client_secret": "${CLIENT_SECRET}"}""".formatted(tokenUrl);
        return """
                {
                  "tools": [
                    {"name": "key_header", "description": "API key in a header",
                     "tool_call_template": {"call_template_type": "websocket", "url": "%1$s", "response_format": "json",
                       "auth": {"auth_type": "api_key", "api_key": "${API_KEY}", "var_name": "X-Api-Key"}}},
                    {"name": "key_query", "description": "API key in the query",
                     "tool_call_template": {"call_template_type": "websocket", "url": "%2$s", "response_format": "json",
                       "auth": {"auth_type": "api_key", "api_key": "${API_KEY}", "var_name": "api_key",
                         "location": "query"}}},
                    {"name": "basic", "description": "Basic credentials",
                     "tool_call_template": {"call_template_type": "websocket", "url": "%3$s", "response_format": "json",
                       "auth": {"auth_type": "basic", "username": "${USER}", "password": "${PASSWORD}"}}},
                    {"name": "oauth", "description": "OAuth2 token",
                     "tool_call_template": {"call_template_type": "websocket", "url": "%4$s", "response_format": "json",
                       "auth": %6$s}},
                    {"name": "oauth_strict", "description": "OAuth2 token that refuses the first token",
                     "tool_call_template": {"call_template_type": "websocket", "url": "%5$s", "response_format": "json",
                       "auth": %6$s}},
                    {"name": "anonymous", "description": "No credentials",
                     "tool_call_template": {"call_template_type": "websocket", "url": "%1$s", "response_format": "json"}}
                  ]
                }
                """
                .formatted(server.url("/key"), server.url("/query"), server.url("/basic"), server.url("/oauth"),
                        server.url("/oauth-strict"), oauth);
    }
}
