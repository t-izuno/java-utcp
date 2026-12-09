package io.nncdevel.utcp.examples.manual;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.examples.environment.SampleFixture;
import io.nncdevel.utcp.examples.stub.OpenWeatherStubServer.RecordedRequest;
import io.nncdevel.utcp.examples.weather.WeatherReport;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TextManualSampleTest {

    @TempDir
    Path tempDir;

    private SampleFixture fixture;

    @BeforeEach
    void start() {
        fixture = SampleFixture.start(tempDir);
    }

    @AfterEach
    void stop() {
        fixture.close();
    }

    @Test
    void looksUpTheWeatherWithTheManualGivenAsText() {
        String manual = TextManualSample.readManual(fixture.rootDir());

        try (UtcpClient client = TextManualSample.connect(fixture.rootDir(), Map.of(), manual)) {
            WeatherReport report = TextManualSample.lookUp(client, "New York");

            assertThat(report.place()).isEqualTo("New York");
            assertThat(report.description()).isEqualTo("light rain");
            assertThat(report.forecast()).isNotEmpty();
        }
        assertThat(fixture.stub().requests()).extracting(RecordedRequest::path).containsExactly("/geo/1.0/direct",
                "/data/2.5/weather", "/data/2.5/forecast");
    }

    @Test
    void anInvalidManualIsNotRegistered() {
        assertThatThrownBy(() -> TextManualSample.connect(fixture.rootDir(), Map.of(), "{\"tools\": 1}"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("Cannot register");
    }

    @Test
    void readManualFailsForAMissingFile() {
        assertThatThrownBy(() -> TextManualSample.readManual(tempDir.resolve("nowhere")))
                .isInstanceOf(UncheckedIOException.class);
    }
}
