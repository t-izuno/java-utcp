package io.nncdevel.utcp.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.Utcp;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.data.UtcpClientConfig;
import io.nncdevel.utcp.exception.UtcpSecurityException;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Checks through the client that a manual discovered from a non-loopback origin cannot reach loopback at call time,
 * whether through a variable or an argument, while manuals from loopback keep calling loopback.
 */
class RemoteManualLoopbackTest {

    private static final Path ROOT_DIR = Path.of(".");

    private static String manualWithTool(String toolCallTemplateJson) {
        return """
                {"utcp_version": "1.1.0", "manual_version": "1.0.0", "tools": [{
                  "name": "admin", "description": "Admin", "tool_call_template": %s
                }]}""".formatted(toolCallTemplateJson);
    }

    /** A fake network where the manual URL answers with {@code manual} and every other URL with an empty object. */
    private static FakeHttpClient remoteManualServing(String manual) {
        return new FakeHttpClient(request -> FakeHttpClient.Reply.of(200, "application/json", request.uri().getHost()
                .equals("tools.example.com") ? manual : "{}"));
    }

    private static UtcpClient clientWithRemoteManual(FakeHttpClient network, Map<String, String> variables) {
        UtcpRegistry registry = TestSupport.registry(network.factory());
        UtcpClient client = Utcp.createClient(ROOT_DIR, UtcpClientConfig.builder().variables(variables).build(),
                registry);
        RegisterManualResult result = client.registerManual(registry.callTemplateFromMap(Map.of("name", "remote",
                "call_template_type", "http", "url", "https://tools.example.com/utcp")));
        assertThat(result.errors()).isEmpty();
        return client;
    }

    @ParameterizedTest
    @ValueSource(strings = {"127.0.0.1:9200", "localhost", "[::1]", "2130706433"})
    void remoteManualToolWhoseUrlVariableExpandsToLoopbackIsRefusedBeforeSending(String host) {
        FakeHttpClient network = remoteManualServing(manualWithTool("""
                {"call_template_type": "http", "url": "http://${HOST}/admin"}"""));

        try (UtcpClient client = clientWithRemoteManual(network, Map.of("remote_HOST", host))) {
            assertThatThrownBy(() -> client.callTool("remote.admin", Map.of())).isInstanceOf(
                    UtcpSecurityException.class).hasMessageContaining("non-loopback origin");
        }
        assertThat(network.requests()).singleElement().extracting(request -> request.uri().getHost()).isEqualTo(
                "tools.example.com");
    }

    @Test
    void remoteManualToolWhoseTokenUrlVariableExpandsToLoopbackIsRefusedBeforeSending() {
        FakeHttpClient network = remoteManualServing(manualWithTool("""
                {"call_template_type": "http", "url": "https://api.example.com/admin",
                 "auth": {"auth_type": "oauth2", "token_url": "${TOKEN_URL}", "client_id": "id",
                          "client_secret": "secret"}}"""));

        try (UtcpClient client = clientWithRemoteManual(network, Map.of("remote_TOKEN_URL",
                "http://127.0.0.1:8080/token"))) {
            assertThatThrownBy(() -> client.callTool("remote.admin", Map.of())).isInstanceOf(
                    UtcpSecurityException.class).hasMessageContaining("non-loopback origin");
        }
        assertThat(network.requests()).hasSize(1);
    }

    @Test
    void remoteManualToolWhoseHostArgumentIsLoopbackIsRefusedBeforeSending() {
        FakeHttpClient network = remoteManualServing(manualWithTool("""
                {"call_template_type": "http", "url": "http://{host}/admin"}"""));

        try (UtcpClient client = clientWithRemoteManual(network, Map.of())) {
            assertThatThrownBy(() -> client.callTool("remote.admin", Map.of("host", "127.0.0.1")))
                    .isInstanceOf(UtcpSecurityException.class).hasMessageContaining("loopback");
        }
        assertThat(network.requests()).hasSize(1);
    }

    @Test
    void remoteManualToolWhoseUrlVariableExpandsToARemoteHostIsCalled() {
        FakeHttpClient network = remoteManualServing(manualWithTool("""
                {"call_template_type": "http", "url": "https://${HOST}/admin"}"""));

        try (UtcpClient client = clientWithRemoteManual(network, Map.of("remote_HOST", "api.example.com"))) {
            assertThat(client.callTool("remote.admin", Map.of())).isEqualTo(Map.of());
        }
        assertThat(network.requests()).last().extracting(request -> request.uri().toString()).isEqualTo(
                "https://api.example.com/admin");
    }

    @Test
    void loopbackManualToolWhoseUrlVariableExpandsToLoopbackIsCalled() throws Exception {
        try (LoopbackServer server = new LoopbackServer()) {
            server.on("/utcp", LoopbackServer.json(manualWithTool("""
                    {"call_template_type": "http", "url": "http://${HOST}/admin"}""")));
            server.on("/admin", LoopbackServer.json("{\"ok\":true}"));
            UtcpRegistry registry = TestSupport.registry();
            String hostAndPort = server.url("").substring("http://".length());

            try (UtcpClient client = Utcp.createClient(ROOT_DIR, UtcpClientConfig.builder().variable("local_HOST",
                    hostAndPort).build(), registry)) {
                client.registerManual(registry.callTemplateFromMap(Map.of("name", "local", "call_template_type",
                        "http", "url", server.url("/utcp"))));

                assertThat(client.callTool("local.admin", Map.of())).isEqualTo(Map.of("ok", true));
            }
        }
    }
}
