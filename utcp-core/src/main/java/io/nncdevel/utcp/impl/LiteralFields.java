package io.nncdevel.utcp.impl;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Takes the fields named by {@link io.nncdevel.utcp.registry.Serializer#literalFieldPaths()} out of a JSON object
 * before variable substitution and puts them back afterwards, so that the substitutor never sees them.
 *
 * <p>
 * Removing the fields, rather than asking the substitutor to skip them, keeps the
 * {@link io.nncdevel.utcp.spi.VariableSubstitutor} interface unchanged for existing implementations.
 */
final class LiteralFields {

    private static final String ARRAY_SUFFIX = "[]";

    private LiteralFields() {
    }

    /**
     * Returns a copy of an object without the fields at the given paths. Objects and arrays on the paths are copied;
     * everything else is shared.
     *
     * @param map the object
     * @param paths the paths
     * @return the copy
     */
    static Map<String, Object> remove(Map<String, ?> map, List<String> paths) {
        Map<String, Object> result = copy(map);
        for (String path : paths) {
            result = asMap(remove(result, segments(path), 0));
        }
        return result;
    }

    /**
     * Returns a copy of {@code target} with the fields at the given paths taken from {@code original}. The target must
     * have the shape of {@code remove(original, paths)}: the same arrays with the same lengths on every path.
     *
     * @param target the object without the fields, for example after substitution
     * @param original the object with the fields
     * @param paths the paths
     * @return the copy
     * @throws IllegalStateException if an array on a path changed its length
     */
    static Map<String, Object> restore(Map<String, ?> target, Map<String, ?> original, List<String> paths) {
        Map<String, Object> result = copy(target);
        for (String path : paths) {
            result = asMap(restore(result, original, segments(path), 0));
        }
        return result;
    }

    /**
     * Splits a path at every dot. Empty segments are kept, so the result has one more element than the path has dots.
     *
     * @param path the path
     * @return the segments
     */
    static String[] segments(String path) {
        List<String> segments = new ArrayList<>();
        int start = 0;
        int dot = path.indexOf('.');
        while (dot >= 0) {
            segments.add(path.substring(start, dot));
            start = dot + 1;
            dot = path.indexOf('.', start);
        }
        segments.add(path.substring(start));
        return segments.toArray(String[]::new);
    }

    private static @Nullable Object remove(@Nullable Object node, String[] segments, int index) {
        if (!(node instanceof Map<?, ?> map)) {
            return node;
        }
        Map<String, Object> copy = copy(map);
        String key = key(segments[index]);
        if (index == segments.length - 1) {
            copy.remove(key);
            return copy;
        }
        Object child = copy.get(key);
        if (isArray(segments[index]) && child instanceof List<?> list) {
            List<@Nullable Object> elements = new ArrayList<>(list.size());
            list.forEach(element -> elements.add(remove(element, segments, index + 1)));
            copy.put(key, elements);
        } else if (!isArray(segments[index]) && child != null) {
            copy.put(key, remove(child, segments, index + 1));
        }
        return copy;
    }

    private static @Nullable Object restore(@Nullable Object target, @Nullable Object original, String[] segments,
            int index) {
        if (!(target instanceof Map<?, ?> targetMap) || !(original instanceof Map<?, ?> originalMap)) {
            return target;
        }
        Map<String, Object> copy = copy(targetMap);
        String key = key(segments[index]);
        if (index == segments.length - 1) {
            if (originalMap.containsKey(key)) {
                copy.put(key, originalMap.get(key));
            }
            return copy;
        }
        Object child = copy.get(key);
        Object originalChild = originalMap.get(key);
        if (isArray(segments[index]) && child instanceof List<?> list && originalChild instanceof List<?> originals) {
            copy.put(key, restoreElements(key, list, originals, segments, index + 1));
        } else if (!isArray(segments[index]) && child != null) {
            copy.put(key, restore(child, originalChild, segments, index + 1));
        }
        return copy;
    }

    private static List<@Nullable Object> restoreElements(String key, List<?> list, List<?> originals,
            String[] segments, int index) {
        if (list.size() != originals.size()) {
            throw new IllegalStateException("The array '" + key + "' changed its length during substitution");
        }
        List<@Nullable Object> elements = new ArrayList<>(list.size());
        for (int i = 0; i < list.size(); i++) {
            elements.add(restore(list.get(i), originals.get(i), segments, index));
        }
        return elements;
    }

    private static boolean isArray(String segment) {
        return segment.endsWith(ARRAY_SUFFIX);
    }

    private static String key(String segment) {
        if (isArray(segment)) {
            return segment.substring(0, segment.length() - ARRAY_SUFFIX.length());
        }
        return segment;
    }

    private static Map<String, Object> copy(Map<?, ?> map) {
        Map<String, Object> copy = new LinkedHashMap<>();
        map.forEach((k, v) -> copy.put(String.valueOf(k), v));
        return copy;
    }

    private static Map<String, Object> asMap(@Nullable Object value) {
        if (value instanceof Map<?, ?> map) {
            return copy(map);
        }
        throw new IllegalStateException("Expected an object but got " + value);
    }
}
