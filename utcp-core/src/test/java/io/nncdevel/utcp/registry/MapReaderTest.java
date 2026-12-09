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
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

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
    void requireStringReturnsAPresentString() {
        assertThat(reader(Map.of("s", "v")).requireString("s")).isEqualTo("v");
    }

    @Test
    void requireStringOfAMissingKeyFailsWithItsPath() {
        assertThatThrownBy(() -> reader(Map.of()).requireString("missing")).isInstanceOf(
                UtcpSerializerValidationException.class).hasMessage("root.missing is required");
    }

    @Test
    void optStringOfAMissingKeyIsNull() {
        assertThat(reader(Map.of()).optString("missing")).isNull();
    }

    @Test
    void optStringWithDefaultReturnsTheDefaultForAMissingKey() {
        assertThat(reader(Map.of()).optString("missing", "d")).isEqualTo("d");
    }

    @Test
    void optStringWithDefaultReturnsAPresentString() {
        assertThat(reader(Map.of("s", "v")).optString("s", "d")).isEqualTo("v");
    }

    @Test
    void optStringOfANumberFails() {
        assertThatThrownBy(() -> reader(Map.of("n", 1)).optString("n")).hasMessage("root.n must be a string");
    }

    @Test
    void hasIsTrueForAPresentValue() {
        assertThat(reader(Map.of("s", "x")).has("s")).isTrue();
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
    void optEnumMatchesAllowedValuesIgnoringCase() {
        assertThat(reader(Map.of("loc", "QUERY")).optEnum("loc", "header", "header", "query")).isEqualTo("query");
    }

    @Test
    void optEnumOfAMissingKeyReturnsTheDefault() {
        assertThat(reader(Map.of()).optEnum("missing", "header", "header", "query")).isEqualTo("header");
    }

    @Test
    void optEnumOfAValueOutsideTheAllowedOnesFailsListingThem() {
        assertThatThrownBy(() -> reader(Map.of("bad", "body")).optEnum("bad", "header", "header", "query"))
                .hasMessage("root.bad must be one of header, query but was 'body'");
    }

    @ParameterizedTest
    @MethodSource("wholeNumbers")
    void optIntAcceptsWholeNumbers(Object value, int expected) {
        assertThat(reader(Map.of("i", value)).optInt("i")).isEqualTo(expected);
    }

    static Stream<Arguments> wholeNumbers() {
        return Stream.of(Arguments.of(3, 3), Arguments.of(4.0, 4), Arguments.of((long) Integer.MIN_VALUE,
                Integer.MIN_VALUE), Arguments.of((long) Integer.MAX_VALUE, Integer.MAX_VALUE));
    }

    @ParameterizedTest
    @MethodSource("nonIntegers")
    void optIntRejectsValuesThatAreNotIntegersInTheIntRange(Object value) {
        assertThatThrownBy(() -> reader(Map.of("v", value)).optInt("v")).hasMessage("root.v must be an integer");
    }

    static Stream<Object> nonIntegers() {
        return Stream.of(1.5, "1", 3_000_000_000L, Integer.MIN_VALUE - 1L, Integer.MAX_VALUE + 1L);
    }

    @Test
    void optIntOfAMissingKeyIsNull() {
        assertThat(reader(Map.of()).optInt("missing")).isNull();
    }

    @Test
    void optIntWithDefaultReturnsTheDefaultForAMissingKey() {
        assertThat(reader(Map.of()).optInt("missing", 7)).isEqualTo(7);
    }

    @Test
    void optIntWithDefaultReturnsAPresentInteger() {
        assertThat(reader(Map.of("i", 3)).optInt("i", 7)).isEqualTo(3);
    }

    @Test
    void optDoubleConvertsAnInteger() {
        assertThat(reader(Map.of("d", 2)).optDouble("d", 0)).isEqualTo(2.0);
    }

    @Test
    void optDoubleOfAMissingKeyReturnsTheDefault() {
        assertThat(reader(Map.of()).optDouble("missing", 1.5)).isEqualTo(1.5);
    }

    @Test
    void optDoubleOfAStringFails() {
        assertThatThrownBy(() -> reader(Map.of("s", "x")).optDouble("s", 0)).hasMessage("root.s must be a number");
    }

    @Test
    void optBooleanReturnsAPresentBoolean() {
        assertThat(reader(Map.of("b", true)).optBoolean("b", false)).isTrue();
    }

    @Test
    void optBooleanOfAMissingKeyReturnsTheDefault() {
        assertThat(reader(Map.of()).optBoolean("missing", true)).isTrue();
    }

    @Test
    void optBooleanOfAStringFails() {
        assertThatThrownBy(() -> reader(Map.of("s", "x")).optBoolean("s", false)).hasMessage(
                "root.s must be a boolean");
    }

    @Test
    void optStringListReturnsTheStrings() {
        assertThat(reader(Map.of("l", List.of("a", "b"))).optStringList("l")).containsExactly("a", "b");
    }

    @Test
    void optStringListOfAMissingKeyIsNull() {
        assertThat(reader(Map.of()).optStringList("missing")).isNull();
    }

    @Test
    void stringListOfAMissingKeyIsEmpty() {
        assertThat(reader(Map.of()).stringList("missing")).isEmpty();
    }

    @Test
    void optStringListWithANonStringElementFailsWithTheElementPath() {
        assertThatThrownBy(() -> reader(Map.of("bad", List.of("a", 2))).optStringList("bad")).hasMessage(
                "root.bad[1] must be a string");
    }

    @Test
    void optListOfAStringFails() {
        assertThatThrownBy(() -> reader(Map.of("s", "x")).optList("s")).hasMessage("root.s must be an array");
    }

    @Test
    void optStringMapConvertsScalarValuesToStrings() {
        MapReader reader = reader(Map.of("m", Map.of("port", 8080, "debug", true, "name", "n")));

        assertThat(reader.optStringMap("m")).isEqualTo(Map.of("port", "8080", "debug", "true", "name", "n"));
    }

    @Test
    void optStringMapOfAMissingKeyIsNull() {
        assertThat(reader(Map.of()).optStringMap("missing")).isNull();
    }

    @Test
    void optStringMapWithAStructuredValueFailsWithTheEntryPath() {
        assertThatThrownBy(() -> reader(Map.of("bad", Map.of("x", List.of()))).optStringMap("bad")).hasMessage(
                "root.bad.x must be a string");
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
