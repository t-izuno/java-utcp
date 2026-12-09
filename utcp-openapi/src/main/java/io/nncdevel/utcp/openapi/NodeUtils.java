package io.nncdevel.utcp.openapi;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Typed, lenient access to the nodes of a parsed OpenAPI document. A node of an unexpected type reads as absent, so
 * that a malformed optional field does not stop the conversion of the rest of the document.
 */
final class NodeUtils {

    private NodeUtils() {
        throw new AssertionError("No instances");
    }

    /**
     * Returns a node as a JSON object.
     *
     * @param node the node, possibly {@code null}
     * @return the object, or an empty map when the node is not an object
     */
    static Map<?, ?> object(@Nullable Object node) {
        if (node instanceof Map<?, ?> map) {
            return map;
        }
        return Map.of();
    }

    /**
     * Returns a node as a JSON array.
     *
     * @param node the node, possibly {@code null}
     * @return the array, or an empty list when the node is not an array
     */
    static List<?> list(@Nullable Object node) {
        if (node instanceof List<?> list) {
            return list;
        }
        return List.of();
    }

    /**
     * Returns a node as a string.
     *
     * @param node the node, possibly {@code null}
     * @return the string, or {@code null} when the node is not a string
     */
    static @Nullable String string(@Nullable Object node) {
        if (node instanceof String s) {
            return s;
        }
        return null;
    }

    /**
     * Returns a node as a non-empty string.
     *
     * @param node the node, possibly {@code null}
     * @return the string, or {@code null} when the node is not a string or is empty
     */
    static @Nullable String nonEmptyString(@Nullable Object node) {
        if (node instanceof String s && !s.isEmpty()) {
            return s;
        }
        return null;
    }

    /**
     * Returns the string elements of a JSON array.
     *
     * @param node the node, possibly {@code null}
     * @return the strings in order; non-string elements are skipped
     */
    static List<String> strings(@Nullable Object node) {
        List<String> result = new ArrayList<>();
        for (Object element : list(node)) {
            if (element instanceof String s) {
                result.add(s);
            }
        }
        return result;
    }

    /**
     * Copies a JSON object into a modifiable map with string keys.
     *
     * @param node the node, possibly {@code null}
     * @return a new map; empty when the node is not an object
     */
    static Map<String, Object> copy(@Nullable Object node) {
        Map<String, Object> result = new LinkedHashMap<>();
        object(node).forEach((key, value) -> {
            if (value != null) {
                result.put(String.valueOf(key), value);
            }
        });
        return result;
    }
}
