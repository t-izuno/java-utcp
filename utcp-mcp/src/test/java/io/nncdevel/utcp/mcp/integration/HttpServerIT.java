package io.nncdevel.utcp.mcp.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.Utcp;
import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.mcp.HttpTestServer;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Registers an MCP server reached over streamable HTTP on loopback, with and without OAuth2, and calls its tools
 * through the public API only.
 */
class HttpServerIT {

    @TempDir
    Path rootDir;

    private HttpTestServer server;

    @BeforeEach
    void startServer() throws IOException {
        server = new HttpTestServer();
    }

    @AfterEach
    void stopServer() {
        server.close();
    }

    @Test
    void registersServerFromConfigAndCallsTool() {
        try (UtcpClient client = createClient(Map.of(), manual(Map.of("url", server.url("/mcp")), null))) {
            assertThat(client.searchTools("authorization header", 1)).extracting(Tool::name).containsExactly(
                    "remote.api.whoami");

            assertThat(client.callTool("remote.api.whoami", Map.of())).isEqualTo("none");
            try (ToolStream stream = client.callToolStreaming("remote.api.whoami", Map.of())) {
                assertThat(stream).toIterable().containsExactly("none");
            }
        }
        assertThat(server.initializations()).isEqualTo(1);
    }

    @Test
    void sendsOAuth2TokenOfTheManualAsBearerAndReusesIt() {
        Map<String, Object> oauth2 = Map.of("auth_type", "oauth2", "token_url", server.url("/token"), "client_id",
                "client-a", "client_secret", "${CLIENT_SECRET}", "scope", "mcp:access");
        try (UtcpClient client = createClient(Map.of("remote_CLIENT_SECRET", "secret"), manual(Map.of("url", server
                .url("/mcp")), oauth2))) {
            assertThat(client.callTool("remote.api.whoami", Map.of())).isEqualTo("Bearer token-1");
            assertThat(client.callTool("remote.api.whoami", Map.of())).isEqualTo("Bearer token-1");
        }
        assertThat(server.tokensIssued()).isEqualTo(1);
        assertThat(server.authorizations()).containsOnly("Bearer token-1");
    }

    @Test
    void sendsTheServerTokenFromAVariable() {
        try (UtcpClient client = createClient(Map.of("remote_TOKEN", "own-token"), manual(Map.of("url", server.url(
                "/mcp"), "auth_token", "${TOKEN}"), null))) {
            assertThat(client.callTool("remote.api.whoami", Map.of())).isEqualTo("Bearer own-token");
        }
    }

    @Test
    void reportsJsonRpcErrorOfTheServerAsException() {
        try (UtcpClient client = createClient(Map.of(), manual(Map.of("url", server.url("/mcp-faulty")), null))) {
            assertThatThrownBy(() -> client.callTool("remote.api.rejected", Map.of()))
                    .isInstanceOf(UtcpException.class)
                    .hasMessageContaining("(error -32602): Bad arguments");
            assertThat(client.callTool("remote.api.whoami", Map.of())).isEqualTo("none");
        }
    }

    @Test
    void reportsUnreachableServerAsFailedRegistration() throws IOException {
        RegisterManualResult result = register(manual(Map.of("url", "http://127.0.0.1:" + closedPort() + "/mcp"),
                null));

        assertThat(result.success()).isFalse();
        assertThat(result.errors()).isNotEmpty();
    }

    @Test
    void refusesPlainHttpToARemoteHost() {
        RegisterManualResult result = register(manual(Map.of("url", "http://mcp.example.com/mcp"), null));

        assertThat(result.success()).isFalse();
        assertThat(result.errors()).singleElement().asString().contains("not allowed");
    }

    @Test
    void refusesTokenEndpointThatRedirects() {
        RegisterManualResult result = register(manual(Map.of("url", server.url("/mcp")), Map.of("auth_type",
                "oauth2", "token_url", server.url("/token-redirect"), "client_id", "client-a", "client_secret",
                "secret")));

        assertThat(result.success()).isFalse();
        assertThat(result.errors()).singleElement().asString().containsIgnoringCase("redirect");
        assertThat(server.authorizations()).isEmpty();
    }

    private UtcpClient createClient(Map<String, String> variables, Map<String, Object> manual) {
        return Utcp.createClient(rootDir, Map.of("variables", variables, "manual_call_templates", List.of(manual)));
    }

    private RegisterManualResult register(Map<String, Object> manual) {
        UtcpRegistry registry = UtcpRegistry.defaultRegistry();
        try (UtcpClient client = Utcp.createClient(rootDir, Map.of())) {
            return client.registerManual(registry.callTemplateFromMap(manual));
        }
    }

    private static int closedPort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        }
    }

    private static Map<String, Object> manual(Map<String, Object> server, @Nullable Map<String, Object> auth) {
        Map<String, Object> entry = new LinkedHashMap<>(server);
        entry.put("transport", "http");
        Map<String, Object> manual = new LinkedHashMap<>();
        manual.put("name", "remote");
        manual.put("call_template_type", "mcp");
        manual.put("config", Map.of("mcpServers", Map.of("api", entry)));
        if (auth != null) {
            manual.put("auth", auth);
        }
        return manual;
    }
}
