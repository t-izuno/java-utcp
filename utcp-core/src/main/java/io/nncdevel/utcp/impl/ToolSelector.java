package io.nncdevel.utcp.impl;

import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.registry.MapReader;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Decides whether a post-processor applies to a tool, from the {@code exclude_tools}, {@code only_include_tools},
 * {@code exclude_manuals} and {@code only_include_manuals} options shared by the core post-processors. Tool names are
 * compared with the full {@code manual.tool} name and manual names with the manual call template name. An empty list
 * behaves like an absent one.
 *
 * @param excludeTools tools the processor skips, or {@code null}
 * @param onlyIncludeTools when non-empty, the only tools the processor handles
 * @param excludeManuals manuals the processor skips, or {@code null}
 * @param onlyIncludeManuals when non-empty, the only manuals the processor handles
 */
record ToolSelector(@Nullable List<String> excludeTools, @Nullable List<String> onlyIncludeTools,
        @Nullable List<String> excludeManuals, @Nullable List<String> onlyIncludeManuals) {

    /**
     * Reads the four options.
     *
     * @param config the post-processor configuration
     * @return the selector
     */
    static ToolSelector from(MapReader config) {
        return new ToolSelector(config.optStringList("exclude_tools"), config.optStringList("only_include_tools"),
                config.optStringList("exclude_manuals"), config.optStringList("only_include_manuals"));
    }

    /**
     * Returns whether the processor applies.
     *
     * @param tool the tool that produced the result
     * @param manualCallTemplate the call template of the tool's manual
     * @return {@code true} when the result is to be processed
     */
    boolean applies(Tool tool, CallTemplate manualCallTemplate) {
        return allowed(tool.name(), excludeTools, onlyIncludeTools) && allowed(manualCallTemplate.name(),
                excludeManuals, onlyIncludeManuals);
    }

    private static boolean allowed(String name, @Nullable List<String> exclude, @Nullable List<String> onlyInclude) {
        if (exclude != null && exclude.contains(name)) {
            return false;
        }
        return onlyInclude == null || onlyInclude.isEmpty() || onlyInclude.contains(name);
    }
}
