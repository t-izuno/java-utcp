package io.nncdevel.utcp.http.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.Utcp;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.exception.UtcpVariableNotFoundException;
import io.nncdevel.utcp.http.LoopbackServer;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Resolves variables in manual and tool call templates from the config, a dotenv file and the environment.
 *
 * <p>
 * The environment variables {@code environment_TOKEN} and {@code environment_LAYERED} are set by the Failsafe
 * configuration of this module; {@code environment} is the manual name, so they are the namespaced keys of
 * {@code TOKEN} and {@code LAYERED}.
 */
class VariablesIT {

    private static final String DOTENV_FILE = "variables.dotenv";

    @TempDir
    Path rootDir;

    private LoopbackServer server;

    @BeforeEach
    void startServer() throws IOException {
        server = new LoopbackServer();
        server.on("/utcp", (exchange, request) -> LoopbackServer.respond(exchange, 200, "application/json",
                manual()))
                .on("/echo", LoopbackServer.json("{\"ok\":true}"));
        writeDotenv("""
                # Values for the manual named environment
                environment_DOTENV_VALUE=from-dotenv
                environment_SHARED=from-dotenv
                export environment_LAYERED="from-dotenv"
                """);
    }

    @AfterEach
    void stopServer() {
        server.close();
    }

    @Test
    void resolvesVariablesFromConfigDotenvAndEnvironment() {
        try (UtcpClient client = createClient()) {
            client.callTool("environment.echo", Map.of());
        }

        LoopbackServer.Request discovery = server.lastRequest("/utcp");
        assertThat(discovery.header("X-Manual")).contains("from-config");
        LoopbackServer.Request call = server.lastRequest("/echo");
        assertThat(call.header("X-Config")).contains("from-config");
        assertThat(call.header("X-Dotenv")).contains("from-dotenv");
        assertThat(call.header("X-Env")).contains("from-env");
        assertThat(call.header("X-Shared")).as("config wins over dotenv").contains("from-config");
        assertThat(call.header("X-Layered")).as("dotenv wins over environment").contains("from-dotenv");
    }

    @Test
    void substitutesToolVariablesOnEveryCall() throws IOException {
        try (UtcpClient client = createClient()) {
            client.callTool("environment.echo", Map.of());
            writeDotenv("environment_DOTENV_VALUE=changed\nenvironment_SHARED=x\n");
            client.callTool("environment.echo", Map.of());
        }

        List<LoopbackServer.Request> calls = server.requests("/echo");
        assertThat(calls).extracting(r -> r.header("X-Dotenv").orElseThrow()).containsExactly("from-dotenv",
                "changed");
        assertThat(calls.getLast().header("X-Layered")).as("removed from dotenv, so read from the environment")
                .contains("from-env");
    }

    @Test
    void reportsRequiredVariablesWithManualNamespace() {
        try (UtcpClient client = createClient()) {
            assertThat(client.getRequiredVariablesForRegisteredTool("environment.echo")).containsExactlyInAnyOrder(
                    "environment_CONFIG_VALUE", "environment_DOTENV_VALUE", "environment_TOKEN", "environment_SHARED",
                    "environment_LAYERED");
            assertThat(client.getRequiredVariablesForManualAndTools(template("other", "${API_KEY}")))
                    .containsExactly("other_API_KEY");
        }
    }

    @Test
    void doesNotShareVariablesBetweenManuals() {
        try (UtcpClient client = createClient()) {
            CallTemplate other = template("other", "${CONFIG_VALUE}");

            assertThatThrownBy(() -> client.registerManual(other)).isInstanceOf(UtcpVariableNotFoundException.class)
                    .hasMessageContaining("other_CONFIG_VALUE");
            RegisterManualResult retried = client.registerManual(template("other", "plain"));
            assertThat(retried.success()).isTrue();
        }
    }

    @Test
    void failsClientCreationWhenManualVariableIsMissing() {
        Map<String, Object> config = Map.of("manual_call_templates", List.of(Map.of("name", "environment",
                "call_template_type", "http", "url", server.url("/utcp"), "headers", Map.of("X-Manual",
                        "${UNDEFINED}"))));

        assertThatThrownBy(() -> Utcp.createClient(rootDir, config)).isInstanceOf(
                UtcpVariableNotFoundException.class);
        assertThat(server.requests("/utcp")).isEmpty();
    }

    private UtcpClient createClient() {
        return Utcp.createClient(rootDir, Map.of("variables", Map.of("environment_CONFIG_VALUE", "from-config",
                "environment_SHARED", "from-config"), "load_variables_from",
                List.of(Map.of("variable_loader_type",
                        "dotenv", "env_file_path", DOTENV_FILE)),
                "manual_call_templates", List.of(Map.of("name",
                        "environment", "call_template_type", "http", "url", server.url("/utcp"), "headers",
                        Map.of("X-Manual", "${CONFIG_VALUE}")))));
    }

    private CallTemplate template(String name, String headerValue) {
        return UtcpRegistry.defaultRegistry().callTemplateFromMap(Map.of("name", name, "call_template_type", "http",
                "url", server.url("/utcp"), "headers", Map.of("X-Manual", headerValue)));
    }

    private void writeDotenv(String content) throws IOException {
        Files.writeString(rootDir.resolve(DOTENV_FILE), content, StandardCharsets.UTF_8);
    }

    private String manual() {
        return """
                {
                  "tools": [
                    {
                      "name": "echo",
                      "description": "Echo the request",
                      "tool_call_template": {
                        "name": "environment",
                        "call_template_type": "http",
                        "url": "%s",
                        "headers": {
                          "X-Config": "${CONFIG_VALUE}",
                          "X-Dotenv": "$DOTENV_VALUE",
                          "X-Env": "${TOKEN}",
                          "X-Shared": "${SHARED}",
                          "X-Layered": "${LAYERED}"
                        }
                      }
                    }
                  ]
                }
                """.formatted(server.url("/echo"));
    }
}
