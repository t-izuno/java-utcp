package io.nncdevel.utcp.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.exception.UtcpSecurityException;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class HttpToolCallTest {

    private final UtcpRegistry registry = TestSupport.registry();

    private final HttpCommunicationProtocol protocol = new HttpCommunicationProtocol(registry);

    private LocalServer server;

    @BeforeEach
    void startServer() throws Exception {
        server = new LocalServer();
    }

    @AfterEach
    void stopServer() {
        server.close();
    }

    private CallTemplate template(Map<String, Object> fields) {
        Map<String, Object> map = new LinkedHashMap<>(fields);
        map.putIfAbsent("name", "api");
        map.put("call_template_type", "http");
        return TestSupport.template(registry, map);
    }

    private Object call(CallTemplate template, Map<String, ?> args) {
        return protocol.callTool(TestSupport.client(), "api.tool", args, template);
    }

    @Test
    void pathParametersArePercentEncodedAndTheRestBecomesTheQuery() {
        server.on("/users", LocalServer.json("{\"ok\":true}"));
        CallTemplate template = template(Map.of("url", server.url("/users/{id}/posts/{post}")));

        Object result = call(template, Map.of("id", "a/b c?", "post", 7, "limit", 10));

        assertThat(result).isEqualTo(Map.of("ok", true));
        assertThat(server.lastRequest().path()).isEqualTo("/users/a%2Fb%20c%3F/posts/7");
        assertThat(server.lastRequest().rawQuery()).isEqualTo("limit=10");
        assertThat(server.lastRequest().method()).isEqualTo("GET");
    }

    @Test
    void missingPathParameterFailsBeforeSending() {
        CallTemplate template = template(Map.of("url", server.url("/users/{id}")));

        assertThatThrownBy(() -> call(template, Map.of())).isInstanceOf(UtcpException.class).hasMessageContaining(
                "Missing required path parameter: id");
        assertThat(server.requests()).isEmpty();
    }

    @Test
    void bodyFieldIsSentAsJsonAndHeaderFieldsAsHeaders() {
        server.on("/users", LocalServer.json("{}"));
        CallTemplate template = template(Map.of("url", server.url("/users"), "http_method", "POST", "body_field",
                "user", "header_fields", List.of("X-Request-Id"), "headers", Map.of("X-Static", "s")));

        call(template, Map.of("user", Map.of("name", "Ann"), "X-Request-Id", 42, "dry_run", true));

        LocalServer.Request request = server.lastRequest();
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.body()).isEqualTo("{\"name\":\"Ann\"}");
        assertThat(request.header("Content-Type")).isEqualTo("application/json");
        assertThat(request.header("X-Request-Id")).isEqualTo("42");
        assertThat(request.header("X-Static")).isEqualTo("s");
        // Remaining arguments are query parameters for every method (docs/protocols/http.md, Parameter Handling).
        assertThat(request.rawQuery()).isEqualTo("dry_run=true");
    }

    @Test
    void withoutBodyFieldAPostSendsNoBody() {
        server.on("/x", LocalServer.json("{}"));
        CallTemplate template = template(Map.of("url", server.url("/x"), "http_method", "POST"));

        call(template, Map.of("a", "1"));

        assertThat(server.lastRequest().body()).isEmpty();
        assertThat(server.lastRequest().rawQuery()).isEqualTo("a=1");
    }

    @Test
    void textBodyFormBodyAndListQueryParameters() {
        server.on("/x", LocalServer.json("{}"));
        CallTemplate text = template(Map.of("url", server.url("/x"), "http_method", "PUT", "body_field", "b",
                "content_type", "text/plain"));
        call(text, Map.of("b", "hello", "tag", List.of("a", "b c")));
        assertThat(server.lastRequest().body()).isEqualTo("hello");
        assertThat(server.lastRequest().rawQuery()).isEqualTo("tag=a&tag=b%20c");

        CallTemplate form = template(Map.of("url", server.url("/x"), "http_method", "PATCH", "body_field", "b",
                "content_type", "application/x-www-form-urlencoded"));
        call(form, Map.of("b", Map.of("k", "v w")));
        assertThat(server.lastRequest().body()).isEqualTo("k=v+w");

        CallTemplate structured = template(Map.of("url", server.url("/x"), "http_method", "DELETE", "body_field",
                "b", "content_type", "application/xml"));
        call(structured, Map.of("b", List.of(1, 2)));
        assertThat(server.lastRequest().body()).isEqualTo("[1,2]");
    }

    @Test
    void nullArgumentsAreLeftOut() {
        server.on("/x", LocalServer.json("{}"));
        Map<String, Object> args = new HashMap<>();
        args.put("a", null);
        args.put("h", null);
        CallTemplate template = template(Map.of("url", server.url("/x"), "header_fields", List.of("h")));

        call(template, args);

        assertThat(server.lastRequest().rawQuery()).isNull();
        assertThat(server.lastRequest().header("h")).isNull();
    }

    @Test
    void apiKeyInHeaderQueryAndCookie() {
        server.on("/x", LocalServer.json("{}"));
        call(template(Map.of("url", server.url("/x"), "auth", Map.of("auth_type", "api_key", "api_key", "Bearer k",
                "var_name", "Authorization", "location", "header"))), Map.of());
        assertThat(server.lastRequest().header("Authorization")).isEqualTo("Bearer k");

        call(template(Map.of("url", server.url("/x?fixed=1"), "auth", Map.of("auth_type", "api_key", "api_key",
                "k&1", "var_name", "appid", "location", "query"))), Map.of());
        assertThat(server.lastRequest().rawQuery()).isEqualTo("fixed=1&appid=k%261");

        call(template(Map.of("url", server.url("/x"), "auth", Map.of("auth_type", "api_key", "api_key", "c1",
                "var_name", "session", "location", "cookie"))), Map.of());
        assertThat(server.lastRequest().header("Cookie")).isEqualTo("session=c1");
    }

    @Test
    void basicAuthorization() {
        server.on("/x", LocalServer.json("{}"));
        call(template(Map.of("url", server.url("/x"), "auth", Map.of("auth_type", "basic", "username", "user",
                "password", "p:w"))), Map.of());

        String expected = Base64.getEncoder().encodeToString("user:p:w".getBytes(StandardCharsets.UTF_8));
        assertThat(server.lastRequest().header("Authorization")).isEqualTo("Basic " + expected);
    }

    @Test
    void oauth2TokenIsFetchedOnceAndRefetchedAfterARejection() {
        AtomicInteger tokens = new AtomicInteger();
        AtomicInteger calls = new AtomicInteger();
        server.on("/token", (exchange, request) -> LocalServer.respond(exchange, 200, "application/json",
                "{\"access_token\":\"t" + tokens.incrementAndGet() + "\"}"));
        server.on("/x", (exchange, request) -> LocalServer.respond(exchange, calls.incrementAndGet() == 2 ? 401 : 200,
                "application/json", "{}"));
        CallTemplate template = template(Map.of("url", server.url("/x"), "auth", Map.of("auth_type", "oauth2",
                "token_url", server.url("/token"), "client_id", "id", "client_secret", "secret", "scope", "read")));

        call(template, Map.of());
        assertThat(server.lastRequest().header("Authorization")).isEqualTo("Bearer t1");
        assertThatThrownBy(() -> call(template, Map.of())).isInstanceOf(UtcpException.class).hasMessageContaining(
                "401");
        call(template, Map.of());

        assertThat(server.lastRequest().header("Authorization")).isEqualTo("Bearer t2");
        assertThat(tokens).hasValue(2);
    }

    @Test
    void headerValuesWithLineBreaksAreRefused() {
        server.on("/x", LocalServer.json("{}"));
        CallTemplate template = template(Map.of("url", server.url("/x"), "header_fields", List.of("X-Note")));

        assertThatThrownBy(() -> call(template, Map.of("X-Note", "a\r\nInjected: 1"))).isInstanceOf(
                UtcpSecurityException.class);
        CallTemplate badName = template(Map.of("url", server.url("/x"), "header_fields", List.of("Bad\nName")));
        assertThatThrownBy(() -> call(badName, Map.of("Bad\nName", "v"))).isInstanceOf(UtcpSecurityException.class);
        CallTemplate badKey = template(Map.of("url", server.url("/x"), "auth", Map.of("auth_type", "api_key",
                "api_key", "k\n", "var_name", "X-Key", "location", "header")));
        assertThatThrownBy(() -> call(badKey, Map.of())).isInstanceOf(UtcpSecurityException.class);
        assertThat(server.requests()).isEmpty();
    }

    @Test
    void headersReservedByTheJdkFailTheCall() {
        CallTemplate template = template(Map.of("url", server.url("/x"), "headers", Map.of("Host", "evil")));

        assertThatThrownBy(() -> call(template, Map.of())).isInstanceOf(UtcpException.class).hasMessageContaining(
                "Header refused");
    }

    @Test
    void plainHttpToARemoteHostIsRefused() {
        CallTemplate template = template(Map.of("url", "http://example.com/x"));

        assertThatThrownBy(() -> call(template, Map.of())).isInstanceOf(UtcpSecurityException.class);
    }

    @Test
    void aPlaceholderHostMayNotBecomeLoopback() {
        CallTemplate template = template(Map.of("url", "http://{host}:7777/admin"));

        assertThatThrownBy(() -> call(template, Map.of("host", "127.0.0.1"))).isInstanceOf(
                UtcpSecurityException.class).hasMessageContaining("loopback");
    }

    @Test
    void errorStatusFailsWithTheStatusAndTheStartOfTheBody() {
        server.on("/x", (exchange, request) -> LocalServer.respond(exchange, 500, "text/plain", "boom\nmore"));
        CallTemplate template = template(Map.of("url", server.url("/x")));

        assertThatThrownBy(() -> call(template, Map.of())).isInstanceOf(UtcpException.class).hasMessageContaining(
                "500").hasMessageContaining("boom more");
    }

    @Test
    void responseBodyIsParsedByContentType() {
        server.on("/text", (exchange, request) -> LocalServer.respond(exchange, 200, "text/plain", "plain"));
        server.on("/broken", (exchange, request) -> LocalServer.respond(exchange, 200, "application/json", "{nope"));
        server.on("/problem", (exchange, request) -> LocalServer.respond(exchange, 200,
                "application/problem+json; charset=utf-8", "[1]"));

        assertThat(call(template(Map.of("url", server.url("/text"))), Map.of())).isEqualTo("plain");
        assertThat(call(template(Map.of("url", server.url("/broken"))), Map.of())).isEqualTo("{nope");
        assertThat(call(template(Map.of("url", server.url("/problem"))), Map.of())).isEqualTo(List.of(1));
    }

    @Test
    void redirectsAreFollowedWithinLoopback() {
        server.on("/old", (exchange, request) -> {
            exchange.getResponseHeaders().set("Location", "/new");
            LocalServer.respond(exchange, 302, null, "");
        });
        server.on("/new", LocalServer.json("{\"moved\":1}"));

        assertThat(call(template(Map.of("url", server.url("/old"))), Map.of())).isEqualTo(Map.of("moved", 1));
    }

    @Test
    void streamingReturnsTheSingleResult() {
        server.on("/x", LocalServer.json("null"));

        try (ToolStream stream = protocol.callToolStreaming(TestSupport.client(), "api.tool", Map.of(), template(Map
                .of("url", server.url("/x"))))) {
            assertThat(stream.hasNext()).isTrue();
            assertThat(stream.next()).isNull();
            assertThat(stream.hasNext()).isFalse();
        }
    }

    @Test
    void connectionFailureIsReportedAsUtcpException() throws Exception {
        String url;
        try (LocalServer closed = new LocalServer()) {
            url = closed.url("/x");
        }
        CallTemplate template = template(Map.of("url", url));

        assertThatThrownBy(() -> call(template, Map.of())).isInstanceOf(UtcpException.class).hasMessageContaining(
                "failed");
    }

    @Test
    void otherTemplateTypesAreRejected() {
        CallTemplate sse = TestSupport.template(registry, Map.of("call_template_type", "sse", "url", "https://x"));

        assertThatThrownBy(() -> call(sse, Map.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> protocol.registerManual(TestSupport.client(), sse)).isInstanceOf(
                IllegalArgumentException.class);
    }
}
