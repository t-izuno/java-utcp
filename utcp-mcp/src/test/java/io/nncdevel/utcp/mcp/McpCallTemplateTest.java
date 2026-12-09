package io.nncdevel.utcp.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.auth.OAuth2Auth;
import io.nncdevel.utcp.exception.UtcpSerializerValidationException;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Converts {@code mcp} call templates to and from their JSON objects. */
class McpCallTemplateTest {

    private static final UtcpRegistry REGISTRY = UtcpRegistry.fromServiceLoader(McpCallTemplateTest.class
            .getClassLoader());

    @Test
    void fromMap_specificationExample_readsEveryField() {
        CallTemplate template = REGISTRY.callTemplateFromMap(Map.of(
                "name", "files",
                "call_template_type", "mcp",
                "config", Map.of("mcpServers", Map.of("filesystem", Map.of(
                        "command", "node",
                        "args", List.of("mcp-server.js"),
                        "cwd", "/app/mcp",
                        "env", Map.of("NODE_ENV", "production")))),
                "auth", Map.of("auth_type", "oauth2", "client_id", "id", "client_secret", "secret", "token_url",
                        "https://auth.example.com/token", "scope", "read:tools"),
                "register_resources_as_tools", true));

        assertThat(template).isEqualTo(new McpCallTemplate("files", Map.of("filesystem", new McpServerConfig.Stdio(
                "node", List.of("mcp-server.js"), "/app/mcp", Map.of("NODE_ENV", "production"))), new OAuth2Auth(
                        "https://auth.example.com/token", "id", "secret", "read:tools"),
                true, null));
    }

    @Test
    void fromMap_httpServer_readsUrlHeadersAndToken() {
        McpCallTemplate template = parse(Map.of("remote", Map.of("transport", "http", "url",
                "https://mcp.example.com/api", "headers", Map.of("X-Trace", "1"), "auth_token", "abc")));

        assertThat(template.mcpServers()).containsEntry("remote", new McpServerConfig.Http(
                "https://mcp.example.com/api", Map.of("X-Trace", "1"), "abc"));
        assertThat(template.registerResourcesAsTools()).isFalse();
        assertThat(template.auth()).isNull();
    }

    @Test
    void fromMap_urlWithoutTransport_isAnHttpServer() {
        assertThat(parse(Map.of("remote", Map.of("url", "https://mcp.example.com"))).mcpServers().get("remote"))
                .isInstanceOf(McpServerConfig.Http.class);
    }

    @Test
    void fromMap_commandArray_splitsTheExecutableFromTheArguments() {
        McpCallTemplate template = parse(Map.of("server", Map.of("transport", "stdio", "command", List.of("python",
                "-m", "my_mcp_server"), "args", List.of("--verbose"))));

        assertThat(template.mcpServers().get("server")).isEqualTo(new McpServerConfig.Stdio("python", List.of("-m",
                "my_mcp_server", "--verbose"), null, Map.of()));
    }

    @Test
    void fromMap_unknownServerFields_areIgnored() {
        assertThat(parse(Map.of("server", Map.of("command", "node", "disabled", false))).mcpServers()).containsKey(
                "server");
    }

    @Test
    void fromMap_keepsTheServerOrder() {
        Map<String, Object> servers = new LinkedHashMap<>();
        servers.put("zeta", Map.of("command", "z"));
        servers.put("alpha", Map.of("command", "a"));

        assertThat(parse(servers).mcpServers().keySet()).containsExactly("zeta", "alpha");
    }

    @Test
    void fromMap_missingConfig_isRejectedWithItsPath() {
        assertThatThrownBy(() -> REGISTRY.callTemplateFromMap(Map.of("name", "m", "call_template_type", "mcp")))
                .isInstanceOf(UtcpSerializerValidationException.class)
                .hasMessageContaining("config");
    }

    @Test
    void fromMap_serverWithoutCommandOrUrl_isRejected() {
        assertThatThrownBy(() -> parse(Map.of("server", Map.of("cwd", "/tmp"))))
                .isInstanceOf(UtcpSerializerValidationException.class)
                .hasMessageContaining("mcpServers.server.command");
    }

    @Test
    void fromMap_unknownTransport_isRejected() {
        assertThatThrownBy(() -> parse(Map.of("server", Map.of("transport", "sse", "url", "https://x.example"))))
                .isInstanceOf(UtcpSerializerValidationException.class)
                .hasMessageContaining("transport");
    }

    @Test
    void fromMap_emptyCommand_isRejected() {
        assertThatThrownBy(() -> parse(Map.of("server", Map.of("command", ""))))
                .isInstanceOf(UtcpSerializerValidationException.class);
        assertThatThrownBy(() -> parse(Map.of("server", Map.of("command", List.of()))))
                .isInstanceOf(UtcpSerializerValidationException.class);
    }

    @Test
    void fromMap_emptyUrl_isRejected() {
        assertThatThrownBy(() -> parse(Map.of("server", Map.of("transport", "http", "url", ""))))
                .isInstanceOf(UtcpSerializerValidationException.class);
    }

    @Test
    void fromMap_emptyServerName_isRejected() {
        assertThatThrownBy(() -> parse(Map.of("", Map.of("command", "node"))))
                .isInstanceOf(UtcpSerializerValidationException.class);
    }

    @Test
    void fromMap_authTokenWithAuthorizationHeader_isRejected() {
        assertThatThrownBy(() -> parse(Map.of("remote", Map.of("url", "https://x.example", "auth_token", "a",
                "headers", Map.of("AUTHORIZATION", "Bearer b")))))
                .isInstanceOf(UtcpSerializerValidationException.class)
                .hasMessageContaining("auth_token");
    }

    @Test
    void fromMap_nonOAuth2Auth_isRejected() {
        Map<String, Object> map = template(Map.of("server", Map.of("command", "node")));
        map.put("auth", Map.of("auth_type", "api_key", "api_key", "k", "var_name", "X-Key", "location", "header"));

        assertThatThrownBy(() -> REGISTRY.callTemplateFromMap(map))
                .isInstanceOf(UtcpSerializerValidationException.class)
                .hasMessageContaining("oauth2");
    }

    @Test
    void toMap_roundTripsBothServerKinds() {
        Map<String, McpServerConfig> servers = new LinkedHashMap<>();
        servers.put("local", new McpServerConfig.Stdio("node", List.of("server.js"), "work", Map.of("A", "1")));
        servers.put("bare", new McpServerConfig.Stdio("node", List.of(), null, Map.of()));
        servers.put("remote", new McpServerConfig.Http("https://mcp.example.com", Map.of("X", "1"), "token"));
        servers.put("open", new McpServerConfig.Http("https://open.example.com", Map.of(), null));
        McpCallTemplate template = new McpCallTemplate("m", servers, new OAuth2Auth("https://auth.example.com/t",
                "id", "secret", null), true, List.of("mcp"));

        Map<String, Object> map = REGISTRY.callTemplateToMap(template);

        assertThat(map).containsEntry("call_template_type", "mcp").containsEntry("register_resources_as_tools", true);
        assertThat(REGISTRY.callTemplateFromMap(map)).isEqualTo(template);
    }

    @Test
    void toString_hidesCredentials() {
        assertThat(new McpServerConfig.Http("https://x.example", Map.of("X-Key", "secret-header"), "secret-token"))
                .asString()
                .doesNotContain("secret-header", "secret-token")
                .contains("X-Key");
        assertThat(new McpServerConfig.Stdio("node", List.of(), null, Map.of("TOKEN", "secret-env")))
                .asString()
                .doesNotContain("secret-env")
                .contains("TOKEN");
    }

    @Test
    void toString_stdio_hidesArgumentValues() {
        assertThat(new McpServerConfig.Stdio("node", List.of("--token", "secret-arg"), null, Map.of()))
                .asString()
                .doesNotContain("secret-arg")
                .contains("args=2 not shown");
    }

    @Test
    void toString_http_showsOnlyTheOriginOfTheUrl() {
        assertThat(new McpServerConfig.Http("https://x.example:8443/v1/secret-path?key=secret-query", Map.of(), null))
                .asString()
                .doesNotContain("secret-path", "secret-query")
                .contains("https://x.example:8443");
    }

    @Test
    void toString_httpWithUnparsableUrl_hidesTheWholeUrl() {
        assertThat(new McpServerConfig.Http("https://x example/secret-path", Map.of(), null))
                .asString()
                .doesNotContain("secret-path", "x example")
                .contains("url=...");
    }

    @Test
    void stdio_emptyCommand_isRejectedByTheConstructor() {
        assertThatThrownBy(() -> new McpServerConfig.Stdio("", List.of(), null, Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static McpCallTemplate parse(Map<String, Object> servers) {
        return (McpCallTemplate) REGISTRY.callTemplateFromMap(template(servers));
    }

    private static Map<String, Object> template(Map<String, Object> servers) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("name", "manual");
        map.put("call_template_type", "mcp");
        map.put("config", Map.of("mcpServers", servers));
        return map;
    }
}
