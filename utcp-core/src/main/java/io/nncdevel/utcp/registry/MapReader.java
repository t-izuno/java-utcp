package io.nncdevel.utcp.registry;

import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.JsonSchema;
import io.nncdevel.utcp.data.auth.Auth;
import io.nncdevel.utcp.exception.UtcpSerializerValidationException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Typed, validating access to a JSON object. Errors name the location of the invalid field, such as
 * {@code manual_call_templates[0].auth.api_key}.
 */
public final class MapReader {

    private final Map<String, ?> map;
    private final UtcpRegistry registry;
    private final String path;

    private MapReader(Map<String, ?> map, UtcpRegistry registry, String path) {
        this.map = map;
        this.registry = registry;
        this.path = path;
    }

    /**
     * Creates a reader for a top-level object.
     *
     * @param map the JSON object
     * @param registry the registry used for nested polymorphic values
     * @return the reader
     */
    public static MapReader of(Map<String, ?> map, UtcpRegistry registry) {
        return of(map, registry, "");
    }

    /**
     * Creates a reader for a nested object.
     *
     * @param map the JSON object
     * @param registry the registry used for nested polymorphic values
     * @param path the location of the object, used in error messages
     * @return the reader
     */
    public static MapReader of(Map<String, ?> map, UtcpRegistry registry, String path) {
        return new MapReader(Objects.requireNonNull(map, "map"), Objects.requireNonNull(registry, "registry"),
                Objects.requireNonNull(path, "path"));
    }

    /**
     * Returns the underlying JSON object.
     *
     * @return the map
     */
    public Map<String, ?> raw() {
        return map;
    }

    /**
     * Returns the registry.
     *
     * @return the registry
     */
    public UtcpRegistry registry() {
        return registry;
    }

    /**
     * Returns the location of this object.
     *
     * @return the path, empty for the top-level object
     */
    public String path() {
        return path;
    }

    /**
     * Returns whether a key is present with a non-null value.
     *
     * @param key the key
     * @return {@code true} when present
     */
    public boolean has(String key) {
        return map.get(key) != null;
    }

    /**
     * Returns a raw value.
     *
     * @param key the key
     * @return the value, or {@code null}
     */
    public @Nullable Object opt(String key) {
        return map.get(key);
    }

    /**
     * Returns a required string.
     *
     * @param key the key
     * @return the value
     */
    public String requireString(String key) {
        String value = optString(key);
        if (value == null) {
            throw error(key, "is required");
        }
        return value;
    }

    /**
     * Returns an optional string.
     *
     * @param key the key
     * @return the value, or {@code null}
     */
    public @Nullable String optString(String key) {
        Object value = map.get(key);
        if (value == null) {
            return null;
        }
        if (value instanceof String s) {
            return s;
        }
        throw error(key, "must be a string");
    }

    /**
     * Returns an optional string with a default.
     *
     * @param key the key
     * @param defaultValue returned when absent
     * @return the value
     */
    public String optString(String key, String defaultValue) {
        return Objects.requireNonNullElse(optString(key), defaultValue);
    }

    /**
     * Returns an optional string restricted to a set of values, compared case-insensitively.
     *
     * @param key the key
     * @param defaultValue returned when absent
     * @param allowed the allowed values in lower case
     * @return the value in lower case
     */
    public String optEnum(String key, String defaultValue, String... allowed) {
        String value = optString(key, defaultValue).toLowerCase(Locale.ROOT);
        for (String a : allowed) {
            if (a.equals(value)) {
                return value;
            }
        }
        throw error(key, "must be one of " + String.join(", ", allowed) + " but was '" + value + "'");
    }

    /**
     * Returns an optional integer.
     *
     * @param key the key
     * @return the value, or {@code null}
     */
    public @Nullable Integer optInt(String key) {
        Object value = map.get(key);
        if (value == null) {
            return null;
        }
        if (value instanceof Number n) {
            double d = n.doubleValue();
            if (d == Math.rint(d) && d >= Integer.MIN_VALUE && d <= Integer.MAX_VALUE) {
                return n.intValue();
            }
        }
        throw error(key, "must be an integer");
    }

    /**
     * Returns an optional integer with a default.
     *
     * @param key the key
     * @param defaultValue returned when absent
     * @return the value
     */
    public int optInt(String key, int defaultValue) {
        return Objects.requireNonNullElse(optInt(key), defaultValue);
    }

    /**
     * Returns an optional number with a default.
     *
     * @param key the key
     * @param defaultValue returned when absent
     * @return the value
     */
    public double optDouble(String key, double defaultValue) {
        Object value = map.get(key);
        if (value == null) {
            return defaultValue;
        }
        if (value instanceof Number n) {
            return n.doubleValue();
        }
        throw error(key, "must be a number");
    }

    /**
     * Returns an optional boolean with a default.
     *
     * @param key the key
     * @param defaultValue returned when absent
     * @return the value
     */
    public boolean optBoolean(String key, boolean defaultValue) {
        Object value = map.get(key);
        if (value == null) {
            return defaultValue;
        }
        if (value instanceof Boolean b) {
            return b;
        }
        throw error(key, "must be a boolean");
    }

    /**
     * Returns an optional list of strings.
     *
     * @param key the key
     * @return an unmodifiable list, or {@code null}
     */
    public @Nullable List<String> optStringList(String key) {
        List<?> list = optList(key);
        if (list == null) {
            return null;
        }
        List<String> result = new ArrayList<>(list.size());
        for (int i = 0; i < list.size(); i++) {
            if (!(list.get(i) instanceof String s)) {
                throw error(key + "[" + i + "]", "must be a string");
            }
            result.add(s);
        }
        return Collections.unmodifiableList(result);
    }

    /**
     * Returns an optional list of strings, empty when absent.
     *
     * @param key the key
     * @return an unmodifiable list
     */
    public List<String> stringList(String key) {
        return Objects.requireNonNullElse(optStringList(key), List.of());
    }

    /**
     * Returns an optional object whose values are strings. Numbers and booleans are converted to strings.
     *
     * @param key the key
     * @return an unmodifiable map, or {@code null}
     */
    public @Nullable Map<String, String> optStringMap(String key) {
        Map<String, ?> raw = optMap(key);
        if (raw == null) {
            return null;
        }
        Map<String, String> result = new LinkedHashMap<>();
        raw.forEach((k, v) -> {
            if (v instanceof String || v instanceof Number || v instanceof Boolean) {
                result.put(k, String.valueOf(v));
            } else {
                throw error(key + "." + k, "must be a string");
            }
        });
        return Collections.unmodifiableMap(result);
    }

    /**
     * Returns an optional object.
     *
     * @param key the key
     * @return the object, or {@code null}
     */
    public @Nullable Map<String, Object> optMap(String key) {
        Object value = map.get(key);
        if (value == null) {
            return null;
        }
        if (value instanceof Map<?, ?> m) {
            return stringKeyed(m);
        }
        throw error(key, "must be an object");
    }

    /**
     * Returns an optional array.
     *
     * @param key the key
     * @return the list, or {@code null}
     */
    public @Nullable List<?> optList(String key) {
        Object value = map.get(key);
        if (value == null) {
            return null;
        }
        if (value instanceof List<?> l) {
            return l;
        }
        throw error(key, "must be an array");
    }

    /**
     * Returns a reader for a required nested object.
     *
     * @param key the key
     * @return the reader
     */
    public MapReader requireObject(String key) {
        Map<String, Object> value = optMap(key);
        if (value == null) {
            throw error(key, "is required");
        }
        return of(value, registry, childPath(key));
    }

    /**
     * Returns readers for an optional array of objects.
     *
     * @param key the key
     * @return the readers, empty when absent
     */
    public List<MapReader> objectList(String key) {
        List<?> list = optList(key);
        if (list == null) {
            return List.of();
        }
        List<MapReader> result = new ArrayList<>(list.size());
        for (int i = 0; i < list.size(); i++) {
            String itemPath = childPath(key) + "[" + i + "]";
            if (!(list.get(i) instanceof Map<?, ?> m)) {
                throw new UtcpSerializerValidationException(itemPath + " must be an object");
            }
            result.add(of(stringKeyed(m), registry, itemPath));
        }
        return result;
    }

    /**
     * Returns an optional JSON Schema.
     *
     * @param key the key
     * @return the schema, or the empty schema when absent
     */
    public JsonSchema jsonSchema(String key) {
        Map<String, Object> value = optMap(key);
        if (value == null) {
            return JsonSchema.empty();
        }
        return JsonSchema.of(value);
    }

    /**
     * Returns an optional authentication object, converted through the registry.
     *
     * @param key the key
     * @return the authentication, or {@code null}
     */
    public @Nullable Auth optAuth(String key) {
        Map<String, Object> value = optMap(key);
        if (value == null) {
            return null;
        }
        return registry.authFromMap(value, childPath(key));
    }

    /**
     * Returns a required call template, converted through the registry.
     *
     * @param key the key
     * @return the call template
     */
    public CallTemplate requireCallTemplate(String key) {
        Map<String, Object> value = optMap(key);
        if (value == null) {
            throw error(key, "is required");
        }
        return registry.callTemplateFromMap(value, childPath(key));
    }

    /**
     * Returns the {@code name} of a call template, or a random UUID hex string when absent.
     *
     * @return the name
     */
    public String callTemplateName() {
        String name = optString("name");
        if (name == null || name.isEmpty()) {
            return UUID.randomUUID().toString().replace("-", "");
        }
        return name;
    }

    /**
     * Returns the {@code auth} of a call template.
     *
     * @return the authentication, or {@code null}
     */
    public @Nullable Auth callTemplateAuth() {
        return optAuth("auth");
    }

    /**
     * Returns the {@code allowed_communication_protocols} of a call template.
     *
     * @return the protocol types, or {@code null}
     */
    public @Nullable List<String> allowedCommunicationProtocols() {
        return optStringList("allowed_communication_protocols");
    }

    /**
     * Creates a validation error for a field of this object.
     *
     * @param key the field
     * @param problem what is wrong, such as {@code "is required"}
     * @return the exception to throw
     */
    public UtcpSerializerValidationException error(String key, String problem) {
        return new UtcpSerializerValidationException(childPath(key) + " " + problem);
    }

    /**
     * Copies an object with its keys converted to strings. A cast would be unchecked, and YAML mappings may have number
     * or boolean keys that JSON objects cannot have.
     */
    private static Map<String, Object> stringKeyed(Map<?, ?> source) {
        Map<String, Object> copy = new LinkedHashMap<>();
        source.forEach((k, v) -> copy.put(String.valueOf(k), v));
        return copy;
    }

    private String childPath(String key) {
        if (path.isEmpty()) {
            return key;
        }
        return path + "." + key;
    }
}
