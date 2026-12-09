package io.nncdevel.utcp.http;

import io.nncdevel.utcp.json.JsonCodec;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** Reads the JSON files under {@code src/test/resources} and prepares parsed values for comparison. */
final class TestResources {

    private TestResources() {
    }

    /**
     * Parses a JSON object from the test class path.
     *
     * @param codec the codec of the registry under test
     * @param path the resource path relative to the class path root, for example {@code interop/source/a.json}
     * @return the parsed object
     */
    static Map<String, Object> jsonObject(JsonCodec codec, String path) {
        try (InputStream in = Objects.requireNonNull(TestResources.class.getResourceAsStream("/" + path), path)) {
            return codec.parseJsonObject(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Casts a parsed JSON object.
     *
     * @param value a value parsed from a JSON object
     * @return the same value as a map with string keys
     */
    static Map<String, Object> object(@Nullable Object value) {
        Map<String, Object> copy = new LinkedHashMap<>();
        ((Map<?, ?>) Objects.requireNonNull(value)).forEach((k, v) -> copy.put((String) k, v));
        return copy;
    }

    /**
     * Casts a parsed JSON array of objects.
     *
     * @param value a value parsed from a JSON array of objects
     * @return the objects
     */
    static List<Map<String, Object>> objects(@Nullable Object value) {
        return ((List<?>) Objects.requireNonNull(value)).stream().map(TestResources::object).toList();
    }

    /**
     * Replaces every number with a {@link BigDecimal} without trailing zeros, so that {@code 100} written by Java and
     * {@code 100.0} written by the Python SDK compare equal.
     *
     * @param value a parsed JSON value
     * @return a deep copy with normalized numbers
     */
    static @Nullable Object withComparableNumbers(@Nullable Object value) {
        if (value instanceof Number number) {
            return new BigDecimal(number.toString()).stripTrailingZeros();
        }
        if (value instanceof Map<?, ?> map) {
            Map<Object, @Nullable Object> copy = new LinkedHashMap<>();
            map.forEach((k, v) -> copy.put(k, withComparableNumbers(v)));
            return copy;
        }
        if (value instanceof List<?> list) {
            return list.stream().map(TestResources::withComparableNumbers).toList();
        }
        return value;
    }
}
