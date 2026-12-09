package io.nncdevel.utcp.http;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** Unmodifiable copies of the optional collection components of the call templates of this module. */
final class NullableCopies {

    private NullableCopies() {
        throw new AssertionError("not instantiable");
    }

    /**
     * Copies an optional map, keeping its order; {@link Map#copyOf(Map)} would not.
     *
     * @param map the map, or {@code null}
     * @return an unmodifiable copy, or {@code null}
     */
    static @Nullable Map<String, String> copy(@Nullable Map<String, String> map) {
        if (map == null) {
            return null;
        }
        return Collections.unmodifiableMap(new LinkedHashMap<>(map));
    }

    /**
     * Copies an optional list.
     *
     * @param list the list, or {@code null}
     * @return an unmodifiable copy, or {@code null}
     */
    static @Nullable List<String> copy(@Nullable List<String> list) {
        if (list == null) {
            return null;
        }
        return List.copyOf(list);
    }
}
