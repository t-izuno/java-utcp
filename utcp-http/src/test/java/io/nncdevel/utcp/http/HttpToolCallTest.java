package io.nncdevel.utcp.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.exception.UtcpSecurityException;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class HttpToolCallTest {

    private final UtcpRegistry registry = TestSupport.registry();

    private final HttpCommunicationProtocol protocol = new HttpCommunicationProtocol(registry);

    private LoopbackServer server;

    @BeforeEach
    void startServer() throws Exception {
        server = new LoopbackServer();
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
        server.on("/users", LoopbackServer.json("{\"ok\":true}"));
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
        server.on("/users", LoopbackServer.json("{}"));
        CallTemplate template = template(Map.of("url", server.url("/users"), "http_method", "POST", "body_field",
                "user", "header_fields", List.of("X-Request-Id"), "headers", Map.of("X-Static", "s")));

        call(template, Map.of("user", Map.of("name", "Ann"), "X-Request-Id", 42, "dry_run", true));

        LoopbackServer.Request request = server.lastRequest();
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.body()).isEqualTo("{\"name\":\"Ann\"}");
        assertThat(request.header("Content-Type")).contains("application/json");
        assertThat(request.header("X-Request-Id")).contains("42");
        assertThat(request.header("X-Static")).contains("s");
        // Remaining arguments are query parameters for every method (docs/protocols/http.md, Parameter Handling).
        assertThat(request.rawQuery()).isEqualTo("dry_run=true");
    }

    @Test
    void withoutBodyFieldAPostSendsNoBody() {
        server.on("/x", LoopbackServer.json("{}"));
        CallTemplate template = template(Map.of("url", server.url("/x"), "http_method", "POST"));

        call(template, Map.of("a", "1"));

        assertThat(server.lastRequest().body()).isEmpty();
        assertThat(server.lastRequest().rawQuery()).isEqualTo("a=1");
    }

    @ParameterizedTest
    @CsvSource({".,%2E", "..,%2E%2E", "...,...", ".a,.a", "a.,a."})
    void pathArgumentThatIsADotSegmentIsSentAsALiteralSegment(String argument, String segment) {
        server.on("/files", LoopbackServer.json("{}"));
        CallTemplate template = template(Map.of("url", server.url("/files/{name}/meta")));

        call(template, Map.of("name", argument));

        assertThat(server.lastRequest().path()).isEqualTo("/files/" + segment + "/meta");
    }

    @Test
    void stringBodyIsSentAsItIsForATextContentType() {
        server.on("/x", LoopbackServer.json("{}"));
        CallTemplate template = template(Map.of("url", server.url("/x"), "http_method", "PUT", "body_field", "b",
                "content_type", "text/plain"));

        call(template, Map.of("b", "hello"));

        assertThat(server.lastRequest().body()).isEqualTo("hello");
    }

    @Test
    void listArgumentBecomesOneQueryParameterPerElement() {
        server.on("/x", LoopbackServer.json("{}"));
        CallTemplate template = template(Map.of("url", server.url("/x")));

        call(template, Map.of("tag", List.of("a", "b c")));

        assertThat(server.lastRequest().rawQuery()).isEqualTo("tag=a&tag=b%20c");
    }

    @Test
    void objectBodyIsFormEncodedForTheFormContentType() {
        server.on("/x", LoopbackServer.json("{}"));
        CallTemplate template = template(Map.of("url", server.url("/x"), "http_method", "PATCH", "body_field", "b",
                "content_type", "application/x-www-form-urlencoded"));

        call(template, Map.of("b", Map.of("k", "v w")));

        assertThat(server.lastRequest().body()).isEqualTo("k=v+w");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"application/xml|[1, 2]", "text/plain|{\"k\": 1}",
            "application/x-www-form-urlencoded|[1, 2]"})
    void structuredBodyWithAContentTypeThatIsNeitherJsonNorFormIsNotSent(String contentType, String bodyJson) {
        server.on("/x", LoopbackServer.json("{}"));
        CallTemplate template = template(Map.of("url", server.url("/x"), "http_method", "POST", "body_field", "b",
                "content_type", contentType));
        Object body = registry.jsonCodec().parseJson(bodyJson);

        assertThatThrownBy(() -> call(template, Map.of("b", body))).isInstanceOf(UtcpException.class)
                .hasMessageContaining(contentType);
        assertThat(server.requests()).isEmpty();
    }

    @Test
    void numberBodyIsSentAsJsonTextForAnyContentType() {
        server.on("/x", LoopbackServer.json("{}"));
        CallTemplate template = template(Map.of("url", server.url("/x"), "http_method", "POST", "body_field", "b",
                "content_type", "text/plain"));

        call(template, Map.of("b", 42));

        assertThat(server.lastRequest().body()).isEqualTo("42");
    }

    @Test
    void nullArgumentsAreLeftOut() {
        server.on("/x", LoopbackServer.json("{}"));
        Map<String, Object> args = new HashMap<>();
        args.put("a", null);
        args.put("h", null);
        CallTemplate template = template(Map.of("url", server.url("/x"), "header_fields", List.of("h")));

        call(template, args);

        assertThat(server.lastRequest().rawQuery()).isEmpty();
        assertThat(server.lastRequest().header("h")).isEmpty();
    }

    @Test
    void apiKeyInTheHeaderLocationIsSentAsThatHeader() {
        server.on("/x", LoopbackServer.json("{}"));

        call(template(Map.of("url", server.url("/x"), "auth", Map.of("auth_type", "api_key", "api_key", "Bearer k",
                "var_name", "Authorization", "location", "header"))), Map.of());

        assertThat(server.lastRequest().header("Authorization")).contains("Bearer k");
    }

    @Test
    void apiKeyInTheQueryLocationIsAppendedToTheQueryOfTheUrl() {
        server.on("/x", LoopbackServer.json("{}"));

        call(template(Map.of("url", server.url("/x?fixed=1"), "auth", Map.of("auth_type", "api_key", "api_key",
                "k&1", "var_name", "appid", "location", "query"))), Map.of());

        assertThat(server.lastRequest().rawQuery()).isEqualTo("fixed=1&appid=k%261");
    }

    @Test
    void apiKeyInTheCookieLocationIsSentAsACookie() {
        server.on("/x", LoopbackServer.json("{}"));

        call(template(Map.of("url", server.url("/x"), "auth", Map.of("auth_type", "api_key", "api_key", "c1",
                "var_name", "session", "location", "cookie"))), Map.of());

        assertThat(server.lastRequest().header("Cookie")).contains("session=c1");
    }

    @Test
    void basicAuthorization() {
        server.on("/x", LoopbackServer.json("{}"));
        call(template(Map.of("url", server.url("/x"), "auth", Map.of("auth_type", "basic", "username", "user",
                "password", "p:w"))), Map.of());

        String expected = Base64.getEncoder().encodeToString("user:p:w".getBytes(StandardCharsets.UTF_8));
        assertThat(server.lastRequest().header("Authorization")).contains("Basic " + expected);
    }

    @Test
    void oauth2TokenIsFetchedOnceAndRefetchedAfterARejection() {
        AtomicInteger tokens = new AtomicInteger();
        server.on("/token", (exchange, request) -> LoopbackServer.respond(exchange, 200, "application/json",
                "{\"access_token\":\"t" + tokens.incrementAndGet() + "\"}"));
        server.on("/x", LoopbackServer.statusesInTurn("{}", 200, 401, 200));
        CallTemplate template = template(Map.of("url", server.url("/x"), "auth", Map.of("auth_type", "oauth2",
                "token_url", server.url("/token"), "client_id", "id", "client_secret", "secret", "scope", "read")));

        call(template, Map.of());
        assertThat(server.lastRequest().header("Authorization")).contains("Bearer t1");
        assertThatThrownBy(() -> call(template, Map.of())).isInstanceOf(UtcpException.class).hasMessageContaining(
                "401");
        call(template, Map.of());

        assertThat(server.lastRequest().header("Authorization")).contains("Bearer t2");
        assertThat(tokens).hasValue(2);
    }

    @Test
    void headerArgumentWithALineBreakIsRefusedBeforeSending() {
        server.on("/x", LoopbackServer.json("{}"));
        CallTemplate template = template(Map.of("url", server.url("/x"), "header_fields", List.of("X-Note")));

        assertThatThrownBy(() -> call(template, Map.of("X-Note", "a\r\nInjected: 1"))).isInstanceOf(
                UtcpSecurityException.class);
        assertThat(server.requests()).isEmpty();
    }

    @Test
    void headerNameWithALineBreakIsRefusedBeforeSending() {
        server.on("/x", LoopbackServer.json("{}"));
        CallTemplate template = template(Map.of("url", server.url("/x"), "header_fields", List.of("Bad\nName")));

        assertThatThrownBy(() -> call(template, Map.of("Bad\nName", "v"))).isInstanceOf(UtcpSecurityException.class);
        assertThat(server.requests()).isEmpty();
    }

    @Test
    void apiKeyWithALineBreakIsRefusedBeforeSending() {
        server.on("/x", LoopbackServer.json("{}"));
        CallTemplate template = template(Map.of("url", server.url("/x"), "auth", Map.of("auth_type", "api_key",
                "api_key", "k\n", "var_name", "X-Key", "location", "header")));

        assertThatThrownBy(() -> call(template, Map.of())).isInstanceOf(UtcpSecurityException.class);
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
        server.on("/x", (exchange, request) -> LoopbackServer.respond(exchange, 500, "text/plain", "boom\nmore"));
        CallTemplate template = template(Map.of("url", server.url("/x")));

        assertThatThrownBy(() -> call(template, Map.of())).isInstanceOf(UtcpException.class).hasMessageContaining(
                "500").hasMessageContaining("boom more");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " \n "})
    void errorStatusWithAnEmptyOrBlankBodyFailsWithTheStatusOnly(String body) {
        server.on("/x", (exchange, request) -> LoopbackServer.respond(exchange, 500, "text/plain", body));
        CallTemplate template = template(Map.of("url", server.url("/x")));

        assertThatThrownBy(() -> call(template, Map.of())).isInstanceOf(UtcpException.class).hasMessageEndingWith(
                "failed with status 500");
    }

    @Test
    void errorBodyOfExactlyTheExcerptLengthIsShownWhole() {
        server.on("/x", (exchange, request) -> LoopbackServer.respond(exchange, 500, "text/plain", "e".repeat(200)));
        CallTemplate template = template(Map.of("url", server.url("/x")));

        assertThatThrownBy(() -> call(template, Map.of())).isInstanceOf(UtcpException.class).hasMessageEndingWith(
                ": " + "e".repeat(200));
    }

    @Test
    void errorBodyOneCharacterOverTheExcerptLengthIsCut() {
        server.on("/x", (exchange, request) -> LoopbackServer.respond(exchange, 500, "text/plain", "e".repeat(200)
                + "f"));
        CallTemplate template = template(Map.of("url", server.url("/x")));

        assertThatThrownBy(() -> call(template, Map.of())).isInstanceOf(UtcpException.class).hasMessageEndingWith(
                ": " + "e".repeat(200) + "...");
    }

    @Test
    void queryArgumentsAreSentAsPlainDecimalsBooleansAndJson() {
        server.on("/x", LoopbackServer.json("{}"));
        CallTemplate template = template(Map.of("url", server.url("/x")));

        call(template, Map.of("amount", new BigDecimal("1E+3"), "flag", true, "filter", Map.of("a", 1)));

        assertThat(server.lastRequest().query()).isEqualTo(Map.of("amount", "1000", "flag", "true", "filter",
                "{\"a\":1}"));
    }

    @Test
    void queryArgumentsAreAddedBeforeTheFragment() {
        server.on("/x", LoopbackServer.json("{}"));
        CallTemplate template = template(Map.of("url", server.url("/x?k=v#part")));

        call(template, Map.of("a", 1));

        assertThat(server.lastRequest().rawQuery()).isEqualTo("k=v&a=1");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/x?", "/x?k=v&"})
    void queryArgumentsFollowAQueryThatEndsInASeparatorDirectly(String path) {
        server.on("/x", LoopbackServer.json("{}"));
        CallTemplate template = template(Map.of("url", server.url(path)));

        call(template, Map.of("a", 1));

        assertThat(server.lastRequest().rawQuery()).isEqualTo(path.substring("/x?".length()) + "a=1");
    }

    @Test
    void nullFieldOfAFormBodyIsLeftOut() {
        server.on("/x", LoopbackServer.json("{}"));
        CallTemplate template = template(Map.of("url", server.url("/x"), "http_method", "POST", "body_field", "b",
                "content_type", "application/x-www-form-urlencoded"));
        Map<String, Object> form = new LinkedHashMap<>();
        form.put("k", "v");
        form.put("gone", null);

        call(template, Map.of("b", form));

        assertThat(server.lastRequest().body()).isEqualTo("k=v");
    }

    @Test
    void authenticationTypeTheProtocolDoesNotKnowIsRejected() {
        CallTemplate template = new HttpCallTemplate("api", "GET", server.url("/x"), "application/json",
                () -> "custom", null, null, null, null, null);

        assertThatThrownBy(() -> call(template, Map.of())).isInstanceOf(UtcpException.class).hasMessage(
                "Authentication type 'custom' is not supported by the HTTP protocols");
        assertThat(server.requests()).isEmpty();
    }

    @Test
    void interruptedToolCallFailsAndKeepsTheInterrupt() {
        UtcpRegistry fakeRegistry = TestSupport.registry(FakeHttpClient.interrupting().factory());
        CallTemplate template = TestSupport.template(fakeRegistry, Map.of("name", "api", "call_template_type", "http",
                "url", "https://api.example.com/x"));
        HttpCommunicationProtocol fakeProtocol = new HttpCommunicationProtocol(fakeRegistry);

        assertThatThrownBy(() -> fakeProtocol.callTool(TestSupport.client(), "api.tool", Map.of(), template))
                .isInstanceOf(UtcpException.class).hasMessage("Call of tool 'api.tool' was interrupted");
        assertThat(Thread.interrupted()).isTrue();
    }

    @Test
    void responseBodyIsParsedByContentType() {
        server.on("/text", (exchange, request) -> LoopbackServer.respond(exchange, 200, "text/plain", "plain"));
        server.on("/broken", (exchange, request) -> LoopbackServer.respond(exchange, 200, "application/json", "{nope"));
        server.on("/problem", (exchange, request) -> LoopbackServer.respond(exchange, 200,
                "application/problem+json; charset=utf-8", "[1]"));

        assertThat(call(template(Map.of("url", server.url("/text"))), Map.of())).isEqualTo("plain");
        assertThat(call(template(Map.of("url", server.url("/broken"))), Map.of())).isEqualTo("{nope");
        assertThat(call(template(Map.of("url", server.url("/problem"))), Map.of())).isEqualTo(List.of(1));
    }

    @ParameterizedTest
    @ValueSource(strings = {"text/plain; charset=ISO-8859-1", "text/plain;format=flowed; charset=\"iso-8859-1\"",
            "text/plain; flag; Charset=ISO-8859-1"})
    void responseBodyIsDecodedWithTheDeclaredCharset(String contentType) {
        server.on("/x", LoopbackServer.encoded(contentType, "caf\u00e9", StandardCharsets.ISO_8859_1));

        assertThat(call(template(Map.of("url", server.url("/x"))), Map.of())).isEqualTo("caf\u00e9");
    }

    @Test
    void responseBodyWithoutACharsetIsDecodedAsUtf8() {
        server.on("/x", LoopbackServer.encoded("text/plain", "caf\u00e9", StandardCharsets.UTF_8));

        assertThat(call(template(Map.of("url", server.url("/x"))), Map.of())).isEqualTo("caf\u00e9");
    }

    @ParameterizedTest
    @ValueSource(strings = {"text/plain; charset=no-such-charset", "text/plain; charset=\"bad name\"",
            "text/plain; charset=\"", "text/plain; charset=\"latin1"})
    void responseBodyInACharsetThatIsUnknownOrInvalidFailsTheCall(String contentType) {
        server.on("/x", LoopbackServer.encoded(contentType, "caf\u00e9", StandardCharsets.ISO_8859_1));

        assertThatThrownBy(() -> call(template(Map.of("url", server.url("/x"))), Map.of())).isInstanceOf(
                UtcpException.class).hasMessageContaining("which is not supported");
    }

    @Test
    void responseBodyOfExactlySixteenMebibytesIsReturned() {
        server.on("/x", LoopbackServer.sized("text/plain", "", 'a', HttpResponses.MAX_BODY_SIZE));

        Object result = call(template(Map.of("url", server.url("/x"))), Map.of());

        assertThat(result).asString().hasSize(16 * 1024 * 1024);
    }

    @Test
    void responseBodyOneByteOverSixteenMebibytesFailsTheCall() {
        server.on("/x", LoopbackServer.sized("text/plain", "", 'a', HttpResponses.MAX_BODY_SIZE + 1));

        assertThatThrownBy(() -> call(template(Map.of("url", server.url("/x"))), Map.of())).isInstanceOf(
                UtcpException.class).hasMessageContaining("longer than 16777216 bytes");
    }

    @Test
    void toolCallWaitsThirtySecondsForTheResponseHeaders() {
        FakeHttpClient fake = new FakeHttpClient(request -> FakeHttpClient.Reply.of(200, "application/json", "{}"));
        UtcpRegistry fakeRegistry = TestSupport.registry(fake.factory());
        CallTemplate template = TestSupport.template(fakeRegistry, Map.of("name", "api", "call_template_type", "http",
                "url", "https://api.example.com/x"));

        new HttpCommunicationProtocol(fakeRegistry).callTool(TestSupport.client(), "api.tool", Map.of(), template);

        assertThat(fake.requests()).singleElement().extracting(request -> request.timeout().orElseThrow())
                .isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void redirectsAreFollowedWithinLoopback() {
        server.on("/old", (exchange, request) -> {
            exchange.getResponseHeaders().set("Location", "/new");
            LoopbackServer.respond(exchange, 302, null, "");
        });
        server.on("/new", LoopbackServer.json("{\"moved\":1}"));

        assertThat(call(template(Map.of("url", server.url("/old"))), Map.of())).isEqualTo(Map.of("moved", 1));
    }

    @Test
    void streamingReturnsTheSingleResult() {
        server.on("/x", LoopbackServer.json("null"));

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
        try (LoopbackServer closed = new LoopbackServer()) {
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
