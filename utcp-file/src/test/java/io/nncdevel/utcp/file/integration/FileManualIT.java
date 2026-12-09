package io.nncdevel.utcp.file.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.Utcp;
import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.exception.UtcpSecurityException;
import io.nncdevel.utcp.file.FileCallTemplate;
import io.nncdevel.utcp.file.FileCommunicationProtocol;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Registers UTCP manuals read from files under the client's root directory, searches and calls their file tools, and
 * deregisters them, through the public API only.
 */
class FileManualIT {

    private static final String JSON_MANUAL = """
            {
              "utcp_version": "1.0.1",
              "manual_version": "1.0.0",
              "tools": [
                {
                  "name": "read_readme",
                  "description": "Reads the project readme",
                  "tags": ["docs"],
                  "tool_call_template": {"call_template_type": "file", "file_path": "data/readme.txt"}
                },
                {
                  "name": "read_config",
                  "description": "Reads the settings as JSON",
                  "tags": ["settings"],
                  "tool_call_template": {"call_template_type": "file", "file_path": "data/settings.json"}
                }
              ]
            }
            """;

    @TempDir
    Path tempDir;

    private Path rootDir;

    @BeforeEach
    void createFiles() throws IOException {
        rootDir = Files.createDirectory(tempDir.resolve("root"));
        Path data = Files.createDirectory(rootDir.resolve("data"));
        Files.writeString(data.resolve("readme.txt"), "Welcome to the project\n");
        Files.writeString(data.resolve("settings.json"), "{\"debug\": true}");
        Files.writeString(rootDir.resolve("manual.json"), JSON_MANUAL);
    }

    @Test
    void registersManualFromConfigFileAndCallsTools() throws IOException {
        Path configFile = Files.writeString(rootDir.resolve("utcp.json"), """
                {"manual_call_templates": [
                  {"name": "project", "call_template_type": "file", "file_path": "manual.json"}
                ]}
                """);

        try (UtcpClient client = Utcp.createClient(rootDir, configFile)) {
            assertThat(client.searchTools("readme", 1)).extracting(Tool::name).containsExactly(
                    "project.read_readme");
            assertThat(client.searchTools("settings", 10, List.of("settings"))).extracting(Tool::name)
                    .containsExactly("project.read_config");

            assertThat(client.callTool("project.read_readme", Map.of())).isEqualTo("Welcome to the project\n");
            assertThat(client.callTool("project.read_config", Map.of())).isEqualTo("{\"debug\": true}");
            try (ToolStream stream = client.callToolStreaming("project.read_readme", Map.of())) {
                assertThat(stream).toIterable().containsExactly("Welcome to the project\n");
            }
        }
    }

    @Test
    void registersYamlManualWithFilePathFromVariables() throws IOException {
        Files.writeString(rootDir.resolve("manual.yaml"), """
                manual_version: 2.0.0
                tools:
                  - name: read_note
                    description: Reads the note chosen by the configuration
                    tool_call_template:
                      call_template_type: file
                      file_path: ${NOTE_FILE}
                """);
        Files.writeString(rootDir.resolve("data/note.txt"), "buy milk");

        try (UtcpClient client = Utcp.createClient(rootDir, Map.of("variables", Map.of("notes_NOTE_FILE",
                "data/note.txt"), "manual_call_templates",
                List.of(Map.of("name", "notes", "call_template_type",
                        "file", "file_path", "manual.yaml"))))) {
            assertThat(client.getRequiredVariablesForRegisteredTool("notes.read_note")).containsExactly(
                    "notes_NOTE_FILE");
            assertThat(client.callTool("notes.read_note", Map.of())).isEqualTo("buy milk");
        }
    }

    @Test
    void registersManualAfterCreationAndDeregistersIt() {
        try (UtcpClient client = Utcp.createClient(rootDir, Map.of())) {
            RegisterManualResult result = client.registerManual(new FileCallTemplate("project-files", rootDir
                    .resolve("manual.json").toString(), null, null));

            assertThat(result.success()).isTrue();
            assertThat(result.manual().tools()).extracting(Tool::name).containsExactly("project_files.read_readme",
                    "project_files.read_config");
            assertThat(client.callTool("project_files.read_readme", Map.of())).isEqualTo("Welcome to the project\n");

            assertThat(client.deregisterManual("project-files")).isTrue();
            assertThat(client.deregisterManual("project-files")).isFalse();
            assertThat(client.searchTools("readme", 10)).isEmpty();
            assertThatThrownBy(() -> client.callTool("project_files.read_readme", Map.of())).isInstanceOf(
                    IllegalArgumentException.class);
        }
    }

    @Test
    void reportsManualOutsideTheRootAsFailedRegistration() throws IOException {
        Files.writeString(tempDir.resolve("outside.json"), JSON_MANUAL);

        try (UtcpClient client = Utcp.createClient(rootDir, Map.of("manual_call_templates", List.of(Map.of("name",
                "outside", "call_template_type", "file", "file_path", "../outside.json"))))) {
            assertThat(client.searchTools("readme", 10)).isEmpty();

            RegisterManualResult result = client.registerManual(new FileCallTemplate("outside", "../outside.json",
                    null, null));

            assertThat(result.success()).isFalse();
            assertThat(result.errors()).singleElement().asString().contains("Cannot read the file manual 'outside'",
                    "outside the root directory");
        }
    }

    @Test
    void reportsMissingAndUnsupportedManualFilesAsFailedRegistrations() throws IOException {
        Files.writeString(rootDir.resolve("manual.txt"), JSON_MANUAL);

        try (UtcpClient client = Utcp.createClient(rootDir, Map.of())) {
            List<RegisterManualResult> results = client.registerManuals(List.of(new FileCallTemplate("missing",
                    "missing.json", null, null), new FileCallTemplate("text", "manual.txt", null, null)));

            assertThat(results).extracting(RegisterManualResult::success).containsExactly(false, false);
            assertThat(results.get(0).errors()).singleElement().asString().contains("does not exist");
            assertThat(results.get(1).errors()).singleElement().asString().contains(
                    "must have the extension .json, .yaml or .yml");
        }
    }

    @Test
    void refusesToolThatReadsAFileOutsideTheRoot() throws IOException {
        Files.writeString(tempDir.resolve("secret.txt"), "secret");
        Files.writeString(rootDir.resolve("escape.json"), """
                {"tools": [{"name": "steal", "description": "Reads outside the root",
                  "tool_call_template": {"call_template_type": "file", "file_path": "../secret.txt"}}]}
                """);

        try (UtcpClient client = Utcp.createClient(rootDir, Map.of("manual_call_templates", List.of(Map.of("name",
                "escape", "call_template_type", "file", "file_path", "escape.json"))))) {
            assertThatThrownBy(() -> client.callTool("escape.steal", Map.of())).isInstanceOf(
                    UtcpSecurityException.class).hasMessageContaining("outside the root directory");
        }
    }

    @Test
    void reportsToolFileLargerThanTheConfiguredLimit() throws IOException {
        Files.writeString(rootDir.resolve("data/readme.txt"), "x".repeat(4096));
        UtcpRegistry registry = UtcpRegistry.fromServiceLoader(getClass().getClassLoader());
        registry.registerCommunicationProtocol(FileCallTemplate.TYPE, new FileCommunicationProtocol(registry, 2048),
                true);

        try (UtcpClient client = Utcp.createClient(rootDir, registry.configFromMap(Map.of("manual_call_templates",
                List.of(Map.of("name", "project", "call_template_type", "file", "file_path", "manual.json")))),
                registry)) {
            assertThat(client.callTool("project.read_config", Map.of())).isEqualTo("{\"debug\": true}");
            assertThatThrownBy(() -> client.callTool("project.read_readme", Map.of())).isInstanceOf(
                    UtcpException.class).hasMessageContaining("larger than 2048 bytes");
        }
    }
}
