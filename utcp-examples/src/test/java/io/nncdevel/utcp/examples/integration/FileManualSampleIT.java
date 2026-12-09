package io.nncdevel.utcp.examples.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.examples.environment.SampleFixture;
import io.nncdevel.utcp.examples.environment.SampleSetup;
import io.nncdevel.utcp.examples.manual.FileManualSample;
import io.nncdevel.utcp.examples.stub.OpenWeatherStubServer.RecordedRequest;
import io.nncdevel.utcp.examples.weather.WeatherLookup;
import io.nncdevel.utcp.examples.weather.WeatherReport;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.exception.UtcpVariableNotFoundException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileManualSampleIT {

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
    void looksUpTheWeatherWithTheHttpToolsOfTheManual() {
        try (UtcpClient client = FileManualSample.connect(fixture.rootDir(), Map.of())) {
            WeatherReport report = FileManualSample.lookUp(client, "London,GB");

            assertThat(report.place()).isEqualTo("London");
            assertThat(report.country()).isEqualTo("GB");
            assertThat(report.description()).isEqualTo("broken clouds");
            assertThat(report.temperature()).isEqualTo(9.2);
            assertThat(report.humidity()).isEqualTo(81);
            assertThat(report.forecast()).hasSize(WeatherLookup.FORECAST_STEPS);
        }
        List<RecordedRequest> requests = fixture.stub().requests();
        assertThat(requests).extracting(RecordedRequest::path).containsExactly("/geo/1.0/direct",
                "/data/2.5/weather", "/data/2.5/forecast");
        assertThat(requests).allSatisfy(request -> assertThat(request.parameter("appid")).hasValue(
                SampleFixture.API_KEY));
        assertThat(requests.get(0).parameter("q")).hasValue("London,GB");
        assertThat(requests.get(1).parameter("units")).hasValue("metric");
        assertThat(requests.get(2).parameter("cnt")).hasValue(String.valueOf(WeatherLookup.FORECAST_STEPS));
    }

    @Test
    void looksUpTheWeatherByCoordinatesWithReverseGeocoding() {
        try (UtcpClient client = FileManualSample.connect(fixture.rootDir(), Map.of())) {
            WeatherReport report = new WeatherLookup(client, "openweather.").byCoordinates(35.7, 139.7);

            assertThat(report.place()).isEqualTo("Tokyo");
            assertThat(report.lat()).isEqualTo(35.7);
        }
        assertThat(fixture.stub().requests().get(0).path()).isEqualTo("/geo/1.0/reverse");
    }

    @Test
    void registersAllFourToolsAndFindsTheWeatherToolsBySearch() {
        try (UtcpClient client = FileManualSample.connect(fixture.rootDir(), Map.of())) {
            List<String> found = client.searchTools("weather forecast", 0).stream().map(Tool::name).toList();

            assertThat(found).contains("openweather.current_weather", "openweather.forecast");
            assertThat(client.searchTools("", 0)).extracting(Tool::name).containsExactlyInAnyOrder(
                    "openweather.direct_geocoding", "openweather.reverse_geocoding", "openweather.current_weather",
                    "openweather.forecast");
        }
    }

    @Test
    void thePostProcessorRemovesLocalNamesFromGeocodingResultsOnly() {
        try (UtcpClient client = FileManualSample.connect(fixture.rootDir(), Map.of())) {
            Object places = client.callTool("openweather.direct_geocoding", Map.of("q", "Tokyo"));

            assertThat(places).asInstanceOf(InstanceOfAssertFactories.LIST).singleElement()
                    .asInstanceOf(InstanceOfAssertFactories.MAP).containsKey("lat")
                    .doesNotContainKey("local_names");
        }
    }

    @Test
    void configVariablesTakePrecedenceOverTheEnvFile() {
        try (UtcpClient client = FileManualSample.connect(fixture.rootDir(), SampleFixture.wrongApiKey())) {
            assertThatThrownBy(() -> FileManualSample.lookUp(client, "Tokyo")).isInstanceOf(UtcpException.class)
                    .hasMessageContaining("401");
        }
    }

    @Test
    void aMissingVariableIsReportedByItsNamespacedName() throws IOException {
        Files.delete(fixture.rootDir().resolve(SampleSetup.ENV_FILE));

        try (UtcpClient client = FileManualSample.connect(fixture.rootDir(), Map.of(SampleSetup.API_KEY_VARIABLE,
                "k"))) {
            assertThatThrownBy(() -> FileManualSample.lookUp(client, "Tokyo")).isInstanceOf(
                    UtcpVariableNotFoundException.class).hasMessageContaining(SampleSetup.BASE_URL_VARIABLE);
        }
    }
}
