package io.nncdevel.utcp.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.json.JacksonJsonCodec;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

/** Converts MCP results into plain values. */
class McpResultConverterTest {

    private final McpResultConverter converter = new McpResultConverter(JacksonJsonCodec.create(),
            new JacksonMcpJsonMapper(JsonMapper.builder().build()));

    @Test
    void toolResult_textThatOnlyLooksLikeJson_isReturnedAsText() {
        assertThat(converter.toolResult(text("{not json}"), "m.s.t")).isEqualTo("{not json}");
    }

    @Test
    void toolResult_plainText_isReturnedAsText() {
        assertThat(converter.toolResult(text("12 apples"), "m.s.t")).isEqualTo("12 apples");
    }

    @Test
    void toolResult_decimalText_isReturnedAsANumber() {
        assertThat(converter.toolResult(text(" -1.5e3 "), "m.s.t")).isEqualTo(-1500.0);
    }

    @Test
    void toolResult_textOfNumberCharactersThatIsNoNumber_isReturnedAsText() {
        assertThat(converter.toolResult(text("1.2.3"), "m.s.t")).isEqualTo("1.2.3");
        assertThat(converter.toolResult(text("2024-01-01"), "m.s.t")).isEqualTo("2024-01-01");
    }

    @Test
    void toolResult_jsonArrayText_isParsed() {
        assertThat(converter.toolResult(text("[true, null]"), "m.s.t")).isEqualTo(java.util.Arrays.asList(true,
                null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{unclosed", "[unclosed", "  "})
    void toolResult_textThatCannotBeJson_isReturnedUnchanged(String text) {
        assertThat(converter.toolResult(text(text), "m.s.t")).isEqualTo(text);
    }

    @Test
    void toolResult_textContentWithoutText_isNull() {
        McpSchema.CallToolResult result = McpSchema.CallToolResult.builder()
                .addContent(new McpSchema.TextContent((String) null))
                .build();

        assertThat(converter.toolResult(result, "m.s.t")).isNull();
    }

    @Test
    void toolResult_errorWithoutContent_reportsNoDetails() {
        McpSchema.CallToolResult result = new McpSchema.CallToolResult(null, true, null, null);

        assertThatThrownBy(() -> converter.toolResult(result, "m.s.t"))
                .isInstanceOf(UtcpException.class)
                .hasMessage("MCP tool 'm.s.t' failed: no details");
    }

    @Test
    void toolResult_errorWithoutText_reportsNoDetails() {
        McpSchema.CallToolResult result = McpSchema.CallToolResult.builder().isError(true).build();

        assertThatThrownBy(() -> converter.toolResult(result, "m.s.t"))
                .isInstanceOf(UtcpException.class)
                .hasMessageContaining("no details");
    }

    @Test
    void toolResult_structuredListContent_isReturnedAsIs() {
        McpSchema.CallToolResult result = McpSchema.CallToolResult.builder().structuredContent(List.of(1, "a"))
                .build();

        assertThat(converter.toolResult(result, "m.s.t")).isEqualTo(List.of(1, "a"));
    }

    @Test
    void resourceResult_returnsTheContentsInMcpJsonForm() {
        McpSchema.ReadResourceResult result = McpSchema.ReadResourceResult.builder(List.of(
                McpSchema.BlobResourceContents.builder("file:///a.bin", "AAE=").mimeType("application/octet-stream")
                        .build()))
                .build();

        assertThat(converter.resourceResult(result)).isEqualTo(Map.of("contents", List.of(Map.of("uri",
                "file:///a.bin", "mimeType", "application/octet-stream", "blob", "AAE="))));
    }

    private static McpSchema.CallToolResult text(String text) {
        return McpSchema.CallToolResult.builder().addContent(McpSchema.TextContent.builder(text).build()).build();
    }
}
