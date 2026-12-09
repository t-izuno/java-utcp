package io.nncdevel.utcp.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.Utcp;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.data.UtcpClientConfig;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.io.IOException;
import java.net.http.HttpClient;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Registers and calls MCP tools over streamable HTTP against a loopback server, with and without OAuth2. */
class McpHttpTest {

    private static final UtcpRegistry REGISTRY = UtcpRegistry.fromServiceLoader(McpHttpTest.class.getClassLoader());

    @TempDir
    Path rootDir;

    private HttpTestServer server;

    private UtcpClient client;

    @BeforeEach
    void start() throws IOException {
        server = new HttpTestServer();
        client = Utcp.createClient(rootDir, UtcpClientConfig.defaults(), REGISTRY);
    }

    @AfterEach
    void stop() {
        client.close();
        server.close();
    }

    @Test
    void registerManual_httpServer_listsAndCallsTools() {
        RegisterManualResult result = register(manual("remote", Map.of("url", server.url("/mcp")), null));

        assertThat(result.success()).as(String.valueOf(result.errors())).isTrue();
        assertThat(result.manual().tools()).extracting(Tool::name).containsExactly("remote.api.whoami");
        assertThat(client.callTool("remote.api.whoami", Map.of())).isEqualTo("none");
    }

    @Test
    void callTool_manualOAuth2_sendsTheTokenAsBearerAndReusesIt() {
        register(manual("remote", Map.of("url", server.url("/mcp")), oauth2(server.url("/token"), "client-a")));

        assertThat(client.callTool("remote.api.whoami", Map.of())).isEqualTo("Bearer token-1");
        assertThat(client.callTool("remote.api.whoami", Map.of())).isEqualTo("Bearer token-1");
        assertThat(server.tokensIssued()).isEqualTo(1);
        assertThat(server.authorizations()).containsOnly("Bearer token-1");
    }

    @Test
    void callTool_tokenRequestFailsAfterTheSessionWasOpened_throwsUtcpExceptionNamingTheServer() {
        register(manual("remote", Map.of("url", server.url("/mcp")), oauth2(server.url("/token-uncached"),
                "client-a")));
        server.dropTokenRequests();

        assertThatThrownBy(() -> client.callTool("remote.api.whoami", Map.of()))
                .isInstanceOf(UtcpException.class)
                .hasMessage("Could not get an OAuth2 token for MCP server 'api'")
                .hasRootCauseInstanceOf(IOException.class);
    }

    @Test
    void callTool_serverWithAuthToken_keepsItsOwnTokenAndSkipsTheManualOAuth2() {
        register(manual("remote", Map.of("url", server.url("/mcp"), "auth_token", "own-token"), oauth2(server.url(
                "/token"), "client-a")));

        assertThat(client.callTool("remote.api.whoami", Map.of())).isEqualTo("Bearer own-token");
        assertThat(server.tokensIssued()).isZero();
    }

    @Test
    void callTool_serverWithAuthorizationHeader_keepsItsOwnHeaderAndSkipsTheManualOAuth2() {
        register(manual("remote", Map.of("url", server.url("/mcp"), "headers", Map.of("authorization", "Basic abc")),
                oauth2(server.url("/token"), "client-a")));

        assertThat(client.callTool("remote.api.whoami", Map.of())).isEqualTo("Basic abc");
        assertThat(server.tokensIssued()).isZero();
    }

    @Test
    void callTool_twoManualsWithOtherCredentials_useSeparateSessionsAndTokens() {
        register(manual("first", Map.of("url", server.url("/mcp")), oauth2(server.url("/token"), "client-a")));
        register(manual("second", Map.of("url", server.url("/mcp")), oauth2(server.url("/token"), "client-b")));

        assertThat(client.callTool("first.api.whoami", Map.of())).isEqualTo("Bearer token-1");
        assertThat(client.callTool("second.api.whoami", Map.of())).isEqualTo("Bearer token-2");
    }

    @Test
    void registerManual_tokenEndpointRedirects_failsBeforeTheServerIsContacted() {
        RegisterManualResult result = register(manual("remote", Map.of("url", server.url("/mcp")), oauth2(server.url(
                "/token-redirect"), "client-a")));

        assertThat(result.success()).isFalse();
        assertThat(result.errors()).singleElement().asString().containsIgnoringCase("redirect");
        assertThat(server.tokensIssued()).isZero();
        assertThat(server.authorizations()).isEmpty();
    }

    @Test
    void registerManual_tokenWithInvisibleCharacters_failsBeforeTheServerIsContacted() {
        RegisterManualResult result = register(manual("remote", Map.of("url", server.url("/mcp")), oauth2(server.url(
                "/token-bad"), "client-a")));

        assertThat(result.success()).isFalse();
        assertThat(result.errors()).singleElement().asString().contains("visible ASCII");
        assertThat(server.authorizations()).isEmpty();
    }

    @Test
    void registerManual_plainHttpTokenUrlToARemoteHost_isRefused() {
        RegisterManualResult result = register(manual("remote", Map.of("url", server.url("/mcp")), oauth2(
                "http://auth.example.com/token", "client-a")));

        assertThat(result.success()).isFalse();
        assertThat(result.errors()).singleElement().asString().contains("not allowed");
        assertThat(server.authorizations()).isEmpty();
    }

    @Test
    void registerManual_plainHttpToARemoteHost_isRefused() {
        RegisterManualResult result = register(manual("remote", Map.of("url", "http://mcp.example.com/mcp"), null));

        assertThat(result.success()).isFalse();
        assertThat(result.errors()).singleElement().asString().contains("not allowed");
    }

    @Test
    void registerManual_serverEndpointRedirects_isNotFollowed() {
        RegisterManualResult result = register(manual("remote", Map.of("url", server.url("/redirect")), null));

        assertThat(result.success()).isFalse();
        assertThat(server.targetHits()).isZero();
    }

    @Test
    void registerManual_loopbackWebSocketUrl_isRefusedAsUnsupported() {
        RegisterManualResult result = register(manual("remote", Map.of("url", "ws://127.0.0.1:1/mcp"), null));

        assertThat(result.success()).isFalse();
        assertThat(result.errors()).singleElement().asString().contains("WebSocket");
    }

    @Test
    void registerManual_plainWebSocketToARemoteHost_isRefusedByTheDestinationRule() {
        RegisterManualResult result = register(manual("remote", Map.of("url", "ws://mcp.example.com/mcp"), null));

        assertThat(result.success()).isFalse();
        assertThat(result.errors()).singleElement().asString().contains("not allowed");
    }

    @Test
    void registerManual_headerWithLineBreak_isRefused() {
        RegisterManualResult result = register(manual("remote", Map.of("url", server.url("/mcp"), "headers", Map.of(
                "X-Test", "a\r\nInjected: b")), null));

        assertThat(result.success()).isFalse();
        assertThat(server.authorizations()).isEmpty();
    }

    @Test
    void registerManual_usesTheRegistryHttpClientFactory() {
        AtomicInteger builders = new AtomicInteger();
        UtcpRegistry registry = UtcpRegistry.builder()
                .plugins(McpHttpTest.class.getClassLoader())
                .httpClientFactory(() -> {
                    builders.incrementAndGet();
                    return HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5));
                })
                .build();
        try (UtcpClient own = Utcp.createClient(rootDir, UtcpClientConfig.defaults(), registry)) {
            int beforeRegistration = builders.get();
            RegisterManualResult result = own.registerManual(registry.callTemplateFromMap(manual("remote", Map.of(
                    "url", server.url("/mcp")), null)));

            assertThat(result.success()).as(String.valueOf(result.errors())).isTrue();
            assertThat(builders.get()).isGreaterThan(beforeRegistration);
        }
    }

    private RegisterManualResult register(Map<String, Object> manual) {
        return client.registerManual(REGISTRY.callTemplateFromMap(manual));
    }

    private static Map<String, Object> oauth2(String tokenUrl, String clientId) {
        return Map.of("auth_type", "oauth2", "token_url", tokenUrl, "client_id", clientId, "client_secret", "secret",
                "scope", "mcp:access");
    }

    private static Map<String, Object> manual(String name, Map<String, Object> server, Map<String, Object> auth) {
        Map<String, Object> entry = new LinkedHashMap<>(server);
        entry.put("transport", "http");
        Map<String, Object> manual = new LinkedHashMap<>();
        manual.put("name", name);
        manual.put("call_template_type", "mcp");
        manual.put("config", Map.of("mcpServers", Map.of("api", entry)));
        if (auth != null) {
            manual.put("auth", auth);
        }
        return manual;
    }

    @Test
    void searchTools_findsRegisteredHttpTools() {
        register(manual("remote", Map.of("url", server.url("/mcp")), null));

        assertThat(client.searchTools("Authorization", 5, List.of())).extracting(Tool::name)
                .containsExactly("remote.api.whoami");
    }
}
