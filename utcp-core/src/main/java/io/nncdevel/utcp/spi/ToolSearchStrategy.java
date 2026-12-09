package io.nncdevel.utcp.spi;

import io.nncdevel.utcp.data.Tool;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Ranks the tools of a repository against a query. */
public interface ToolSearchStrategy {

    /**
     * Searches tools.
     *
     * @param toolRepository the repository to search
     * @param query the search text
     * @param limit the maximum number of results; {@code 0} or less means no limit
     * @param anyOfTagsRequired when not {@code null}, only tools with at least one of these tags are returned
     * @return the matching tools, best match first
     */
    List<Tool> searchTools(ConcurrentToolRepository toolRepository, String query, int limit,
            @Nullable List<String> anyOfTagsRequired);
}
