package io.nncdevel.utcp.http;

import static io.nncdevel.utcp.http.TestResources.jsonObject;
import static io.nncdevel.utcp.http.TestResources.object;
import static io.nncdevel.utcp.http.TestResources.objects;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.data.JsonSchema;
import io.nncdevel.utcp.data.UtcpManual;
import io.nncdevel.utcp.data.UtcpVersion;
import io.nncdevel.utcp.exception.UtcpSerializerValidationException;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Reads the JSON examples of the specification repository and the Python SDK, writes them back, and reads them again;
 * then compares the written manuals with what the Python SDK (utcp 1.2.0, utcp-http 1.1.15) writes for the same input.
 * Origins, licenses and the generation of the Python results are recorded in {@code interop/README.md}.
 */
class JsonExampleInteropTest {

    private static final UtcpRegistry REGISTRY = TestSupport.registry();

    private static Map<String, Object> source(String name) {
        return jsonObject(REGISTRY.jsonCodec(), "interop/source/" + name);
    }

    private static Map<String, Object> pythonResult(String name) {
        return jsonObject(REGISTRY.jsonCodec(), "interop/expected/" + name);
    }

    /**
     * Applies the manual migration of the specification ({@code docs/migration-v0.1-to-v1.0.md}, step 4) with the same
     * renames as {@code generate_expected.py}: {@code version} becomes {@code manual_version}, each
     * {@code tool_provider} becomes {@code tool_call_template}, and its {@code provider_type} becomes
     * {@code call_template_type}.
     */
    private static Map<String, Object> migrated(Map<String, Object> legacy) {
        Map<String, Object> manual = new LinkedHashMap<>(legacy);
        manual.put("manual_version", manual.remove("version"));
        manual.put("tools", objects(legacy.get("tools")).stream().map(tool -> {
            Map<String, Object> copy = new LinkedHashMap<>(tool);
            Map<String, Object> template = object(copy.remove("tool_provider"));
            template.put("call_template_type", template.remove("provider_type"));
            copy.put("tool_call_template", template);
            return copy;
        }).toList());
        return manual;
    }

    /** The current-format manuals, keyed by the name of their Python result file. */
    static Stream<Arguments> currentFormatManuals() {
        return Stream.of(Arguments.of("newsapi_manual.migrated.json", migrated(source("newsapi_manual.json"))),
                Arguments.of("for_tool_providers_manual.json", source("for_tool_providers_manual.json")));
    }

    /** The manual as written by Java, without the fields whose difference is asserted by a test of its own. */
    private static Map<String, Object> withoutDocumentedDifferences(Map<String, Object> manual) {
        Map<String, Object> copy = new LinkedHashMap<>(manual);
        copy.remove("utcp_version");
        copy.put("tools", objects(manual.get("tools")).stream().map(tool -> {
            Map<String, Object> toolCopy = new LinkedHashMap<>(tool);
            Map<String, Object> template = object(toolCopy.get("tool_call_template"));
            template.remove("name");
            template.remove("body_field");
            toolCopy.put("tool_call_template", template);
            return toolCopy;
        }).toList());
        return copy;
    }

    private static Map<String, Object> firstCallTemplate(Map<String, Object> manual) {
        return object(objects(manual.get("tools")).get(0).get("tool_call_template"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"sample_tools.json", "newsapi_manual.json"})
    void exampleWithoutToolCallTemplateIsRejectedLikeThePythonSdk(String name) {
        // Both files use the format before UTCP 1.0, which the migration guide says is no longer recognized:
        // newsapi_manual.json names the call template tool_provider, and sample_tools.json has none.
        assertThatThrownBy(() -> REGISTRY.manualFromMap(source(name))).isInstanceOf(
                UtcpSerializerValidationException.class).hasMessageContaining("tools[0]").hasMessageContaining(
                        "tool_call_template");
        assertThat(pythonResult("accepted_as_is.json")).containsEntry(name, false);
    }

    @Test
    void currentFormatExampleIsAcceptedLikeThePythonSdk() {
        UtcpManual manual = REGISTRY.manualFromMap(source("for_tool_providers_manual.json"));

        assertThat(manual.tools()).extracting(t -> t.name()).containsExactly("get_user");
        assertThat(pythonResult("accepted_as_is.json")).containsEntry("for_tool_providers_manual.json", true);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2})
    void toolSchemasOfThePythonSampleSurviveARoundTrip(int toolIndex) {
        Map<String, Object> tool = objects(source("sample_tools.json").get("tools")).get(toolIndex);

        assertThat(JsonSchema.of(object(tool.get("inputs"))).toMap()).isEqualTo(tool.get("inputs"));
        assertThat(JsonSchema.of(object(tool.get("outputs"))).toMap()).isEqualTo(tool.get("outputs"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("currentFormatManuals")
    void manualReadWrittenAndReadAgainIsEqual(String name, Map<String, Object> source) {
        UtcpManual read = REGISTRY.manualFromMap(source);

        UtcpManual reread = REGISTRY.manualFromMap(REGISTRY.manualToMap(read));

        assertThat(reread).isEqualTo(read);
        assertThat(REGISTRY.manualToMap(reread)).isEqualTo(REGISTRY.manualToMap(read));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("currentFormatManuals")
    void writtenManualMatchesThePythonSdkOutsideTheDocumentedDifferences(String name, Map<String, Object> source) {
        Map<String, Object> written = REGISTRY.manualToMap(REGISTRY.manualFromMap(source));

        assertThat(withoutDocumentedDifferences(written)).isEqualTo(withoutDocumentedDifferences(pythonResult(name)));
    }

    @Test
    void missingUtcpVersionDefaultsToTheSupportedSpecVersionWhereasThePythonSdkWritesItsPackageVersion() {
        // docs/design.md: the default of utcp_version is the specification version this library supports.
        Map<String, Object> written = REGISTRY.manualToMap(REGISTRY.manualFromMap(migrated(source(
                "newsapi_manual.json"))));

        assertThat(written).containsEntry("utcp_version", UtcpVersion.SPEC_VERSION);
        assertThat(pythonResult("newsapi_manual.migrated.json")).containsEntry("utcp_version", "1.2.0");
    }

    @Test
    void declaredUtcpVersionIsKeptLikeThePythonSdk() {
        Map<String, Object> written = REGISTRY.manualToMap(REGISTRY.manualFromMap(source(
                "for_tool_providers_manual.json")));

        assertThat(written).containsEntry("utcp_version", "1.0.1");
        assertThat(pythonResult("for_tool_providers_manual.json")).containsEntry("utcp_version", "1.0.1");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("currentFormatManuals")
    void missingBodyFieldStaysNullWhereasThePythonSdkDefaultsToBody(String name, Map<String, Object> source) {
        // docs/design.md: body_field defaults to null so that a query parameter named body is not sent as the body.
        Map<String, Object> written = REGISTRY.manualToMap(REGISTRY.manualFromMap(source));

        assertThat(firstCallTemplate(written)).doesNotContainKey("body_field");
        assertThat(firstCallTemplate(pythonResult(name))).containsEntry("body_field", "body");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("currentFormatManuals")
    void missingCallTemplateNameIsGeneratedLikeThePythonSdk(String name, Map<String, Object> source) {
        Map<String, Object> written = REGISTRY.manualToMap(REGISTRY.manualFromMap(source));

        assertThat((String) firstCallTemplate(written).get("name")).matches("[0-9a-f]{32}");
        assertThat(firstCallTemplate(pythonResult(name))).containsEntry("name", "<generated>");
    }

    @Test
    void legacyApiKeyAuthIsReadWithTheDefaultHeaderLocationLikeThePythonSdk() {
        Map<String, Object> written = REGISTRY.manualToMap(REGISTRY.manualFromMap(migrated(source(
                "newsapi_manual.json"))));

        assertThat(firstCallTemplate(written).get("auth")).isEqualTo(Map.of("auth_type", "api_key", "api_key",
                "$NEWS_API_KEY", "var_name", "X-Api-Key", "location", "header"));
        assertThat(firstCallTemplate(pythonResult("newsapi_manual.migrated.json")).get("auth")).isEqualTo(
                firstCallTemplate(written).get("auth"));
    }
}
