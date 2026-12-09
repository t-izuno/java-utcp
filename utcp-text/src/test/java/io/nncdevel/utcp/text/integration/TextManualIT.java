package io.nncdevel.utcp.text.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.Utcp;
import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Registers UTCP manuals given as text, searches and calls their text tools, and deregisters them, through the public
 * API only.
 */
class TextManualIT {

    private static final String JSON_MANUAL = """
            {
              "utcp_version": "1.0.1",
              "manual_version": "1.0.0",
              "tools": [
                {
                  "name": "greeting",
                  "description": "Says hello to the user",
                  "tags": ["demo"],
                  "tool_call_template": {"call_template_type": "text", "content": "hello"}
                },
                {
                  "name": "forecast",
                  "description": "Weather forecast for tomorrow",
                  "tags": ["weather"],
                  "tool_call_template": {"call_template_type": "text", "content": "{\\"sky\\": \\"clear\\"}"}
                }
              ]
            }
            """;

    @TempDir
    Path rootDir;

    @Test
    void registersJsonManualFromConfigAndCallsTools() {
        try (UtcpClient client = Utcp.createClient(rootDir, Map.of("manual_call_templates", List.of(Map.of("name",
                "demo", "call_template_type", "text", "content", JSON_MANUAL))))) {
            assertThat(client.searchTools("hello", 1)).extracting(Tool::name).containsExactly("demo.greeting");
            assertThat(client.searchTools("tomorrow", 10, List.of("weather"))).extracting(Tool::name)
                    .containsExactly("demo.forecast");

            assertThat(client.callTool("demo.greeting", Map.of())).isEqualTo("hello");
            assertThat(client.callTool("demo.forecast", Map.of("city", "Tokyo"))).isEqualTo("{\"sky\": \"clear\"}");
            try (ToolStream stream = client.callToolStreaming("demo.greeting", Map.of())) {
                assertThat(stream).toIterable().containsExactly("hello");
            }
        }
    }

    @Test
    void registersYamlManualFromConfigFile() throws IOException {
        Path configFile = Files.writeString(rootDir.resolve("utcp.yaml"), """
                manual_call_templates:
                  - name: notes
                    call_template_type: text
                    content: |
                      manual_version: 2.0.0
                      tools:
                        - name: read_note
                          description: Reads the saved note
                          tool_call_template:
                            call_template_type: text
                            content: buy milk
                """);

        try (UtcpClient client = Utcp.createClient(rootDir, configFile)) {
            assertThat(client.searchTools("note", 10)).extracting(Tool::name).containsExactly("notes.read_note");
            assertThat(client.callTool("notes.read_note", Map.of())).isEqualTo("buy milk");
        }
    }

    @Test
    void registersManualAfterCreationAndDeregistersIt() {
        UtcpRegistry registry = UtcpRegistry.defaultRegistry();

        try (UtcpClient client = Utcp.createClient(rootDir, Map.of())) {
            RegisterManualResult result = client.registerManual(registry.callTemplateFromMap(Map.of("name",
                    "demo-text", "call_template_type", "text", "content", JSON_MANUAL)));

            assertThat(result.success()).isTrue();
            assertThat(result.manual().manualVersion()).isEqualTo("1.0.0");
            assertThat(result.manual().tools()).extracting(Tool::name).containsExactly("demo_text.greeting",
                    "demo_text.forecast");
            assertThat(client.callTool("demo_text.greeting", Map.of())).isEqualTo("hello");

            assertThat(client.deregisterManual("demo-text")).isTrue();
            assertThat(client.deregisterManual("demo-text")).isFalse();
            assertThat(client.searchTools("hello", 10)).isEmpty();
            assertThatThrownBy(() -> client.callTool("demo_text.greeting", Map.of())).isInstanceOf(
                    IllegalArgumentException.class);
        }
    }

    @Test
    void reportsContentThatIsNeitherJsonNorYamlAsFailedRegistration() {
        UtcpRegistry registry = UtcpRegistry.defaultRegistry();

        try (UtcpClient client = Utcp.createClient(rootDir, Map.of("manual_call_templates", List.of(Map.of("name",
                "broken", "call_template_type", "text", "content", "[unclosed"))))) {
            assertThat(client.searchTools("anything", 10)).isEmpty();

            RegisterManualResult result = client.registerManual(registry.callTemplateFromMap(Map.of("name",
                    "broken", "call_template_type", "text", "content", "[unclosed")));

            assertThat(result.success()).isFalse();
            assertThat(result.errors()).singleElement().asString().contains("Cannot read the text manual 'broken'",
                    "neither a JSON object nor a YAML mapping");
            assertThat(client.deregisterManual("broken")).isFalse();
        }
    }

    @Test
    void reportsManualWithoutToolsListAsFailedRegistration() {
        UtcpRegistry registry = UtcpRegistry.defaultRegistry();

        try (UtcpClient client = Utcp.createClient(rootDir, Map.of())) {
            RegisterManualResult result = client.registerManual(registry.callTemplateFromMap(Map.of("name",
                    "invalid", "call_template_type", "text", "content", "{\"tools\": \"none\"}")));

            assertThat(result.success()).isFalse();
            assertThat(result.errors()).singleElement().asString().contains("Cannot read the text manual 'invalid'");
        }
    }
}
