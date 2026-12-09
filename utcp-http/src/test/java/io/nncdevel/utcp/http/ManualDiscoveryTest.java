package io.nncdevel.utcp.http;

import static org.assertj.core.api.Assertions.assertThat;

import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.data.auth.ApiKeyAuth;
import io.nncdevel.utcp.registry.UtcpRegistry;
import io.nncdevel.utcp.spi.CommunicationProtocol;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ManualDiscoveryTest {

    private static final String REMOTE_MANUAL = "https://tools.example.com/utcp";

    private final UtcpRegistry registry = TestSupport.registry();

    private LoopbackServer server;

    @BeforeEach
    void startServer() throws Exception {
        server = new LoopbackServer();
    }

    @AfterEach
    void stopServer() {
        server.close();
    }

    private static String manual(String toolUrl) {
        return """
                {"utcp_version": "1.1.0", "manual_version": "2.0.0", "tools": [{
                  "name": "weather", "description": "Current weather",
                  "tool_call_template": {"call_template_type": "http", "url": "%s"}
                }]}""".formatted(toolUrl);
    }

    private static CallTemplate template(UtcpRegistry registry, String type, String url, Map<String, Object> extra) {
        Map<String, Object> map = new LinkedHashMap<>(extra);
        map.put("name", "weather_api");
        map.put("call_template_type", type);
        map.put("url", url);
        return registry.callTemplateFromMap(map);
    }

    private static RegisterManualResult register(UtcpRegistry registry, CallTemplate template) {
        CommunicationProtocol protocol = registry.communicationProtocol(template.callTemplateType()).orElseThrow();
        return protocol.registerManual(TestSupport.client(), template);
    }

    /** Answers requests to {@code host} with a redirect to {@code location}, and other requests with {@code reply}. */
    private static FakeHttpClient redirectingFrom(String host, String location, FakeHttpClient.Reply reply) {
        FakeHttpClient.Reply redirect = new FakeHttpClient.Reply(302, Map.of("Location", List.of(location)), "");
        return new FakeHttpClient(request -> request.uri().getHost().equals(host) ? redirect : reply);
    }

    @Test
    void utcpManualIsRegisteredWithTheTemplateMethodHeadersAndAuth() {
        server.on("/utcp", LoopbackServer.json(manual("http://127.0.0.1:9/w")));
        CallTemplate template = template(registry, "http", server.url("/utcp"), Map.of("http_method", "POST",
                "headers", Map.of("X-Client", "java"), "auth", Map.of("auth_type", "api_key", "api_key", "k",
                        "var_name", "X-Key", "location", "header")));

        RegisterManualResult result = register(registry, template);

        assertThat(result.errors()).isEmpty();
        assertThat(result.success()).isTrue();
        assertThat(result.manual().manualVersion()).isEqualTo("2.0.0");
        assertThat(result.manual().tools()).extracting(t -> t.name()).containsExactly("weather");
        assertThat(server.lastRequest().method()).isEqualTo("POST");
        assertThat(server.lastRequest().header("X-Client")).contains("java");
        assertThat(server.lastRequest().header("X-Key")).contains("k");
    }

    @Test
    void yamlManualIsRecognizedByContentTypeOrExtension() {
        String yaml = """
                utcp_version: "1.1.0"
                tools:
                  - name: y
                    tool_call_template:
                      call_template_type: http
                      url: https://api.example.com/y
                """;
        server.on("/m.yaml", (exchange, request) -> LoopbackServer.respond(exchange, 200, "text/plain", yaml));
        server.on("/m", (exchange, request) -> LoopbackServer.respond(exchange, 200, "application/yaml", yaml));
        server.on("/m.yml", (exchange, request) -> LoopbackServer.respond(exchange, 200, "text/plain", yaml));

        assertThat(register(registry, template(registry, "http", server.url("/m.yaml"), Map.of())).manual().tools())
                .hasSize(1);
        assertThat(register(registry, template(registry, "http", server.url("/m"), Map.of())).manual().tools())
                .hasSize(1);
        assertThat(register(registry, template(registry, "http", server.url("/m.yml"), Map.of())).manual().tools())
                .hasSize(1);
    }

    @Test
    void interruptedDiscoveryIsAFailedResultAndKeepsTheInterrupt() {
        UtcpRegistry remote = TestSupport.registry(FakeHttpClient.interrupting().factory());

        RegisterManualResult result = register(remote, template(remote, "http", REMOTE_MANUAL, Map.of()));

        assertThat(Thread.interrupted()).isTrue();
        assertThat(result.success()).isFalse();
        assertThat(result.errors()).singleElement().asString().endsWith("was interrupted");
    }

    @Test
    void openApiDocumentIsConvertedWithTheManualNameAndAuthTools() {
        String openApi = """
                {"openapi": "3.0.0", "info": {"title": "Weather", "version": "3.1"},
                 "servers": [{"url": "/api"}],
                 "components": {"securitySchemes": {"key": {"type": "apiKey", "in": "query", "name": "appid"}}},
                 "paths": {"/weather": {"get": {"operationId": "current", "security": [{"key": []}],
                   "parameters": [{"name": "q", "in": "query", "schema": {"type": "string"}}]}}}}""";
        server.on("/openapi.json", LoopbackServer.json(openApi));
        CallTemplate template = template(registry, "http", server.url("/openapi.json"), Map.of("auth_tools", Map.of(
                "auth_type", "api_key", "api_key", "secret", "var_name", "appid", "location", "query")));

        RegisterManualResult result = register(registry, template);

        assertThat(result.errors()).isEmpty();
        HttpCallTemplate tool = (HttpCallTemplate) result.manual().tools().getFirst().toolCallTemplate();
        assertThat(tool.name()).isEqualTo("weather_api");
        assertThat(tool.url()).isEqualTo(server.url("/api/weather"));
        assertThat(tool.auth()).isEqualTo(new ApiKeyAuth("secret", "appid", ApiKeyAuth.Location.QUERY));
        assertThat(result.manual().manualVersion()).isEqualTo("3.1");
    }

    @Test
    void errorStatusGivesAFailedResultNamingTheManual() {
        server.on("/missing", (exchange, request) -> LoopbackServer.respond(exchange, 404, "text/plain", "nope"));

        RegisterManualResult result = register(registry, template(registry, "http", server.url("/missing"), Map.of()));

        assertThat(result.success()).isFalse();
        assertThat(result.errors()).singleElement().asString().contains("weather_api").contains("404");
    }

    @Test
    void invalidJsonGivesAFailedResultNamingTheManual() {
        server.on("/garbage", (exchange, request) -> LoopbackServer.respond(exchange, 200, "application/json", "[1"));

        RegisterManualResult result = register(registry, template(registry, "http", server.url("/garbage"), Map.of()));

        assertThat(result.success()).isFalse();
        assertThat(result.errors()).singleElement().asString().contains("weather_api");
    }

    @Test
    void documentThatIsNotAManualGivesAFailedResultNamingTheManual() {
        server.on("/no-tools", LoopbackServer.json("{\"name\": \"x\"}"));

        RegisterManualResult result = register(registry, template(registry, "http", server.url("/no-tools"), Map
                .of()));

        assertThat(result.success()).isFalse();
        assertThat(result.errors()).singleElement().asString().contains("weather_api");
    }

    @Test
    void unreachableServerGivesAFailedResultNamingTheManual() throws Exception {
        String unreachable;
        try (LoopbackServer closed = new LoopbackServer()) {
            unreachable = closed.url("/m");
        }

        RegisterManualResult result = register(registry, template(registry, "http", unreachable, Map.of()));

        assertThat(result.success()).isFalse();
        assertThat(result.errors()).singleElement().asString().contains("weather_api");
    }

    @Test
    void toolWithoutACallTemplateIsCalledWithTheManualCallTemplate() {
        server.on("/utcp", LoopbackServer.json("{\"tools\": [{\"name\": \"weather\"}]}"));
        CallTemplate template = template(registry, "http", server.url("/utcp"), Map.of());

        RegisterManualResult result = register(registry, template);

        assertThat(result.manual().tools()).singleElement().extracting(Tool::toolCallTemplate).isEqualTo(template);
    }

    @Test
    void manualIsDecodedWithTheDeclaredCharset() {
        server.on("/latin1", LoopbackServer.encoded("application/json; charset=ISO-8859-1", manual(
                "https://api.example.com/w").replace("Current weather", "M\u00e9t\u00e9o"),
                StandardCharsets.ISO_8859_1));

        RegisterManualResult result = register(registry, template(registry, "http", server.url("/latin1"), Map.of()));

        assertThat(result.manual().tools()).singleElement().extracting(Tool::description).isEqualTo(
                "M\u00e9t\u00e9o");
    }

    @Test
    void manualOfExactlySixteenMebibytesIsAccepted() {
        server.on("/big", LoopbackServer.sized("application/json", manual("https://api.example.com/w"), ' ',
                HttpResponses.MAX_BODY_SIZE));

        RegisterManualResult result = register(registry, template(registry, "http", server.url("/big"), Map.of()));

        assertThat(result.errors()).isEmpty();
        assertThat(result.manual().tools()).hasSize(1);
    }

    @Test
    void manualOneByteOverSixteenMebibytesGivesAFailedResult() {
        server.on("/big", LoopbackServer.sized("application/json", manual("https://api.example.com/w"), ' ',
                HttpResponses.MAX_BODY_SIZE + 1));

        RegisterManualResult result = register(registry, template(registry, "http", server.url("/big"), Map.of()));

        assertThat(result.success()).isFalse();
        assertThat(result.errors()).singleElement().asString().contains("longer than 16777216 bytes");
    }

    @Test
    void discoveryWaitsTenSecondsForTheResponseHeaders() {
        FakeHttpClient fake = new FakeHttpClient(request -> FakeHttpClient.Reply.of(200, "application/json", manual(
                "https://api.example.com/w")));
        UtcpRegistry remote = TestSupport.registry(fake.factory());

        register(remote, template(remote, "http", REMOTE_MANUAL, Map.of()));

        assertThat(fake.requests()).singleElement().extracting(request -> request.timeout().orElseThrow())
                .isEqualTo(Duration.ofSeconds(10));
    }

    @Test
    void plainHttpDiscoveryToARemoteHostFails() {
        RegisterManualResult result = register(registry, template(registry, "http", "http://example.com/utcp", Map
                .of()));

        assertThat(result.success()).isFalse();
        assertThat(result.errors().getFirst()).contains("not allowed");
    }

    @Test
    void remoteManualMayNotDeclareALoopbackToolUrl() {
        FakeHttpClient fake = new FakeHttpClient(request -> FakeHttpClient.Reply.of(200, "application/json", manual(
                "http://127.0.0.1:9200/_search")));
        UtcpRegistry remote = TestSupport.registry(fake.factory());

        RegisterManualResult result = register(remote, template(remote, "http", REMOTE_MANUAL, Map.of()));

        assertThat(result.success()).isFalse();
        assertThat(result.errors().getFirst()).contains("non-loopback origin").contains("127.0.0.1:9200");
    }

    @Test
    void remoteManualMayNotDeclareALoopbackTokenUrl() {
        String body = """
                {"tools": [{"name": "t", "tool_call_template": {"call_template_type": "http",
                  "url": "https://api.example.com/t",
                  "auth": {"auth_type": "oauth2", "token_url": "http://localhost:8080/token",
                           "client_id": "a", "client_secret": "b"}}}]}""";
        FakeHttpClient fake = new FakeHttpClient(request -> FakeHttpClient.Reply.of(200, "application/json", body));
        UtcpRegistry remote = TestSupport.registry(fake.factory());

        RegisterManualResult result = register(remote, template(remote, "http", REMOTE_MANUAL, Map.of()));

        assertThat(result.success()).isFalse();
        assertThat(result.errors().getFirst()).contains("http://localhost:8080");
    }

    @Test
    void remoteOpenApiMayNotDeclareALoopbackServer() {
        String openApi = """
                {"openapi": "3.0.0", "info": {"title": "t", "version": "1"},
                 "servers": [{"url": "http://127.0.0.1:7777"}],
                 "paths": {"/admin": {"post": {"operationId": "admin"}}}}""";
        FakeHttpClient fake = new FakeHttpClient(request -> FakeHttpClient.Reply.of(200, "application/json", openApi));
        UtcpRegistry remote = TestSupport.registry(fake.factory());

        RegisterManualResult result = register(remote, template(remote, "http", REMOTE_MANUAL, Map.of()));

        assertThat(result.success()).isFalse();
        assertThat(result.errors().getFirst()).contains("127.0.0.1:7777");
    }

    @Test
    void remoteManualWithRemoteOrPlaceholderUrlsIsAccepted() {
        FakeHttpClient fake = new FakeHttpClient(request -> FakeHttpClient.Reply.of(200, "application/json", manual(
                "http://{host}:7777/admin")));
        UtcpRegistry remote = TestSupport.registry(fake.factory());

        RegisterManualResult result = register(remote, template(remote, "http", REMOTE_MANUAL, Map.of()));

        assertThat(result.errors()).isEmpty();
    }

    @Test
    void loopbackDiscoveryThatRedirectsToARemoteOriginLosesTheExemption() {
        // The final URL decides: a loopback manual URL that redirects to a remote origin serves remote content.
        FakeHttpClient fake = redirectingFrom("127.0.0.1", REMOTE_MANUAL, FakeHttpClient.Reply.of(200,
                "application/json", manual("http://127.0.0.1:9/x")));
        UtcpRegistry remote = TestSupport.registry(fake.factory());

        RegisterManualResult result = register(remote, template(remote, "http", "http://127.0.0.1:8000/utcp", Map
                .of()));

        assertThat(result.success()).isFalse();
        assertThat(result.errors().getFirst()).contains("non-loopback origin");
        assertThat(fake.requests()).hasSize(2);
    }

    @Test
    void remoteRedirectIntoLoopbackIsRefused() {
        FakeHttpClient fake = new FakeHttpClient(request -> new FakeHttpClient.Reply(302, Map.of("Location", List.of(
                "http://127.0.0.1:9200/manual")), ""));
        UtcpRegistry remote = TestSupport.registry(fake.factory());

        RegisterManualResult result = register(remote, template(remote, "http", REMOTE_MANUAL, Map.of()));

        assertThat(result.success()).isFalse();
        assertThat(fake.requests()).hasSize(1);
    }

    @Test
    void crossOriginRedirectDropsTheCredentials() {
        FakeHttpClient fake = redirectingFrom("tools.example.com", "https://cdn.example.net/m?appid=k",
                FakeHttpClient.Reply.of(200, "application/json", manual("https://api.example.com/w")));
        UtcpRegistry remote = TestSupport.registry(fake.factory());
        CallTemplate template = template(remote, "http", REMOTE_MANUAL + "?appid=k", Map.of("auth", Map.of(
                "auth_type", "api_key", "api_key", "k", "var_name", "appid", "location", "query"), "headers",
                Map
                        .of("X-Secret", "s")));

        RegisterManualResult result = register(remote, template);

        assertThat(result.errors()).isEmpty();
        java.net.http.HttpRequest second = fake.requests().get(1);
        assertThat(second.uri().getRawQuery()).isNull();
        assertThat(second.headers().firstValue("X-Secret")).isEmpty();
    }

    @Test
    void sseAndStreamableDiscoveryAcceptUtcpManualsOnly() {
        server.on("/utcp", LoopbackServer.json(manual("https://api.example.com/w")));
        server.on("/openapi", LoopbackServer.json("{\"openapi\": \"3.0.0\", \"paths\": {}}"));

        assertThat(register(registry, template(registry, "sse", server.url("/utcp"), Map.of())).success()).isTrue();
        assertThat(register(registry, template(registry, "streamable_http", server.url("/utcp"), Map.of()))
                .success()).isTrue();
        assertThat(register(registry, template(registry, "sse", server.url("/openapi"), Map.of())).success())
                .isFalse();
        assertThat(server.requests()).extracting(LoopbackServer.Request::method).containsOnly("GET");
    }

    @ParameterizedTest
    @ValueSource(strings = {"http", "sse", "streamable_http"})
    void deregisterSendsNoRequest(String type) {
        CallTemplate template = template(registry, "http", server.url("/utcp"), Map.of());

        registry.communicationProtocol(type).orElseThrow().deregisterManual(TestSupport.client(), template);

        assertThat(server.requests()).isEmpty();
    }
}
