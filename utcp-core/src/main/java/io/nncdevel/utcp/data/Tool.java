package io.nncdevel.utcp.data;

import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * A tool that a client can call.
 *
 * @param name the tool name; registered tools are named {@code manual.tool}
 * @param description what the tool does
 * @param inputs the schema of the arguments
 * @param outputs the schema of the result
 * @param tags tags used for search
 * @param averageResponseSize a hint of the typical response size in bytes, or {@code null}
 * @param toolCallTemplate how the tool is called
 */
public record Tool(String name, String description, JsonSchema inputs, JsonSchema outputs, List<String> tags,
        @Nullable Integer averageResponseSize, CallTemplate toolCallTemplate) {

    /** Validates and copies the components. */
    public Tool {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(description, "description");
        Objects.requireNonNull(inputs, "inputs");
        Objects.requireNonNull(outputs, "outputs");
        tags = List.copyOf(tags);
        Objects.requireNonNull(toolCallTemplate, "toolCallTemplate");
    }

    /**
     * Returns a copy with another name.
     *
     * @param newName the new name
     * @return the renamed tool
     */
    public Tool withName(String newName) {
        return new Tool(newName, description, inputs, outputs, tags, averageResponseSize, toolCallTemplate);
    }

    /**
     * Returns a copy with another call template.
     *
     * @param newCallTemplate the new call template
     * @return the copied tool
     */
    public Tool withToolCallTemplate(CallTemplate newCallTemplate) {
        return new Tool(name, description, inputs, outputs, tags, averageResponseSize, newCallTemplate);
    }
}
