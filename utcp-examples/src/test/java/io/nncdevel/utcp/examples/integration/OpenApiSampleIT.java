package io.nncdevel.utcp.examples.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.examples.environment.SampleFixture;
import io.nncdevel.utcp.examples.environment.SampleSetup;
import io.nncdevel.utcp.examples.openapi.OpenApiSample;
import io.nncdevel.utcp.examples.stub.OpenWeatherStubServer.RecordedRequest;
import io.nncdevel.utcp.examples.weather.WeatherReport;
import io.nncdevel.utcp.exception.UtcpException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class OpenApiSampleIT {

    private static final String STUB_OPENAPI_FILE = SampleSetup.DEFINITIONS_DIRECTORY + "/stub-openapi.yaml";

    @TempDir
    Path tempDir;

    private SampleFixture fixture;

    @BeforeEach
    void start() throws IOException {
        fixture = SampleFixture.start(tempDir);
        // The description names the real server; a copy that names the stub keeps the test off the network.
        String description = Files.readString(fixture.rootDir().resolve(SampleSetup.OPENAPI_FILE),
                StandardCharsets.UTF_8);
        String server = "url: " + SampleSetup.OPENWEATHER_BASE_URL + "\n";
        assertThat(description).containsOnlyOnce(server);
        Files.writeString(fixture.rootDir().resolve(STUB_OPENAPI_FILE), description.replace(server, "url: "
                + fixture.stub().baseUrl() + "\n"), StandardCharsets.UTF_8);
    }

    @AfterEach
    void stop() {
        fixture.close();
    }

    @Test
    void convertsTheFourOperationsIntoToolsNamedAfterTheirOperationIds() {
        try (UtcpClient client = OpenApiSample.connect(fixture.rootDir(), Map.of(), STUB_OPENAPI_FILE)) {
            assertThat(client.searchTools("", 0)).extracting(Tool::name).containsExactlyInAnyOrder(
                    "openweather.direct_geocoding", "openweather.reverse_geocoding", "openweather.current_weather",
                    "openweather.forecast");
            Tool forecast = client.searchTools("forecast", 0).stream().filter(tool -> tool.name().equals(
                    "openweather.forecast")).findFirst().orElseThrow();
            assertThat(forecast.tags()).contains("weather");
            assertThat(forecast.inputs().toMap()).extractingByKey("required")
                    .asInstanceOf(InstanceOfAssertFactories.LIST).containsExactlyInAnyOrder(
                            "lat", "lon");
        }
    }

    @Test
    void looksUpTheWeatherWithTheConvertedTools() {
        try (UtcpClient client = OpenApiSample.connect(fixture.rootDir(), Map.of(), STUB_OPENAPI_FILE)) {
            WeatherReport report = OpenApiSample.lookUp(client, "Tokyo");

            assertThat(report.place()).isEqualTo("Tokyo");
            assertThat(report.description()).isEqualTo("clear sky");
        }
        assertThat(fixture.stub().requests()).extracting(RecordedRequest::path).containsExactly("/geo/1.0/direct",
                "/data/2.5/weather", "/data/2.5/forecast");
        assertThat(fixture.stub().requests()).allSatisfy(request -> assertThat(request.parameter("appid")).hasValue(
                SampleFixture.API_KEY));
    }

    @Test
    void theSecuritySchemeTakesTheApiKeyFromTheNamespacedVariable() {
        try (UtcpClient client = OpenApiSample.connect(fixture.rootDir(), SampleFixture.wrongApiKey(),
                STUB_OPENAPI_FILE)) {
            assertThatThrownBy(() -> OpenApiSample.lookUp(client, "Tokyo")).isInstanceOf(UtcpException.class)
                    .hasMessageContaining("401");
        }
    }

    @Test
    void theShippedDescriptionCallsTheRealApiOverHttps() {
        try (UtcpClient client = OpenApiSample.connect(fixture.rootDir(), Map.of(), SampleSetup.OPENAPI_FILE)) {
            Tool weather = client.searchTools("current", 0).stream().filter(tool -> tool.name().equals(
                    "openweather.current_weather")).findFirst().orElseThrow();
            assertThat(weather.toolCallTemplate().toString()).contains(SampleSetup.OPENWEATHER_BASE_URL
                    + "/data/2.5/weather");
        }
    }

    @Test
    void aDescriptionOutsideTheRootDirectoryIsRefused() {
        assertThatThrownBy(() -> OpenApiSample.connect(fixture.rootDir(), Map.of(), "../outside.yaml"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("Cannot register");
    }
}
