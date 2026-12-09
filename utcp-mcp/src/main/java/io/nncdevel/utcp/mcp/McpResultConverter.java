package io.nncdevel.utcp.mcp;

import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.TypeRef;
import io.modelcontextprotocol.spec.McpSchema;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.exception.UtcpSerializerValidationException;
import io.nncdevel.utcp.json.JsonCodec;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Converts MCP results into the plain values that UTCP tools return ({@code Map}, {@code List}, {@code String},
 * {@code Number}, {@code Boolean}, {@code null}).
 *
 * <p>
 * The rules follow the specification ({@code docs/protocols/mcp.md}, "Response Processing"): structured output is
 * returned when present; text content is parsed as JSON or as a number when it is one, and returned as a string
 * otherwise; a single content item is returned by itself and several as a list. Content that is not text, such as an
 * image, is returned in its MCP JSON form. A result flagged {@code isError} is a tool execution failure and is thrown.
 *
 * <p>
 * Instances are immutable and thread-safe.
 */
final class McpResultConverter {

    /** The characters a JSON number consists of. */
    private static final String NUMBER_CHARACTERS = "0123456789+-.eE";

    private static final TypeRef<Map<String, Object>> JSON_OBJECT = new TypeRef<>() {
    };

    private final JsonCodec codec;

    private final McpJsonMapper mapper;

    /**
     * Creates a converter.
     *
     * @param codec the codec that parses JSON text content, with the user's read limits
     * @param mapper the SDK mapper that turns MCP content records into their JSON form
     */
    McpResultConverter(JsonCodec codec, McpJsonMapper mapper) {
        this.codec = Objects.requireNonNull(codec, "codec");
        this.mapper = Objects.requireNonNull(mapper, "mapper");
    }

    /**
     * Converts the result of a tool call.
     *
     * @param result the result
     * @param toolName the UTCP tool name, for the error message
     * @return the converted value
     * @throws UtcpException if the result is flagged as an error
     */
    @Nullable
    Object toolResult(McpSchema.CallToolResult result, String toolName) {
        if (Boolean.TRUE.equals(result.isError())) {
            throw new UtcpException("MCP tool '" + toolName + "' failed: " + errorText(result.content()));
        }
        Object structured = result.structuredContent();
        if (structured != null) {
            return mapper.convertValue(structured, Object.class);
        }
        List<McpSchema.Content> content = Objects.requireNonNullElse(result.content(), List.of());
        if (content.size() == 1) {
            return contentItem(content.getFirst());
        }
        List<@Nullable Object> values = new ArrayList<>(content.size());
        for (McpSchema.Content item : content) {
            values.add(contentItem(item));
        }
        return values;
    }

    /**
     * Converts the result of reading a resource into its MCP JSON form, {@code {"contents": [...]}}.
     *
     * @param result the result
     * @return the JSON object
     */
    Map<String, Object> resourceResult(McpSchema.ReadResourceResult result) {
        return mapper.convertValue(result, JSON_OBJECT);
    }

    private @Nullable Object contentItem(McpSchema.Content item) {
        if (item instanceof McpSchema.TextContent text) {
            return text(text.text());
        }
        return mapper.convertValue(item, JSON_OBJECT);
    }

    private @Nullable Object text(@Nullable String text) {
        if (text == null) {
            return null;
        }
        String trimmed = text.strip();
        boolean structured = (trimmed.startsWith("{") && trimmed.endsWith("}"))
                || (trimmed.startsWith("[") && trimmed.endsWith("]"));
        if (structured || looksLikeNumber(trimmed)) {
            try {
                return codec.parseJson(trimmed);
            } catch (UtcpSerializerValidationException e) {
                // Text that only looks like JSON, or exceeds the read limits, is returned as it is.
                return text;
            }
        }
        return text;
    }

    /**
     * Tells whether text may be a JSON number: it starts with a digit or a minus sign and has only number characters.
     * The codec decides whether it really is one and which Java type it gets; a regular expression would duplicate the
     * JSON grammar.
     */
    private static boolean looksLikeNumber(String text) {
        if (text.isEmpty() || !(Character.isDigit(text.charAt(0)) || text.charAt(0) == '-')) {
            return false;
        }
        return text.chars().allMatch(c -> NUMBER_CHARACTERS.indexOf(c) >= 0);
    }

    private static String errorText(@Nullable List<McpSchema.Content> content) {
        if (content == null) {
            return "no details";
        }
        List<String> texts = content.stream()
                .filter(McpSchema.TextContent.class::isInstance)
                .map(item -> ((McpSchema.TextContent) item).text())
                .filter(Objects::nonNull)
                .toList();
        if (texts.isEmpty()) {
            return "no details";
        }
        return String.join("\n", texts);
    }
}
