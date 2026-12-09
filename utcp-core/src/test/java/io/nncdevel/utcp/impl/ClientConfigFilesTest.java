package io.nncdevel.utcp.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.data.UtcpClientConfig;
import io.nncdevel.utcp.data.variable.DotEnvVariableLoader;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.exception.UtcpSerializerValidationException;
import io.nncdevel.utcp.registry.UtcpRegistry;
import io.nncdevel.utcp.testsupport.TestCallTemplate;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ClientConfigFilesTest {

    private static final String YAML = """
            variables:
              weather_API_KEY: abc
              weather_PORT: 8080
            load_variables_from:
              - variable_loader_type: dotenv
                env_file_path: .env
            post_processing:
              - tool_post_processor_type: limit_strings
                limit: 100
            manual_call_templates:
              - name: weather
                call_template_type: test
                url: https://example.com/utcp
            """;

    private static final String JSON = """
            {
              "variables": {"weather_API_KEY": "abc", "weather_PORT": 8080},
              "load_variables_from": [{"variable_loader_type": "dotenv", "env_file_path": ".env"}],
              "post_processing": [{"tool_post_processor_type": "limit_strings", "limit": 100}],
              "manual_call_templates": [
                {"name": "weather", "call_template_type": "test", "url": "https://example.com/utcp"}
              ]
            }
            """;

    private final UtcpRegistry registry = TestCallTemplate.registry("test");

    private static Path write(Path dir, String name, String content) throws IOException {
        Path file = dir.resolve(name);
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file;
    }

    private static void assertExpected(UtcpClientConfig config) {
        assertThat(config.variables()).isEqualTo(Map.of("weather_API_KEY", "abc", "weather_PORT", "8080"));
        assertThat(config.loadVariablesFrom()).containsExactly(new DotEnvVariableLoader(".env"));
        assertThat(config.postProcessing()).containsExactly(Map.of("tool_post_processor_type", "limit_strings",
                "limit", 100));
        assertThat(config.manualCallTemplates()).containsExactly(TestCallTemplate.of("weather", "test",
                "https://example.com/utcp"));
        assertThat(config.toolRepository()).isEqualTo(UtcpClientConfig.DEFAULT_TOOL_REPOSITORY);
    }

    @ParameterizedTest
    @ValueSource(strings = {"utcp.yaml", "utcp.yml", "UTCP.YAML"})
    void yamlExtensionsAreReadAsYaml(String name, @TempDir Path dir) throws IOException {
        assertExpected(ClientConfigFiles.read(write(dir, name, YAML), registry));
    }

    @ParameterizedTest
    @ValueSource(strings = {"utcp.json", "utcp.conf", "utcp"})
    void otherFilesAreReadAsJson(String name, @TempDir Path dir) throws IOException {
        assertExpected(ClientConfigFiles.read(write(dir, name, JSON), registry));
    }

    @Test
    void yamlContentInAJsonFileIsRejected(@TempDir Path dir) throws IOException {
        Path file = write(dir, "utcp.json", YAML);

        assertThatThrownBy(() -> ClientConfigFiles.read(file, registry)).isInstanceOf(
                UtcpSerializerValidationException.class).hasMessageStartingWith("Invalid JSON");
    }

    @Test
    void invalidConfigurationReportsTheField(@TempDir Path dir) throws IOException {
        Path file = write(dir, "utcp.yaml", "manual_call_templates:\n  - call_template_type: grpc\n");

        assertThatThrownBy(() -> ClientConfigFiles.read(file, registry)).hasMessageStartingWith(
                "manual_call_templates[0].call_template_type has the unknown value 'grpc'");
    }

    @Test
    void missingFileIsReported(@TempDir Path dir) {
        Path file = dir.resolve("absent.json");

        assertThatThrownBy(() -> ClientConfigFiles.read(file, registry)).isInstanceOf(UtcpException.class)
                .hasMessageContaining("absent.json").hasCauseInstanceOf(IOException.class);
    }

    @Test
    void rootPathWithoutFileNameIsReadAsJsonAndFails() {
        Path root = Path.of("/");

        assertThatThrownBy(() -> ClientConfigFiles.read(root, registry)).isInstanceOf(UtcpException.class);
    }
}
