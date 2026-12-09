package io.nncdevel.utcp.testsupport;

import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.JsonSchema;
import io.nncdevel.utcp.data.Tool;
import java.util.List;

/** Factories of tools for tests. */
public final class TestTools {

    private TestTools() {
    }

    /**
     * Creates a tool of the {@code test} call template type.
     *
     * @param name the tool name
     * @return the tool
     */
    public static Tool tool(String name) {
        return tool(name, "", List.of());
    }

    /**
     * Creates a tool of the {@code test} call template type.
     *
     * @param name the tool name
     * @param description the description
     * @param tags the tags
     * @return the tool
     */
    public static Tool tool(String name, String description, List<String> tags) {
        return tool(name, description, tags, TestCallTemplate.of(name + "_call", "test", null));
    }

    /**
     * Creates a tool.
     *
     * @param name the tool name
     * @param description the description
     * @param tags the tags
     * @param callTemplate the tool call template
     * @return the tool
     */
    public static Tool tool(String name, String description, List<String> tags, CallTemplate callTemplate) {
        return new Tool(name, description, JsonSchema.empty(), JsonSchema.empty(), tags, null, callTemplate);
    }
}
