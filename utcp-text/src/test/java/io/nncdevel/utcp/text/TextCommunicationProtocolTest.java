package io.nncdevel.utcp.text;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.Utcp;
import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.data.UtcpClientConfig;
import io.nncdevel.utcp.data.auth.ApiKeyAuth;
import io.nncdevel.utcp.data.auth.Auth;
import io.nncdevel.utcp.impl.CorePlugin;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TextCommunicationProtocolTest {

    private static final String JSON_MANUAL = """
            {"utcp_version": "1.0.1", "manual_version": "2.0.0", "tools": [
              {"name": "greet", "description": "Says hello", "tags": ["demo"],
               "tool_call_template": {"call_template_type": "text", "content": "hello"}}]}
            """;

    private static final String YAML_MANUAL = """
            manual_version: 3.0.0
            tools:
              - name: greet
                description: Says hello
                tool_call_template:
                  call_template_type: text
                  content: hello
            """;

    private static final String OPENAPI = """
            openapi: 3.0.0
            info: {title: Weather API, version: 1.2.3}
            servers: [{url: "https://api.example.com/v1"}]
            components:
              securitySchemes:
                key: {type: apiKey, in: query, name: appid}
            security: [{key: []}]
            paths:
              /weather:
                get:
                  operationId: current
                  summary: Current weather
            """;

    private final UtcpRegistry registry = TestHttpCallTemplate.registry();
    private final TextCommunicationProtocol protocol = new TextCommunicationProtocol(registry);
    private UtcpClient client;

    @TempDir
    private Path rootDir;

    @BeforeEach
    void createClient() {
        client = Utcp.createClient(rootDir, UtcpClientConfig.defaults(), registry);
    }

    @AfterEach
    void closeClient() {
        client.close();
    }

    private RegisterManualResult register(String content) {
        return register(new TextCallTemplate("manual", content));
    }

    private RegisterManualResult register(TextCallTemplate template) {
        return protocol.registerManual(client, template);
    }

    @Nested
    class RegisterManual {

        @Test
        void readsAJsonManual() {
            RegisterManualResult result = register(JSON_MANUAL);

            assertThat(result.success()).isTrue();
            assertThat(result.errors()).isEmpty();
            assertThat(result.manual().manualVersion()).isEqualTo("2.0.0");
            assertThat(result.manual().tools()).extracting(Tool::name).containsExactly("greet");
            assertThat(result.manual().tools().get(0).tags()).containsExactly("demo");
        }

        @Test
        void readsAYamlManual() {
            RegisterManualResult result = register(YAML_MANUAL);

            assertThat(result.success()).isTrue();
            assertThat(result.manual().manualVersion()).isEqualTo("3.0.0");
            assertThat(result.manual().tools()).extracting(Tool::name).containsExactly("greet");
        }

        @Test
        void convertsAnOpenApiDocument() {
            RegisterManualResult result = register(OPENAPI);

            assertThat(result.success()).isTrue();
            assertThat(result.manual().manualVersion()).isEqualTo("1.2.3");
            Tool tool = result.manual().tools().get(0);
            assertThat(tool.name()).isEqualTo("current");
            assertThat(tool.toolCallTemplate()).isInstanceOfSatisfying(TestHttpCallTemplate.class, http -> {
                assertThat(http.name()).isEqualTo("manual");
                assertThat(http.url()).isEqualTo("https://api.example.com/v1/weather");
                assertThat(http.auth()).isInstanceOfSatisfying(ApiKeyAuth.class, auth -> assertThat(auth.apiKey())
                        .isEqualTo("${API_KEY}"));
            });
        }

        @Test
        void convertsAnOpenApiDocumentWrittenAsJson() {
            String json = registry.jsonCodec().writeJson(registry.jsonCodec().parseYamlObject(OPENAPI));

            RegisterManualResult result = register(json);

            assertThat(result.success()).isTrue();
            assertThat(result.manual().tools()).extracting(Tool::name).containsExactly("current");
        }

        @Test
        void appliesAuthToolsToGeneratedTools() {
            Auth auth = new ApiKeyAuth("secret", "appid", ApiKeyAuth.Location.QUERY);

            RegisterManualResult result = register(new TextCallTemplate("manual", OPENAPI, null, auth, null));

            assertThat(result.success()).isTrue();
            assertThat(result.manual().tools().get(0).toolCallTemplate().auth()).isEqualTo(auth);
        }

        @Test
        void baseUrlReplacesTheServersOfOpenApiContent() {
            RegisterManualResult result = register(new TextCallTemplate("manual", OPENAPI, "https://other.example/v2",
                    null, null));

            assertThat(result.success()).isTrue();
            assertThat(result.manual().tools().get(0).toolCallTemplate()).isInstanceOfSatisfying(
                    TestHttpCallTemplate.class, http -> assertThat(http.url()).isEqualTo(
                            "https://other.example/v2/weather"));
        }

        @Test
        void reportsABaseUrlThatIsNotAbsolute() {
            RegisterManualResult result = register(new TextCallTemplate("manual", OPENAPI, "/v2", null, null));

            assertThat(result.success()).isFalse();
            assertThat(result.errors()).singleElement().asString().contains("base URL must be absolute");
        }

        @Test
        void ignoresBaseUrlForAUtcpManual() {
            RegisterManualResult result = register(new TextCallTemplate("manual", JSON_MANUAL,
                    "https://other.example", null, null));

            assertThat(result.success()).isTrue();
        }

        @Test
        void reportsContentThatIsNeitherJsonNorYaml() {
            RegisterManualResult result = register("{not: [closed");

            assertThat(result.success()).isFalse();
            assertThat(result.errors()).singleElement().asString().contains("manual").contains("JSON").contains(
                    "YAML");
        }

        @Test
        void reportsADocumentThatIsNotAnObject() {
            RegisterManualResult result = register("[1, 2]");

            assertThat(result.success()).isFalse();
        }

        @Test
        void reportsAnInvalidManual() {
            RegisterManualResult result = register("{\"tools\": [{\"description\": \"no name\"}]}");

            assertThat(result.success()).isFalse();
            assertThat(result.errors()).singleElement().asString().contains("name is required");
        }

        @Test
        void reportsAManualWithoutTools() {
            RegisterManualResult result = register("{\"manual_version\": \"1.0.0\"}");

            assertThat(result.success()).isFalse();
            assertThat(result.errors()).singleElement().asString().contains("tools is required");
        }

        @Test
        void reportsOpenApiContentWhenNoHttpCallTemplateIsRegistered() {
            UtcpRegistry withoutHttp = UtcpRegistry.of(new CorePlugin(), new TextPlugin());
            TextCommunicationProtocol bare = new TextCommunicationProtocol(withoutHttp);

            RegisterManualResult result = bare.registerManual(client, new TextCallTemplate("manual", OPENAPI));

            assertThat(result.success()).isFalse();
            assertThat(result.errors()).singleElement().asString().contains("http");
        }

        @Test
        void rejectsOtherCallTemplates() {
            CallTemplate other = new TestHttpCallTemplate("m", null, null, "GET", "https://example.com");

            assertThatThrownBy(() -> protocol.registerManual(client, other)).isInstanceOf(
                    IllegalArgumentException.class).hasMessageContaining("TextCallTemplate");
        }
    }

    @Nested
    class CallTool {

        @Test
        void returnsTheContent() {
            assertThat(protocol.callTool(client, "m.t", Map.of("ignored", 1), new TextCallTemplate("t", "body")))
                    .isEqualTo("body");
        }

        @Test
        void streamsTheContentAsOneElement() {
            try (ToolStream stream = protocol.callToolStreaming(client, "m.t", Map.of(), new TextCallTemplate("t",
                    "body"))) {
                assertThat(stream).toIterable().containsExactly("body");
            }
        }

        @Test
        void rejectsOtherCallTemplates() {
            CallTemplate other = new TestHttpCallTemplate("m", null, null, "GET", "https://example.com");

            assertThatThrownBy(() -> protocol.callTool(client, "m.t", Map.of(), other)).isInstanceOf(
                    IllegalArgumentException.class);
            assertThatThrownBy(() -> protocol.callToolStreaming(client, "m.t", Map.of(), other)).isInstanceOf(
                    IllegalArgumentException.class);
        }

        @Test
        void deregisterDoesNothing() {
            protocol.deregisterManual(client, new TextCallTemplate("t", "body"));

            assertThat(protocol.callTool(client, "m.t", Map.of(), new TextCallTemplate("t", "body"))).isEqualTo(
                    "body");
        }
    }

    @Nested
    class ThroughTheClient {

        @Test
        void registersAndCallsTextTools() {
            RegisterManualResult result = client.registerManual(new TextCallTemplate("demo", JSON_MANUAL));

            assertThat(result.success()).isTrue();
            assertThat(client.searchTools("hello", 0)).extracting(Tool::name).containsExactly("demo.greet");
            assertThat(client.callTool("demo.greet", Map.of())).isEqualTo("hello");
            assertThat(client.deregisterManual("demo")).isTrue();
        }

        @Test
        void dropsOpenApiToolsUnlessHttpIsAllowed() {
            assertThat(client.registerManual(new TextCallTemplate("weather", OPENAPI)).manual().tools()).isEmpty();

            RegisterManualResult allowed = client.registerManual(new TextCallTemplate("weather2", OPENAPI, null, null,
                    List.of("http")));

            assertThat(allowed.manual().tools()).extracting(Tool::name).containsExactly("weather2.current");
        }

        @Test
        void isFoundByTheServiceLoader() {
            UtcpRegistry loaded = UtcpRegistry.fromServiceLoader(TextPlugin.class.getClassLoader());

            assertThat(loaded.callTemplateTypes()).contains("text");
            assertThat(loaded.communicationProtocol("text")).get().isInstanceOf(TextCommunicationProtocol.class);
        }
    }
}
