package io.nncdevel.utcp;

import static io.nncdevel.utcp.testsupport.TestTools.tool;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.data.UtcpClientConfig;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.exception.UtcpSerializerValidationException;
import io.nncdevel.utcp.registry.UtcpRegistry;
import io.nncdevel.utcp.testsupport.FakeProtocol;
import io.nncdevel.utcp.testsupport.TestCallTemplate;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class UtcpTest {

    @TempDir
    Path root;

    @Test
    void createsAClientWithTheGivenRegistryAndRegistersTheConfiguredManuals() {
        UtcpRegistry registry = TestCallTemplate.registry("test");
        registry.registerCommunicationProtocol("test", new FakeProtocol().manual("weather", tool("now")), false);
        UtcpClientConfig config = UtcpClientConfig.builder().manualCallTemplate(TestCallTemplate.of("weather", "test",
                null)).build();

        try (UtcpClient client = Utcp.createClient(root, config, registry)) {
            assertThat(client.searchTools("", 0)).extracting(Tool::name).containsExactly("weather.now");
        }
    }

    @Test
    void createsAClientWithTheDefaultRegistry() {
        try (UtcpClient client = Utcp.createClient(root, UtcpClientConfig.defaults())) {
            assertThat(client.searchTools("", 0)).isEmpty();
        }
    }

    @Test
    void readsTheConfigurationFromAJsonObject() {
        Map<String, Object> config = Map.of("variables", Map.of("A", "1"), "post_processing", List.of(Map.of(
                "tool_post_processor_type", "limit_strings", "limit", 5)));

        try (UtcpClient client = Utcp.createClient(root, config)) {
            assertThat(client.config().variables()).containsEntry("A", "1");
            assertThat(client.config().postProcessing()).hasSize(1);
        }
    }

    @Test
    void readsAJsonConfigurationFile() throws IOException {
        Path file = Files.writeString(root.resolve("utcp.json"), "{\"variables\": {\"A\": \"json\"}}",
                StandardCharsets.UTF_8);

        try (UtcpClient client = Utcp.createClient(root, file)) {
            assertThat(client.config().variables()).containsEntry("A", "json");
        }
    }

    @Test
    void readsAYamlConfigurationFile() throws IOException {
        Path file = Files.writeString(root.resolve("utcp.yml"), "variables:\n  A: yaml\n", StandardCharsets.UTF_8);

        try (UtcpClient client = Utcp.createClient(root, file)) {
            assertThat(client.config().variables()).containsEntry("A", "yaml");
        }
    }

    @Test
    void missingConfigurationFileIsReported() {
        Path missing = root.resolve("absent.json");

        assertThatThrownBy(() -> Utcp.createClient(root, missing)).isInstanceOf(UtcpException.class)
                .hasMessageContaining("absent.json");
    }

    @Test
    void unknownPostProcessorTypeIsRejected() {
        Map<String, Object> config = Map.of("post_processing", List.of(Map.of("tool_post_processor_type",
                "no_such_type")));

        assertThatThrownBy(() -> Utcp.createClient(root, config)).isInstanceOf(
                UtcpSerializerValidationException.class).hasMessageContaining("no_such_type");
    }
}
