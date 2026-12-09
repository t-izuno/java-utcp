package io.nncdevel.utcp.examples.manual;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.UncheckedIOException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TextManualSampleTest {

    @TempDir
    Path tempDir;

    @Test
    void readManualFailsForAMissingFile() {
        assertThatThrownBy(() -> TextManualSample.readManual(tempDir.resolve("nowhere")))
                .isInstanceOf(UncheckedIOException.class);
    }
}
