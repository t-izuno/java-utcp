package io.nncdevel.utcp.data;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * A JSON Schema describing tool inputs or outputs.
 *
 * <p>
 * The schema keeps every keyword of the source document, including keywords that the UTCP data model does not name, so
 * that a schema survives a read and write unchanged. Typed accessors cover the keywords listed in the UTCP
 * specification.
 */
public final class JsonSchema {

    private static final JsonSchema EMPTY = new JsonSchema(Map.of());

    private final Map<String, Object> values;

    private JsonSchema(Map<String, Object> values) {
        this.values = values;
    }

    /**
     * Returns a schema without keywords.
     *
     * @return the empty schema
     */
    public static JsonSchema empty() {
        return EMPTY;
    }

    /**
     * Creates a schema from its JSON object representation.
     *
     * @param values the JSON object; nested schemas are plain maps
     * @return the schema
     */
    public static JsonSchema of(Map<String, ?> values) {
        Objects.requireNonNull(values, "values");
        if (values.isEmpty()) {
            return EMPTY;
        }
        return new JsonSchema(UnmodifiableDeepCopies.deepCopyMap(values));
    }

    /**
     * Returns the JSON object representation, including keywords outside the UTCP data model.
     *
     * @return an unmodifiable map
     */
    public Map<String, Object> toMap() {
        return values;
    }

    /**
     * Returns the value of a keyword.
     *
     * @param keyword the keyword, such as {@code minimum}
     * @return the raw value, or {@code null}
     */
    public @Nullable Object get(String keyword) {
        return values.get(keyword);
    }

    /**
     * Returns {@code $schema}.
     *
     * @return the value, or {@code null}
     */
    public @Nullable String schema() {
        return string("$schema");
    }

    /**
     * Returns {@code $id}.
     *
     * @return the value, or {@code null}
     */
    public @Nullable String id() {
        return string("$id");
    }

    /**
     * Returns {@code title}.
     *
     * @return the value, or {@code null}
     */
    public @Nullable String title() {
        return string("title");
    }

    /**
     * Returns {@code description}.
     *
     * @return the value, or {@code null}
     */
    public @Nullable String description() {
        return string("description");
    }

    /**
     * Returns {@code type} as a list. A single type is returned as a one-element list.
     *
     * @return the types; empty when the keyword is absent
     */
    public List<String> types() {
        Object type = values.get("type");
        if (type instanceof String s) {
            return List.of(s);
        }
        if (type instanceof List<?> list) {
            List<String> result = new ArrayList<>();
            list.forEach(t -> result.add(String.valueOf(t)));
            return Collections.unmodifiableList(result);
        }
        return List.of();
    }

    /**
     * Returns {@code properties}.
     *
     * @return the property schemas in document order; empty when absent
     */
    public Map<String, JsonSchema> properties() {
        Object properties = values.get("properties");
        if (!(properties instanceof Map<?, ?> map)) {
            return Map.of();
        }
        Map<String, JsonSchema> result = new LinkedHashMap<>();
        map.forEach((k, v) -> result.put(String.valueOf(k), toSchema(v)));
        return Collections.unmodifiableMap(result);
    }

    /**
     * Returns {@code items} when it is a single schema.
     *
     * @return the item schema, or {@code null} when absent or a list of schemas
     */
    public @Nullable JsonSchema items() {
        Object items = values.get("items");
        if (items instanceof Map<?, ?>) {
            return toSchema(items);
        }
        return null;
    }

    /**
     * Returns {@code required}.
     *
     * @return the required property names; empty when absent
     */
    public List<String> required() {
        return stringList("required");
    }

    /**
     * Returns {@code enum}.
     *
     * @return the allowed values, or {@code null}
     */
    public @Nullable List<Object> enumValues() {
        Object value = values.get("enum");
        if (value instanceof List<?> list) {
            return UnmodifiableDeepCopies.deepCopyList(list);
        }
        return null;
    }

    /**
     * Returns {@code format}.
     *
     * @return the value, or {@code null}
     */
    public @Nullable String format() {
        return string("format");
    }

    /**
     * Returns {@code pattern}.
     *
     * @return the value, or {@code null}
     */
    public @Nullable String pattern() {
        return string("pattern");
    }

    private @Nullable String string(String keyword) {
        return Optional.ofNullable(values.get(keyword)).map(String::valueOf).orElse(null);
    }

    private List<String> stringList(String keyword) {
        Object value = values.get(keyword);
        if (!(value instanceof List<?> list)) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        list.forEach(v -> result.add(String.valueOf(v)));
        return Collections.unmodifiableList(result);
    }

    private static JsonSchema toSchema(@Nullable Object value) {
        if (value instanceof Map<?, ?> map && !map.isEmpty()) {
            return new JsonSchema(UnmodifiableDeepCopies.deepCopyMap(map));
        }
        return EMPTY;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof JsonSchema schema && values.equals(schema.values);
    }

    @Override
    public int hashCode() {
        return values.hashCode();
    }

    @Override
    public String toString() {
        return "JsonSchema" + values;
    }
}
