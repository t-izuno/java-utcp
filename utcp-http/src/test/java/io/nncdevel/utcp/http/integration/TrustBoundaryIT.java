package io.nncdevel.utcp.http.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.Utcp;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.exception.UtcpSecurityException;
import io.nncdevel.utcp.http.LoopbackServer;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Checks the trust boundary as a user meets it: plain HTTP outside loopback is refused before anything is sent, and
 * redirects are followed one hop at a time, without credentials once the origin changes.
 */
class TrustBoundaryIT {

    /** A plain HTTP URL outside loopback; it is refused by its text, so no connection is attempted. */
    private static final String OUTSIDE_LOOPBACK = "http://example.com";

    @TempDir
    Path rootDir;

    private LoopbackServer server;

    private LoopbackServer otherOrigin;

    @BeforeEach
    void startServers() throws IOException {
        server = new LoopbackServer();
        otherOrigin = new LoopbackServer();
        server.on("/utcp", (exchange, request) -> LoopbackServer.respond(exchange, 200, "application/json",
                manual()));
    }

    @AfterEach
    void stopServers() {
        server.close();
        otherOrigin.close();
    }

    @Test
    void refusesManualOverPlainHttpOutsideLoopback() {
        try (UtcpClient client = Utcp.createClient(rootDir, Map.of())) {
            RegisterManualResult result = client.registerManual(UtcpRegistry.defaultRegistry().callTemplateFromMap(
                    Map.of("name", "remote", "call_template_type", "http", "url", OUTSIDE_LOOPBACK + "/utcp")));

            assertThat(result.success()).isFalse();
            assertThat(result.errors()).singleElement().asString().contains("not allowed").contains(
                    "literal loopback address");
            assertThat(client.searchTools("weather", 10)).isEmpty();
        }
    }

    @Test
    void refusesToolCallOverPlainHttpOutsideLoopback() {
        try (UtcpClient client = createClient()) {
            assertThatThrownBy(() -> client.callTool("site.outside", Map.of())).isInstanceOf(
                    UtcpSecurityException.class).hasMessageContaining("literal loopback address");
        }
    }

    @Test
    void followsSameOriginRedirectWithCredentials() {
        server.on("/moved", LoopbackServer.redirect(307, server.url("/resource")))
                .on("/resource", LoopbackServer.json("{\"ok\":true}"));

        try (UtcpClient client = createClient()) {
            assertThat(client.callTool("site.same_origin", Map.of("q", "x"))).isEqualTo(Map.of("ok", true));
        }

        LoopbackServer.Request followed = server.lastRequest("/resource");
        assertThat(followed.header("X-Api-Key")).contains("key-123");
        assertThat(followed.query()).containsEntry("q", "x");
    }

    @Test
    void dropsCredentialsWhenRedirectChangesOrigin() {
        server.on("/away", LoopbackServer.redirect(307, otherOrigin.url("/resource")));
        otherOrigin.on("/resource", LoopbackServer.json("{\"ok\":true}"));

        try (UtcpClient client = createClient()) {
            assertThat(client.callTool("site.cross_origin", Map.of())).isEqualTo(Map.of("ok", true));
        }

        assertThat(server.lastRequest("/away").header("X-Api-Key")).contains("key-123");
        assertThat(otherOrigin.lastRequest("/resource").header("X-Api-Key")).isEmpty();
    }

    @Test
    void refusesRedirectToPlainHttpOutsideLoopback() {
        server.on("/leave", LoopbackServer.redirect(302, OUTSIDE_LOOPBACK + "/resource"));

        try (UtcpClient client = createClient()) {
            assertThatThrownBy(() -> client.callTool("site.leaving", Map.of())).isInstanceOf(
                    UtcpSecurityException.class).hasMessageContaining("redirect target");
        }
        assertThat(server.requests("/leave")).hasSize(1);
    }

    private UtcpClient createClient() {
        return Utcp.createClient(rootDir, Map.of("variables", Map.of("site_API_KEY", "key-123"),
                "manual_call_templates", List.of(Map.of("name", "site", "call_template_type", "http", "url", server
                        .url("/utcp")))));
    }

    private String manual() {
        return """
                {
                  "tools": [
                    {"name": "outside", "description": "A tool outside loopback",
                     "tool_call_template": {"name": "site", "call_template_type": "http", "url": "%s"}},
                    {"name": "same_origin", "description": "Moved within the origin",
                     "tool_call_template": {"name": "site", "call_template_type": "http", "url": "%s",
                       "auth": {"auth_type": "api_key", "api_key": "${API_KEY}", "var_name": "X-Api-Key"}}},
                    {"name": "cross_origin", "description": "Moved to another origin",
                     "tool_call_template": {"name": "site", "call_template_type": "http", "url": "%s",
                       "auth": {"auth_type": "api_key", "api_key": "${API_KEY}", "var_name": "X-Api-Key"}}},
                    {"name": "leaving", "description": "Moved outside loopback",
                     "tool_call_template": {"name": "site", "call_template_type": "http", "url": "%s"}}
                  ]
                }
                """.formatted(OUTSIDE_LOOPBACK + "/weather", server.url("/moved"), server.url("/away"), server.url(
                "/leave"));
    }
}
