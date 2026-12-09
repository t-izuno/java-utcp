package io.nncdevel.utcp.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.data.auth.ApiKeyAuth;
import io.nncdevel.utcp.data.variable.DotEnvVariableLoader;
import io.nncdevel.utcp.exception.UtcpSerializerValidationException;
import io.nncdevel.utcp.registry.UtcpRegistry;
import io.nncdevel.utcp.testsupport.TestCallTemplate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class ModelSerializationTest {

    private final UtcpRegistry registry = TestCallTemplate.registry("test", "http");

    private static Map<String, Object> toolMap(String name) {
        return Map.of("name", name, "description", "Current weather", "inputs", Map.of("type", "object",
                "properties", Map.of("city", Map.of("type", "string"))), "outputs", Map.of("type", "object"), "tags",
                List.of("weather"), "average_response_size", 512, "tool_call_template", Map.of("name", "t",
                        "call_template_type", "http", "url", "https://api/weather"));
    }

    @Nested
    class Tools {

        @Test
        void fullToolRoundTrips() {
            Map<String, Object> map = toolMap("get_weather");

            Tool tool = registry.toolFromMap(map);

            assertThat(tool.name()).isEqualTo("get_weather");
            assertThat(tool.inputs().properties()).containsKey("city");
            assertThat(tool.averageResponseSize()).isEqualTo(512);
            assertThat(tool.toolCallTemplate()).isEqualTo(TestCallTemplate.of("t", "http", "https://api/weather"));
            assertThat(registry.toolToMap(tool)).isEqualTo(map);
        }

        @Test
        void optionalFieldsGetDefaults() {
            Tool tool = registry.toolFromMap(Map.of("name", "t", "tool_call_template", Map.of("name", "c",
                    "call_template_type", "test")));

            assertThat(tool.description()).isEmpty();
            assertThat(tool.tags()).isEmpty();
            assertThat(tool.inputs()).isEqualTo(JsonSchema.empty());
            assertThat(tool.averageResponseSize()).isNull();
            assertThat(registry.toolToMap(tool)).doesNotContainKey("average_response_size");
        }

        @Test
        void missingCallTemplateIsReported() {
            assertThatThrownBy(() -> registry.toolFromMap(Map.of("name", "t"))).isInstanceOf(
                    UtcpSerializerValidationException.class).hasMessage("tool_call_template is required");
        }

        @Test
        void withersReturnModifiedCopies() {
            Tool tool = registry.toolFromMap(toolMap("a"));
            CallTemplate other = TestCallTemplate.of("x", "test", null);

            assertThat(tool.withName("m.a").name()).isEqualTo("m.a");
            assertThat(tool.withName("m.a").description()).isEqualTo(tool.description());
            assertThat(tool.withToolCallTemplate(other).toolCallTemplate()).isSameAs(other);
            assertThat(tool.name()).isEqualTo("a");
        }
    }

    @Nested
    class Manuals {

        @Test
        void manualRoundTrips() {
            Map<String, Object> map = Map.of("utcp_version", "1.0.1", "manual_version", "2.0.0", "tools", List.of(
                    toolMap("a"), toolMap("b")));

            UtcpManual manual = registry.manualFromMap(map);

            assertThat(manual.utcpVersion()).isEqualTo("1.0.1");
            assertThat(manual.tools()).extracting(Tool::name).containsExactly("a", "b");
            assertThat(registry.manualToMap(manual)).isEqualTo(map);
        }

        @Test
        void versionsDefaultToSupportedSpecAndOneZeroZero() {
            UtcpManual manual = registry.manualFromMap(Map.of("tools", List.of()));

            assertThat(manual.utcpVersion()).isEqualTo(UtcpVersion.SPEC_VERSION);
            assertThat(manual.manualVersion()).isEqualTo("1.0.0");
            assertThat(UtcpManual.of(List.of())).isEqualTo(manual);
        }

        @Test
        void toolsAreRequired() {
            assertThatThrownBy(() -> registry.manualFromMap(Map.of())).hasMessage("tools is required");
        }

        @Test
        void invalidToolReportsItsIndex() {
            assertThatThrownBy(() -> registry.manualFromMap(Map.of("tools", List.of(toolMap("a"), Map.of(
                    "description", "x"))))).hasMessage("tools[1].name is required");
        }

        @Test
        void discoveredManualGivesToolsWithoutACallTemplateTheDefaultOne() {
            CallTemplate discovery = TestCallTemplate.of("ws", "test", "wss://example.com/m");
            Map<String, @Nullable Object> withNull = new HashMap<>(Map.of("name", "b"));
            withNull.put("tool_call_template", null);

            UtcpManual manual = registry.manualFromMap(Map.of("tools", List.of(Map.of("name", "a"), withNull)),
                    discovery);

            assertThat(manual.tools()).extracting(Tool::toolCallTemplate).containsExactly(discovery, discovery);
        }

        @Test
        void discoveredManualKeepsTheCallTemplateAToolDeclares() {
            UtcpManual manual = registry.manualFromMap(Map.of("tools", List.of(toolMap("a"))), TestCallTemplate.of(
                    "ws", "test", null));

            assertThat(manual.tools()).singleElement().extracting(Tool::toolCallTemplate).isEqualTo(TestCallTemplate
                    .of("t", "http", "https://api/weather"));
        }

        @Test
        void discoveredManualWithoutAToolsMemberIsRejected() {
            assertThatThrownBy(() -> registry.manualFromMap(Map.of(), TestCallTemplate.of("ws", "test", null)))
                    .hasMessage("tools is required");
        }

        @Test
        void discoveredManualWithAToolThatIsNotAnObjectReportsItsIndex() {
            assertThatThrownBy(() -> registry.manualFromMap(Map.of("tools", List.of(toolMap("a"), "b")),
                    TestCallTemplate.of("ws", "test", null))).hasMessage("tools[1] must be an object");
        }

        @Test
        void discoveredManualWithoutToolsIsRejected() {
            assertThatThrownBy(() -> registry.manualFromMap(Map.of("tools", "none"), TestCallTemplate.of("ws", "test",
                    null))).hasMessage("tools must be an array");
        }

        @Test
        void withToolsReplacesTools() {
            UtcpManual manual = registry.manualFromMap(Map.of("manual_version", "3", "tools", List.of(toolMap(
                    "a"))));

            assertThat(manual.withTools(List.of()).tools()).isEmpty();
            assertThat(manual.withTools(List.of()).manualVersion()).isEqualTo("3");
        }
    }

    @Nested
    class Configs {

        @Test
        void fullConfigRoundTrips() {
            Map<String, Object> map = Map.of("variables", Map.of("weather_API_KEY", "k"), "load_variables_from", List
                    .of(Map.of("variable_loader_type", "dotenv", "env_file_path", ".env")), "tool_repository",
                    Map.of(
                            "tool_repository_type", "in_memory"),
                    "tool_search_strategy", Map.of(
                            "tool_search_strategy_type", "tag_and_description_word_match", "tag_weight", 2.0),
                    "post_processing", List.of(Map.of("tool_post_processor_type", "limit_strings", "limit", 10)),
                    "manual_call_templates", List.of(Map.of("name", "weather", "call_template_type", "http", "auth",
                            Map.of("auth_type", "api_key", "api_key", "${API_KEY}", "var_name", "appid",
                                    "location", "query"))));

            UtcpClientConfig config = registry.configFromMap(map);

            assertThat(config.variables()).containsEntry("weather_API_KEY", "k");
            assertThat(config.loadVariablesFrom()).containsExactly(new DotEnvVariableLoader(".env"));
            assertThat(config.toolSearchStrategy()).containsEntry("tag_weight", 2.0);
            assertThat(config.postProcessing()).singleElement().isEqualTo(Map.of("tool_post_processor_type",
                    "limit_strings", "limit", 10));
            assertThat(config.manualCallTemplates()).singleElement().extracting(CallTemplate::auth).isEqualTo(
                    new ApiKeyAuth("${API_KEY}", "appid", ApiKeyAuth.Location.QUERY));
            assertThat(registry.configToMap(config)).isEqualTo(map);
        }

        @Test
        void emptyMapGivesDefaults() {
            UtcpClientConfig config = registry.configFromMap(Map.of());

            assertThat(config).isEqualTo(UtcpClientConfig.defaults());
            assertThat(config.toolRepository()).isEqualTo(Map.of("tool_repository_type", "in_memory"));
            assertThat(config.toolSearchStrategy()).isEqualTo(Map.of("tool_search_strategy_type",
                    "tag_and_description_word_match"));
            assertThat(config.variables()).isEmpty();
            assertThat(config.postProcessing()).isEmpty();
            assertThat(config.manualCallTemplates()).isEmpty();
        }

        @Test
        void scalarVariablesAreConvertedToStrings() {
            UtcpClientConfig config = registry.configFromMap(Map.of("variables", Map.of("PORT", 8080)));

            assertThat(config.variables()).containsEntry("PORT", "8080");
        }

        @Test
        void invalidManualCallTemplateReportsItsLocation() {
            assertThatThrownBy(() -> registry.configFromMap(Map.of("manual_call_templates", List.of(Map.of(
                    "call_template_type", "grpc"))))).hasMessageStartingWith(
                            "manual_call_templates[0].call_template_type has the unknown value 'grpc'");
        }

        @Test
        void invalidLoaderReportsItsLocation() {
            assertThatThrownBy(() -> registry.configFromMap(Map.of("load_variables_from", List.of(Map.of(
                    "variable_loader_type", "dotenv")))))
                    .hasMessage("load_variables_from[0].env_file_path is required");
        }

        @Test
        void builderAndWitherCopyValues() {
            UtcpClientConfig config = UtcpClientConfig.builder().variable("A", "1").variables(Map.of("B", "2"))
                    .toolRepository(Map.of("tool_repository_type", "custom")).toolSearchStrategy(Map.of(
                            "tool_search_strategy_type", "s"))
                    .postProcessor(Map.of("tool_post_processor_type",
                            "p"))
                    .loadVariablesFrom(new DotEnvVariableLoader("x")).manualCallTemplate(
                            TestCallTemplate.of("m", "test", null))
                    .build();

            UtcpClientConfig replaced = config.withVariables(Map.of("C", "3"));

            assertThat(config.variables()).containsOnlyKeys("A", "B");
            assertThat(replaced.variables()).containsOnlyKeys("C");
            assertThat(replaced.toolRepository()).isEqualTo(config.toolRepository());
            assertThat(replaced.manualCallTemplates()).isEqualTo(config.manualCallTemplates());
            assertThatThrownBy(() -> config.postProcessing().get(0).put("x", 1)).isInstanceOf(
                    UnsupportedOperationException.class);
        }
    }

    @Nested
    class Results {

        @Test
        void successAndFailureFactories() {
            CallTemplate template = TestCallTemplate.of("m", "test", null);
            UtcpManual manual = UtcpManual.of(List.of());

            assertThat(RegisterManualResult.success(template, manual)).satisfies(r -> {
                assertThat(r.success()).isTrue();
                assertThat(r.errors()).isEmpty();
                assertThat(r.manual()).isSameAs(manual);
            });
            assertThat(RegisterManualResult.failure(template, List.of("boom"))).satisfies(r -> {
                assertThat(r.success()).isFalse();
                assertThat(r.errors()).containsExactly("boom");
                assertThat(r.manual().tools()).isEmpty();
            });
        }
    }
}
