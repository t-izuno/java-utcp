package io.nncdevel.utcp.http.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.Utcp;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.exception.UtcpException;
import java.io.IOException;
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
 * Sends API key, HTTP basic and OAuth2 client credentials authentication, with the credentials taken from variables.
 */
class AuthIT {

    @TempDir
    Path rootDir;

    private LoopbackServer server;

    private final AtomicInteger issuedTokens = new AtomicInteger();

    @BeforeEach
    void startServer() throws IOException {
        server = new LoopbackServer();
        server.on("/utcp", (exchange, request) -> LoopbackServer.respond(exchange, 200, "application/json",
                manual()))
                .on("/token", (exchange, request) -> LoopbackServer.respond(exchange, 200, "application/json",
                        "{\"access_token\":\"token-" + issuedTokens.incrementAndGet()
                                + "\",\"token_type\":\"Bearer\",\"expires_in\":3600}"))
                .on("/resource", LoopbackServer.json("{\"ok\":true}"));
    }

    @AfterEach
    void stopServer() {
        server.close();
    }

    @Test
    void sendsApiKeyInHeaderQueryAndCookie() {
        try (UtcpClient client = createClient()) {
            client.callTool("secure.header_key", Map.of());
            assertThat(server.lastRequest("/resource").header("X-Api-Key")).contains("key-123");

            client.callTool("secure.query_key", Map.of("q", "x"));
            assertThat(server.lastRequest("/resource").query()).containsExactly(Map.entry("q", "x"), Map.entry(
                    "api_key", "key-123"));

            client.callTool("secure.cookie_key", Map.of());
            assertThat(server.lastRequest("/resource").header("Cookie")).contains("session=key-123");
        }
    }

    @Test
    void sendsBasicCredentials() {
        try (UtcpClient client = createClient()) {
            client.callTool("secure.basic", Map.of());
        }

        assertThat(server.lastRequest("/resource").header("Authorization")).contains("Basic " + base64(
                "alice:pa$$word"));
    }

    @Test
    void fetchesOauth2TokenOnceAndReusesIt() {
        try (UtcpClient client = createClient()) {
            client.callTool("secure.oauth", Map.of());
            client.callTool("secure.oauth", Map.of());
        }

        LoopbackServer.Request tokenRequest = server.lastRequest("/token");
        assertThat(server.requests("/token")).hasSize(1);
        assertThat(tokenRequest.method()).isEqualTo("POST");
        assertThat(tokenRequest.header("Authorization")).contains("Basic " + base64("client-1:secret-1"));
        assertThat(tokenRequest.form()).containsEntry("grant_type", "client_credentials").containsEntry("scope",
                "read");
        assertThat(server.requests("/resource")).extracting(r -> r.header("Authorization").orElseThrow())
                .containsExactly("Bearer token-1", "Bearer token-1");
    }

    @Test
    void fetchesNewOauth2TokenAfterRejection() {
        AtomicInteger calls = new AtomicInteger();
        server.on("/rejecting", (exchange, request) -> {
            if (calls.incrementAndGet() == 1) {
                LoopbackServer.respond(exchange, 401, "text/plain", "expired");
                return;
            }
            LoopbackServer.respond(exchange, 200, "application/json", "{\"ok\":true}");
        });

        try (UtcpClient client = createClient()) {
            assertThatThrownBy(() -> client.callTool("secure.oauth_rejected", Map.of())).isInstanceOf(
                    UtcpException.class).hasMessageContaining("401");
            assertThat(client.callTool("secure.oauth_rejected", Map.of())).isEqualTo(Map.of("ok", true));
        }

        assertThat(server.requests("/rejecting")).extracting(r -> r.header("Authorization").orElseThrow())
                .containsExactly("Bearer token-1", "Bearer token-2");
    }

    @Test
    void authenticatesManualDiscovery() {
        server.on("/protected-utcp", (exchange, request) -> {
            if (!request.header("Authorization").orElse("").equals("Basic " + base64("reader:manual-secret"))) {
                LoopbackServer.respond(exchange, 401, "text/plain", "denied");
                return;
            }
            LoopbackServer.respond(exchange, 200, "application/json", manual());
        });
        Map<String, Object> template = Map.of("name", "guarded", "call_template_type", "http", "url", server.url(
                "/protected-utcp"), "auth",
                Map.of("auth_type", "basic", "username", "reader", "password",
                        "${MANUAL_PASSWORD}"));

        try (UtcpClient client = Utcp.createClient(rootDir, Map.of("variables", Map.of("guarded_MANUAL_PASSWORD",
                "manual-secret", "guarded_API_KEY", "key-123"), "manual_call_templates", List.of(template)))) {
            client.callTool("guarded.header_key", Map.of());
        }

        assertThat(server.lastRequest("/resource").header("X-Api-Key")).contains("key-123");
    }

    private UtcpClient createClient() {
        return Utcp.createClient(rootDir, Map.of("variables", Map.of("secure_API_KEY", "key-123", "secure_USER",
                "alice", "secure_PASSWORD", "pa$$word", "secure_CLIENT_ID", "client-1", "secure_CLIENT_SECRET",
                "secret-1"), "manual_call_templates",
                List.of(Map.of("name", "secure", "call_template_type", "http",
                        "url", server.url("/utcp")))));
    }

    private static String base64(String text) {
        return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    private String manual() {
        String resource = server.url("/resource");
        String oauth = """
                {"auth_type": "oauth2", "token_url": "%s", "client_id": "${CLIENT_ID}",
                 "client_secret": "${CLIENT_SECRET}", "scope": "read"}""".formatted(server.url("/token"));
        return """
                {
                  "tools": [
                    {"name": "header_key", "tool_call_template": {"call_template_type": "http", "url": "%1$s",
                      "auth": {"auth_type": "api_key", "api_key": "${API_KEY}", "var_name": "X-Api-Key"}}},
                    {"name": "query_key", "tool_call_template": {"call_template_type": "http", "url": "%1$s",
                      "auth": {"auth_type": "api_key", "api_key": "${API_KEY}", "var_name": "api_key",
                               "location": "query"}}},
                    {"name": "cookie_key", "tool_call_template": {"call_template_type": "http", "url": "%1$s",
                      "auth": {"auth_type": "api_key", "api_key": "${API_KEY}", "var_name": "session",
                               "location": "cookie"}}},
                    {"name": "basic", "tool_call_template": {"call_template_type": "http", "url": "%1$s",
                      "auth": {"auth_type": "basic", "username": "${USER}", "password": "${PASSWORD}"}}},
                    {"name": "oauth", "tool_call_template": {"call_template_type": "http", "url": "%1$s",
                      "auth": %2$s}},
                    {"name": "oauth_rejected", "tool_call_template": {"call_template_type": "http", "url": "%3$s",
                      "auth": %2$s}}
                  ]
                }
                """.formatted(resource, oauth, server.url("/rejecting"));
    }
}
