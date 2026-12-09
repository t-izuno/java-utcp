package io.nncdevel.utcp.examples.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.examples.cli.CliSample;
import io.nncdevel.utcp.examples.environment.SampleFixture;
import io.nncdevel.utcp.examples.stub.OpenWeatherStubServer.RecordedRequest;
import io.nncdevel.utcp.examples.weather.WeatherReport;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

/** Runs the command as child processes through Bash, as the sample does; the sample targets Unix-like systems. */
@DisabledOnOs(OS.WINDOWS)
class CliSampleIT {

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
    void discoversTheToolsByRunningTheCommand() {
        try (UtcpClient client = CliSample.connect(fixture.rootDir(), Map.of())) {
            assertThat(client.searchTools("", 0)).extracting(Tool::name).containsExactlyInAnyOrder(
                    "openweather.direct_geocoding", "openweather.reverse_geocoding", "openweather.current_weather",
                    "openweather.forecast");
        }
        assertThat(fixture.stub().requests()).isEmpty();
    }

    @Test
    void looksUpTheWeatherThroughTheCommand() {
        try (UtcpClient client = CliSample.connect(fixture.rootDir(), Map.of())) {
            WeatherReport report = CliSample.lookUp(client, "東京");

            assertThat(report.place()).isEqualTo("Tokyo");
            assertThat(report.description()).isEqualTo("clear sky");
            assertThat(report.forecast()).isNotEmpty();
        }
        assertThat(fixture.stub().requests()).extracting(RecordedRequest::path).containsExactly("/geo/1.0/direct",
                "/data/2.5/weather", "/data/2.5/forecast");
        assertThat(fixture.stub().requests().get(0).parameter("q")).hasValue("東京");
        assertThat(fixture.stub().requests()).allSatisfy(request -> assertThat(request.parameter("appid")).hasValue(
                SampleFixture.API_KEY));
    }

    @Test
    void argumentsAreNeverParsedAsShellSyntax() {
        try (UtcpClient client = CliSample.connect(fixture.rootDir(), Map.of())) {
            Object places = client.callTool("openweather.direct_geocoding", Map.of("q", "x\"; touch pwned; '$(id)",
                    "limit", 1));

            assertThat(places).isEqualTo(java.util.List.of());
        }
        assertThat(fixture.stub().requests().get(0).parameter("q")).hasValue("x\"; touch pwned; '$(id)");
        assertThat(tempDir.resolve("pwned")).doesNotExist();
    }

    @Test
    void anApiErrorIsReturnedAsTheCommandsStandardError() {
        try (UtcpClient client = CliSample.connect(fixture.rootDir(), SampleFixture.wrongApiKey())) {
            assertThatThrownBy(() -> CliSample.lookUp(client, "Tokyo")).isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Invalid API key");
        }
    }
}
