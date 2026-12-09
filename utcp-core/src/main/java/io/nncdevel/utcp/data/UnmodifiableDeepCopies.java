package io.nncdevel.utcp.data;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** Deep copies of JSON-like values into unmodifiable collections that keep {@code null} entries. */
final class UnmodifiableDeepCopies {

    private UnmodifiableDeepCopies() {
    }

    /**
     * Copies a JSON-like value; maps and lists are copied recursively, other values are returned as they are.
     *
     * @param value the value
     * @return the copy
     */
    static @Nullable Object deepCopy(@Nullable Object value) {
        if (value instanceof Map<?, ?> map) {
            return deepCopyMap(map);
        }
        if (value instanceof List<?> list) {
            return deepCopyList(list);
        }
        return value;
    }

    /**
     * Copies a map recursively into an unmodifiable map that keeps the iteration order; keys become strings.
     *
     * @param map the map
     * @return the unmodifiable copy
     */
    static Map<String, Object> deepCopyMap(Map<?, ?> map) {
        Map<String, Object> copy = new LinkedHashMap<>();
        map.forEach((k, v) -> copy.put(String.valueOf(k), deepCopy(v)));
        return Collections.unmodifiableMap(copy);
    }

    /**
     * Copies a list recursively into an unmodifiable list.
     *
     * @param list the list
     * @return the unmodifiable copy
     */
    static List<Object> deepCopyList(List<?> list) {
        List<Object> copy = new ArrayList<>(list.size());
        list.forEach(v -> copy.add(deepCopy(v)));
        return Collections.unmodifiableList(copy);
    }
}
