package io.nncdevel.utcp.impl;

import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.registry.MapReader;
import io.nncdevel.utcp.spi.ToolPostProcessor;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Truncates every string in tool results. Registered as the {@code limit_strings} post-processor type.
 *
 * <p>
 * Options: {@code limit}, the maximum length of each string (default {@value #DEFAULT_LIMIT}, must not be negative),
 * and the tool and manual filters {@code exclude_tools}, {@code only_include_tools}, {@code exclude_manuals},
 * {@code only_include_manuals}. Strings nested in objects and arrays are truncated too; object keys and non-string
 * values are left as they are. Length is counted in Unicode code points, not UTF-16 units, so truncation never splits a
 * surrogate pair. The input is never modified.
 */
public final class LimitStringsPostProcessor implements ToolPostProcessor {

    /** The value of {@code tool_post_processor_type}. */
    public static final String TYPE = "limit_strings";
    /** The default value of {@code limit}. */
    public static final int DEFAULT_LIMIT = 10_000;

    private final int limit;
    private final ToolSelector selector;

    private LimitStringsPostProcessor(int limit, ToolSelector selector) {
        this.limit = limit;
        this.selector = selector;
    }

    /**
     * Creates the processor from its configuration.
     *
     * @param config the JSON object with the options described on the class
     * @return the processor
     * @throws io.nncdevel.utcp.exception.UtcpSerializerValidationException if {@code limit} is negative or not an
     *     integer
     */
    static LimitStringsPostProcessor create(MapReader config) {
        int limit = config.optInt("limit", DEFAULT_LIMIT);
        if (limit < 0) {
            throw config.error("limit", "must not be negative");
        }
        return new LimitStringsPostProcessor(limit, ToolSelector.from(config));
    }

    @Override
    public @Nullable Object postProcess(UtcpClient caller, Tool tool, CallTemplate manualCallTemplate,
            @Nullable Object result) {
        if (selector.applies(tool, manualCallTemplate)) {
            return truncate(result);
        }
        return result;
    }

    private String truncateString(String s) {
        if (s.codePointCount(0, s.length()) <= limit) {
            return s;
        }
        return s.substring(0, s.offsetByCodePoints(0, limit));
    }

    private @Nullable Object truncate(@Nullable Object value) {
        if (value instanceof String s) {
            return truncateString(s);
        }
        if (value instanceof Map<?, ?> map) {
            Map<Object, @Nullable Object> out = new LinkedHashMap<>();
            map.forEach((k, v) -> out.put(k, truncate(v)));
            return out;
        }
        if (value instanceof List<?> list) {
            List<@Nullable Object> out = new ArrayList<>(list.size());
            list.forEach(item -> out.add(truncate(item)));
            return out;
        }
        return value;
    }
}
