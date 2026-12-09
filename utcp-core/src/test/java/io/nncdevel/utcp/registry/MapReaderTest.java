package io.nncdevel.utcp.registry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.data.JsonSchema;
import io.nncdevel.utcp.exception.UtcpSerializerValidationException;
import io.nncdevel.utcp.impl.CorePlugin;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MapReaderTest {

    private final UtcpRegistry registry = UtcpRegistry.of(new CorePlugin());

    private MapReader reader(Map<String, ?> map) {
        return MapReader.of(map, registry, "root");
    }

    @Test
    void exposesRawMapRegistryAndPath() {
        Map<String, Object> map = Map.of("a", 1);
        MapReader reader = MapReader.of(map, registry);

        assertThat(reader.raw()).isSameAs(map);
        assertThat(reader.registry()).isSameAs(registry);
        assertThat(reader.path()).isEmpty();
        assertThat(reader.error("a", "is bad")).hasMessage("a is bad");
    }

    @Test
    void stringsAreValidated() {
        MapReader reader = reader(Map.of("s", "v", "n", 1));

        assertThat(reader.requireString("s")).isEqualTo("v");
        assertThat(reader.optString("missing")).isNull();
        assertThat(reader.optString("missing", "d")).isEqualTo("d");
        assertThat(reader.optString("s", "d")).isEqualTo("v");
        assertThatThrownBy(() -> reader.requireString("missing")).isInstanceOf(
                UtcpSerializerValidationException.class).hasMessage("root.missing is required");
        assertThatThrownBy(() -> reader.optString("n")).hasMessage("root.n must be a string");
    }

    @Test
    void nullValueCountsAsAbsent() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("s", null);
        MapReader reader = reader(map);

        assertThat(reader.has("s")).isFalse();
        assertThat(reader.opt("s")).isNull();
        assertThat(reader.optString("s", "d")).isEqualTo("d");
    }

    @Test
    void enumsAreCaseInsensitiveAndRestricted() {
        MapReader reader = reader(Map.of("loc", "QUERY", "bad", "body"));

        assertThat(reader.optEnum("loc", "header", "header", "query")).isEqualTo("query");
        assertThat(reader.optEnum("missing", "header", "header", "query")).isEqualTo("header");
        assertThatThrownBy(() -> reader.optEnum("bad", "header", "header", "query")).hasMessage(
                "root.bad must be one of header, query but was 'body'");
    }

    @Test
    void integersAcceptWholeNumbersOnly() {
        MapReader reader = reader(Map.of("i", 3, "d", 4.0, "f", 1.5, "s", "1"));

        assertThat(reader.optInt("i")).isEqualTo(3);
        assertThat(reader.optInt("d")).isEqualTo(4);
        assertThat(reader.optInt("missing")).isNull();
        assertThat(reader.optInt("missing", 7)).isEqualTo(7);
        assertThat(reader.optInt("i", 7)).isEqualTo(3);
        assertThatThrownBy(() -> reader.optInt("f")).hasMessage("root.f must be an integer");
        assertThatThrownBy(() -> reader.optInt("s")).hasMessage("root.s must be an integer");
    }

    @Test
    void integersOutsideTheIntRangeAreRejected() {
        MapReader reader = reader(Map.of("big", 3_000_000_000L));

        assertThatThrownBy(() -> reader.optInt("big")).hasMessage("root.big must be an integer");
    }

    @Test
    void doublesAndBooleansAreValidated() {
        MapReader reader = reader(Map.of("d", 2, "b", true, "s", "x"));

        assertThat(reader.optDouble("d", 0)).isEqualTo(2.0);
        assertThat(reader.optDouble("missing", 1.5)).isEqualTo(1.5);
        assertThat(reader.optBoolean("b", false)).isTrue();
        assertThat(reader.optBoolean("missing", true)).isTrue();
        assertThatThrownBy(() -> reader.optDouble("s", 0)).hasMessage("root.s must be a number");
        assertThatThrownBy(() -> reader.optBoolean("s", false)).hasMessage("root.s must be a boolean");
    }

    @Test
    void stringListsAreValidatedPerElement() {
        MapReader reader = reader(Map.of("l", List.of("a", "b"), "bad", List.of("a", 2), "s", "x"));

        assertThat(reader.optStringList("l")).containsExactly("a", "b");
        assertThat(reader.optStringList("missing")).isNull();
        assertThat(reader.stringList("missing")).isEmpty();
        assertThatThrownBy(() -> reader.optStringList("bad")).hasMessage("root.bad[1] must be a string");
        assertThatThrownBy(() -> reader.optList("s")).hasMessage("root.s must be an array");
    }

    @Test
    void stringMapsConvertScalarsToStrings() {
        MapReader reader = reader(Map.of("m", Map.of("port", 8080, "debug", true, "name", "n"), "bad", Map.of("x",
                List.of())));

        assertThat(reader.optStringMap("m")).containsEntry("port", "8080").containsEntry("debug", "true")
                .containsEntry("name", "n");
        assertThat(reader.optStringMap("missing")).isNull();
        assertThatThrownBy(() -> reader.optStringMap("bad")).hasMessage("root.bad.x must be a string");
    }

    @Test
    void objectsAndObjectListsCarryTheirPath() {
        MapReader reader = reader(Map.of("o", Map.of("k", "v"), "list", List.of(Map.of("a", 1), "x"), "s", "x"));

        assertThat(reader.requireObject("o").path()).isEqualTo("root.o");
        assertThat(reader.objectList("missing")).isEmpty();
        assertThatThrownBy(() -> reader.objectList("list")).hasMessage("root.list[1] must be an object");
        assertThatThrownBy(() -> reader.requireObject("missing")).hasMessage("root.missing is required");
        assertThatThrownBy(() -> reader.optMap("s")).hasMessage("root.s must be an object");
        assertThat(reader(Map.of("list", List.of(Map.of("a", 1)))).objectList("list")).singleElement()
                .extracting(MapReader::path).isEqualTo("root.list[0]");
    }

    @Test
    void jsonSchemaDefaultsToEmpty() {
        MapReader reader = reader(Map.of("inputs", Map.of("type", "object")));

        assertThat(reader.jsonSchema("inputs").types()).containsExactly("object");
        assertThat(reader.jsonSchema("outputs")).isSameAs(JsonSchema.empty());
    }

    @Test
    void nestedAuthErrorsCarryTheFullPath() {
        MapReader reader = reader(Map.of("auth", Map.of("auth_type", "api_key")));

        assertThat(reader(Map.of()).callTemplateAuth()).isNull();
        assertThatThrownBy(reader::callTemplateAuth).hasMessage("root.auth.api_key is required");
    }

    @Test
    void requiredCallTemplateIsReported() {
        assertThatThrownBy(() -> reader(Map.of()).requireCallTemplate("tool_call_template")).hasMessage(
                "root.tool_call_template is required");
    }

    @Test
    void callTemplateNameDefaultsToRandomHex() {
        String generated = reader(Map.of()).callTemplateName();

        assertThat(generated).matches("[0-9a-f]{32}");
        assertThat(reader(Map.of("name", "")).callTemplateName()).matches("[0-9a-f]{32}").isNotEqualTo(generated);
        assertThat(reader(Map.of("name", "n")).callTemplateName()).isEqualTo("n");
    }

    @Test
    void allowedProtocolsAreReadAsStringList() {
        assertThat(reader(Map.of("allowed_communication_protocols", Arrays.asList("http", "cli")))
                .allowedCommunicationProtocols()).containsExactly("http", "cli");
        assertThat(reader(Map.of()).allowedCommunicationProtocols()).isNull();
    }
}
