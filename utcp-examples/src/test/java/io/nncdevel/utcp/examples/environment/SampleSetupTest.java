package io.nncdevel.utcp.examples.environment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.file.FileCallTemplate;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SampleSetupTest {

    @TempDir
    Path tempDir;

    @Test
    void rootDir_withDefinitionsInTheWorkingDirectory_isTheWorkingDirectory() throws IOException {
        Files.createDirectory(tempDir.resolve(SampleSetup.DEFINITIONS_DIRECTORY));

        assertThat(SampleSetup.rootDir(tempDir)).isEqualTo(tempDir.toAbsolutePath().normalize());
    }

    @Test
    void rootDir_startedInTheRepositoryRoot_isTheModuleDirectory() throws IOException {
        Path module = Files.createDirectories(tempDir.resolve("utcp-examples").resolve(
                SampleSetup.DEFINITIONS_DIRECTORY)).getParent();

        assertThat(SampleSetup.rootDir(tempDir)).isEqualTo(module.toAbsolutePath().normalize());
    }

    @Test
    void rootDir_withoutDefinitions_fails() {
        assertThatThrownBy(() -> SampleSetup.rootDir(tempDir)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("repository root");
    }

    @Test
    void rootDir_ofTheTests_holdsTheDefinitionFiles() {
        assertThat(SampleSetup.rootDir().resolve(SampleSetup.MANUAL_FILE)).isRegularFile();
        assertThat(SampleSetup.rootDir().resolve(SampleSetup.OPENAPI_FILE)).isRegularFile();
    }

    @Test
    void placeName_withoutArguments_isTokyo() {
        assertThat(SampleSetup.placeName(new String[0])).isEqualTo("Tokyo");
    }

    @Test
    void placeName_withArguments_isTheFirstOne() {
        assertThat(SampleSetup.placeName(new String[]{"London,GB", "ignored"})).isEqualTo("London,GB");
    }

    @Test
    void config_withVariablesAndPostProcessors_keepsThemAndReadsTheEnvFile() {
        var config = SampleSetup.config(Map.of("a", "b"), List.of(Map.of("tool_post_processor_type",
                "limit_strings", "limit", 10)));

        assertThat(config.variables()).containsEntry("a", "b");
        assertThat(config.loadVariablesFrom()).hasSize(1);
        assertThat(config.postProcessing()).hasSize(1);
    }

    @Test
    void createClient_withManualThatCannotBeRegistered_fails() {
        var template = new FileCallTemplate(SampleSetup.MANUAL_NAME, "missing.json");

        assertThatThrownBy(() -> SampleSetup.createClient(tempDir, SampleSetup.config(Map.of(), List.of()),
                template)).isInstanceOf(IllegalStateException.class).hasMessageContaining("Cannot register");
    }
}
