package io.nncdevel.utcp.impl;

import io.nncdevel.utcp.annotation.SharedMutableState;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.registry.MapReader;
import io.nncdevel.utcp.spi.ToolPostProcessor;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Removes or keeps keys of the JSON objects in tool results. Registered as the {@code filter_dict} post-processor type.
 *
 * <p>
 * Options:
 * <ul>
 * <li>{@code exclude_keys}: entries with these keys are removed from every object at any depth, including objects
 * inside arrays.</li>
 * <li>{@code only_include_keys}: in every object, an entry with one of these keys is kept with its value unchanged. An
 * entry with another key is kept only when its value is an object or array that, after the same filtering, still
 * contains a kept key; this lets nested matches survive. Array elements that are objects or arrays without a kept key
 * are dropped, while scalar elements are kept. A result that is not an object or array is returned unchanged.</li>
 * <li>{@code exclude_tools}, {@code only_include_tools}, {@code exclude_manuals}, {@code only_include_manuals}: decide
 * whether the processor applies to a tool (see the tool and manual filters of the core post-processors).</li>
 * </ul>
 * When both key options are given, {@code exclude_keys} is applied first. The input is never modified; filtered objects
 * and arrays are new collections.
 */
public final class FilterDictPostProcessor implements ToolPostProcessor {

    /** The value of {@code tool_post_processor_type}. */
    public static final String TYPE = "filter_dict";

    @SharedMutableState(reason = "Configuration only: an immutable copy (Set.copyOf) made in the constructor, so "
            + "concurrent calls read it safely; it holds no per-call or per-user data.")
    private final Set<String> excludeKeys;
    @SharedMutableState(reason = "Configuration only: an immutable copy (Set.copyOf) made in the constructor, so "
            + "concurrent calls read it safely; it holds no per-call or per-user data.")
    private final Set<String> onlyIncludeKeys;
    private final ToolSelector selector;

    private FilterDictPostProcessor(Collection<String> excludeKeys, Collection<String> onlyIncludeKeys,
            ToolSelector selector) {
        this.excludeKeys = Set.copyOf(excludeKeys);
        this.onlyIncludeKeys = Set.copyOf(onlyIncludeKeys);
        this.selector = selector;
    }

    /**
     * Creates the processor from its configuration.
     *
     * @param config the JSON object with the options described on the class
     * @return the processor
     */
    static FilterDictPostProcessor create(MapReader config) {
        return new FilterDictPostProcessor(config.stringList("exclude_keys"), config.stringList("only_include_keys"),
                ToolSelector.from(config));
    }

    @Override
    public @Nullable Object postProcess(UtcpClient caller, Tool tool, CallTemplate manualCallTemplate,
            @Nullable Object result) {
        if (!selector.applies(tool, manualCallTemplate)) {
            return result;
        }
        Object filtered = result;
        if (!excludeKeys.isEmpty()) {
            filtered = exclude(filtered);
        }
        if (!onlyIncludeKeys.isEmpty()) {
            filtered = include(filtered).value();
        }
        return filtered;
    }

    private @Nullable Object exclude(@Nullable Object value) {
        if (value instanceof Map<?, ?> map) {
            return excludeInMap(map);
        }
        if (value instanceof List<?> list) {
            List<@Nullable Object> out = new ArrayList<>(list.size());
            list.forEach(item -> out.add(exclude(item)));
            return out;
        }
        return value;
    }

    private Map<Object, @Nullable Object> excludeInMap(Map<?, ?> map) {
        Map<Object, @Nullable Object> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (!excludeKeys.contains(String.valueOf(entry.getKey()))) {
                out.put(entry.getKey(), exclude(entry.getValue()));
            }
        }
        return out;
    }

    private Kept include(@Nullable Object value) {
        if (value instanceof Map<?, ?> map) {
            return includeInMap(map);
        }
        if (value instanceof List<?> list) {
            return includeInList(list);
        }
        return new Kept(value, false);
    }

    private Kept includeInMap(Map<?, ?> map) {
        Map<Object, @Nullable Object> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            Kept kept = includeEntry(entry);
            if (kept.found()) {
                out.put(entry.getKey(), kept.value());
            }
        }
        return new Kept(out, !out.isEmpty());
    }

    private Kept includeEntry(Map.Entry<?, ?> entry) {
        if (onlyIncludeKeys.contains(String.valueOf(entry.getKey()))) {
            return new Kept(entry.getValue(), true);
        }
        return include(entry.getValue());
    }

    private Kept includeInList(List<?> list) {
        List<@Nullable Object> out = new ArrayList<>(list.size());
        boolean found = false;
        for (Object item : list) {
            Kept kept = include(item);
            found |= kept.found();
            if (kept.found() || isScalar(item)) {
                out.add(kept.value());
            }
        }
        return new Kept(out, found);
    }

    private static boolean isScalar(@Nullable Object value) {
        return !(value instanceof Map<?, ?>) && !(value instanceof List<?>);
    }

    /**
     * A filtered value and whether it contains a kept key.
     *
     * @param value the filtered value
     * @param found whether an included key was found in the value
     */
    private record Kept(@Nullable Object value, boolean found) {
    }
}
