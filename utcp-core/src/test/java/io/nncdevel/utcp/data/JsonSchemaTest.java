package io.nncdevel.utcp.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class JsonSchemaTest {

    @Test
    void keepsKeywordsOutsideTheDataModel() {
        Map<String, Object> source = Map.of("type", "integer", "minimum", 1, "x-unit", "celsius", "$defs", Map.of(
                "a", Map.of("type", "string")));

        JsonSchema schema = JsonSchema.of(source);

        assertThat(schema.toMap()).isEqualTo(source);
        assertThat(schema.get("x-unit")).isEqualTo("celsius");
        assertThat(schema.get("minimum")).isEqualTo(1);
    }

    @Test
    void typedAccessorsReadTheNamedKeywords() {
        JsonSchema schema = JsonSchema.of(Map.of("$schema", "https://json-schema.org/draft/2020-12/schema", "$id",
                "urn:x", "title", "T", "description", "D", "type", "object", "required", List.of("city"), "format",
                "f", "pattern", "^a$", "properties", Map.of("city", Map.of("type", "string"), "tags", Map.of("type",
                        "array", "items", Map.of("type", "string")))));

        assertThat(schema.schema()).isEqualTo("https://json-schema.org/draft/2020-12/schema");
        assertThat(schema.id()).isEqualTo("urn:x");
        assertThat(schema.title()).isEqualTo("T");
        assertThat(schema.description()).isEqualTo("D");
        assertThat(schema.types()).containsExactly("object");
        assertThat(schema.required()).containsExactly("city");
        assertThat(schema.format()).isEqualTo("f");
        assertThat(schema.pattern()).isEqualTo("^a$");
        assertThat(schema.properties()).containsOnlyKeys("city", "tags");
        assertThat(schema.properties().get("tags").items().types()).containsExactly("string");
    }

    @Test
    void absentKeywordsHaveEmptyOrNullValues() {
        JsonSchema schema = JsonSchema.empty();

        assertThat(schema.toMap()).isEmpty();
        assertThat(schema.types()).isEmpty();
        assertThat(schema.properties()).isEmpty();
        assertThat(schema.required()).isEmpty();
        assertThat(schema.items()).isNull();
        assertThat(schema.enumValues()).isNull();
        assertThat(schema.title()).isNull();
    }

    @Test
    void typeListAndEnumAreSupported() {
        JsonSchema schema = JsonSchema.of(Map.of("type", List.of("string", "null"), "enum", List.of("a", "b"),
                "items", List.of(Map.of("type", "string"))));

        assertThat(schema.types()).containsExactly("string", "null");
        assertThat(schema.enumValues()).containsExactly("a", "b");
        assertThat(schema.items()).as("tuple form is not a single schema").isNull();
    }

    @Test
    void nonObjectPropertyValuesBecomeEmptySchemas() {
        JsonSchema schema = JsonSchema.of(Map.of("properties", Map.of("anything", true)));

        assertThat(schema.properties().get("anything")).isEqualTo(JsonSchema.empty());
    }

    @Test
    void emptyObjectPropertyValueIsTheEmptySchema() {
        JsonSchema schema = JsonSchema.of(Map.of("properties", Map.of("anything", Map.of())));

        assertThat(schema.properties().get("anything")).isSameAs(JsonSchema.empty());
    }

    @Test
    void isADeepImmutableCopy() {
        List<Object> required = new ArrayList<>(List.of("a"));
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("required", required);

        JsonSchema schema = JsonSchema.of(source);
        required.add("b");
        source.put("type", "object");

        assertThat(schema.required()).containsExactly("a");
        assertThat(schema.types()).isEmpty();
        assertThatThrownBy(() -> schema.toMap().put("x", 1)).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> ((List<?>) schema.toMap().get("required")).clear()).isInstanceOf(
                UnsupportedOperationException.class);
    }

    @Test
    void keepsNullValues() {
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("default", null);

        assertThat(JsonSchema.of(source).toMap()).containsEntry("default", null);
    }

    @Test
    void equalityFollowsTheKeywords() {
        JsonSchema a = JsonSchema.of(Map.of("type", "string"));
        JsonSchema b = JsonSchema.of(Map.of("type", "string"));

        assertThat(a).isEqualTo(b).hasSameHashCodeAs(b).isNotEqualTo(JsonSchema.empty()).isNotEqualTo(Map.of("type",
                "string"));
        assertThat(a.toString()).contains("type=string");
        assertThat(JsonSchema.of(Map.of())).isSameAs(JsonSchema.empty());
    }
}
