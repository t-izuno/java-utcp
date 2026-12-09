package io.nncdevel.utcp.examples.support;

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
    void rootDirIsTheWorkingDirectoryWhenItHoldsTheDefinitions() throws IOException {
        Files.createDirectory(tempDir.resolve(SampleSetup.DEFINITIONS_DIRECTORY));

        assertThat(SampleSetup.rootDir(tempDir)).isEqualTo(tempDir.toAbsolutePath().normalize());
    }

    @Test
    void rootDirIsTheModuleDirectoryWhenStartedInTheRepositoryRoot() throws IOException {
        Path module = Files.createDirectories(tempDir.resolve("utcp-examples").resolve(
                SampleSetup.DEFINITIONS_DIRECTORY)).getParent();

        assertThat(SampleSetup.rootDir(tempDir)).isEqualTo(module.toAbsolutePath().normalize());
    }

    @Test
    void rootDirFailsWithoutDefinitions() {
        assertThatThrownBy(() -> SampleSetup.rootDir(tempDir)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("repository root");
    }

    @Test
    void rootDirOfTheTestsIsTheModuleDirectory() {
        assertThat(SampleSetup.rootDir().resolve(SampleSetup.MANUAL_FILE)).isRegularFile();
        assertThat(SampleSetup.rootDir().resolve(SampleSetup.OPENAPI_FILE)).isRegularFile();
    }

    @Test
    void placeNameIsTheFirstArgumentOrTokyo() {
        assertThat(SampleSetup.placeName(new String[0])).isEqualTo(SampleSetup.DEFAULT_PLACE_NAME);
        assertThat(SampleSetup.placeName(new String[]{"London,GB", "ignored"})).isEqualTo("London,GB");
    }

    @Test
    void configReadsTheEnvFileOfTheRootDirectory() {
        var config = SampleSetup.config(Map.of("a", "b"), List.of(Map.of("tool_post_processor_type",
                "limit_strings", "limit", 10)));

        assertThat(config.variables()).containsEntry("a", "b");
        assertThat(config.loadVariablesFrom()).hasSize(1);
        assertThat(config.postProcessing()).hasSize(1);
    }

    @Test
    void createClientFailsWhenTheManualCannotBeRegistered() {
        var template = new FileCallTemplate(SampleSetup.MANUAL_NAME, "missing.json");

        assertThatThrownBy(() -> SampleSetup.createClient(tempDir, SampleSetup.config(Map.of(), List.of()),
                template)).isInstanceOf(IllegalStateException.class).hasMessageContaining("Cannot register");
    }
}
