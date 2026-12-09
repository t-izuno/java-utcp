package io.nncdevel.utcp.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.exception.UtcpSecurityException;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class DeclaredEndpointsTest {

    private static final URI REMOTE = URI.create("https://tools.example.com/manual");

    @Test
    void httpTemplateDeclaresItsUrlAndTokenUrl() {
        Map<String, Object> template = Map.of("call_template_type", "http", "url", "https://api.example.com/x",
                "auth", Map.of("auth_type", "oauth2", "token_url", "http://localhost:9/token", "client_id", "a"));

        assertThat(TrustBoundary.declaredEndpoints(template)).containsExactlyInAnyOrder("https://api.example.com/x",
                "http://localhost:9/token");
    }

    @Test
    void nestedUrlsOfAnyTemplateTypeAreCollected() {
        Map<String, Object> mcp = Map.of("call_template_type", "mcp", "config", Map.of("mcp_servers", Map.of("a", Map
                .of("transport", "http", "url", "http://127.0.0.1:8000/mcp"), "b",
                Map.of("transport", "stdio",
                        "command", "python"))),
                "list", List.of(Map.of("base_url", "https://b.example.com")));

        assertThat(TrustBoundary.declaredEndpoints(mcp)).containsExactlyInAnyOrder("http://127.0.0.1:8000/mcp",
                "https://b.example.com");
    }

    @Test
    void nonStringUrlValuesAndOtherKeysAreIgnored() {
        Map<String, Object> template = Map.of("call_template_type", "cli", "url", 5, "command",
                "curl http://localhost/", "urls", "http://localhost/");

        assertThat(TrustBoundary.declaredEndpoints(template)).isEmpty();
    }

    @Test
    void socketTemplateWithoutAHostDeclaresNoSocketEndpoint() {
        assertThat(TrustBoundary.declaredEndpoints(Map.of("call_template_type", "tcp", "port", 9000))).isEmpty();
    }

    @Test
    void socketTemplatesDeclareTheirHost() {
        assertThat(TrustBoundary.declaredEndpoints(Map.of("call_template_type", "tcp", "host", "127.0.0.1", "port",
                9000))).containsExactly("tcp://127.0.0.1:9000");
        assertThat(TrustBoundary.declaredEndpoints(Map.of("call_template_type", "udp", "host", "::1"))).containsExactly(
                "udp://[::1]");
        assertThat(TrustBoundary.declaredEndpoints(Map.of("call_template_type", "udp", "host", "[::1]", "port",
                "${PORT}"))).containsExactly("udp://[::1]:${PORT}");
        // A host field of another type is not a socket destination.
        assertThat(TrustBoundary.declaredEndpoints(Map.of("call_template_type", "http", "host", "127.0.0.1")))
                .isEmpty();
    }

    @ParameterizedTest
    @MethodSource("loopbackEndpointsOfEveryKind")
    void remoteManualDeclaringALoopbackEndpointIsRefused(Map<String, Object> template) {
        List<String> endpoints = TrustBoundary.declaredEndpoints(template);

        assertThatThrownBy(() -> TrustBoundary.requireNoLoopbackDeclarations(REMOTE, endpoints, "manual"))
                .isInstanceOf(UtcpSecurityException.class);
    }

    @ParameterizedTest
    @MethodSource("loopbackEndpointsOfEveryKind")
    void loopbackManualDeclaringALoopbackEndpointIsAccepted(Map<String, Object> template) {
        List<String> endpoints = TrustBoundary.declaredEndpoints(template);

        assertThatCode(() -> TrustBoundary.requireNoLoopbackDeclarations(URI.create("http://127.0.0.1/m"), endpoints,
                "manual")).doesNotThrowAnyException();
    }

    static Stream<Map<String, Object>> loopbackEndpointsOfEveryKind() {
        return Stream.of(Map.of("call_template_type", "websocket", "url", "ws://localhost:8765"), Map.of(
                "call_template_type", "tcp", "host", "localhost", "port", 1),
                Map.of("call_template_type", "udp",
                        "host", "0x7f000001", "port", 1));
    }

    @Test
    void remoteSocketHostIsAccepted() {
        TrustBoundary.requireNoLoopbackDeclarations(REMOTE, TrustBoundary.declaredEndpoints(Map.of(
                "call_template_type", "tcp", "host", "db.example.com", "port", 5432)), "manual");
    }
}
