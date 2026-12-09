package io.nncdevel.utcp.examples.weather;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.data.UtcpClientConfig;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** Covers the results a broken tool may return; the samples' tests cover the normal results against the stub. */
class WeatherLookupTest {

    private static final Map<String, Object> PLACE = Map.of("name", "Tokyo", "lat", 35.6895, "lon", 139.6917);
    private static final Map<String, Object> CURRENT = Map.of("weather", List.of(Map.of("description", "clear sky")),
            "main", Map.of("temp", 18.5, "humidity", 60));
    private static final Map<String, Object> FORECAST = Map.of("list", List.of(Map.of("dt_txt",
            "2026-01-01 00:00:00", "weather", List.of(), "main", Map.of("temp", 17))));

    @Test
    void byPlaceNameCallsTheToolsWithThePrefix() {
        var client = new CannedClient(Map.of("p.direct_geocoding", List.of(PLACE), "p.current_weather", CURRENT,
                "p.forecast", FORECAST));

        WeatherReport report = new WeatherLookup(client, "p.").byPlaceName("Tokyo");

        assertThat(report.place()).isEqualTo("Tokyo");
        assertThat(report.country()).isEmpty();
        assertThat(report.description()).isEqualTo("clear sky");
        assertThat(report.forecast()).singleElement().satisfies(step -> {
            assertThat(step.description()).isEmpty();
            assertThat(step.temperature()).isEqualTo(17.0);
        });
        assertThat(client.calls).containsExactly("p.direct_geocoding", "p.current_weather", "p.forecast");
        assertThat(client.arguments.get("p.forecast")).containsEntry("units", "metric").containsEntry("cnt",
                WeatherLookup.FORECAST_STEPS);
    }

    @Test
    void anUnknownPlaceIsAnIllegalArgument() {
        var client = new CannedClient(Map.of("p.direct_geocoding", List.of()));

        assertThatThrownBy(() -> new WeatherLookup(client, "p.").byPlaceName("Atlantis"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Atlantis");
    }

    @Test
    void noPlaceNearCoordinatesIsAnIllegalArgument() {
        var client = new CannedClient(Map.of("p.reverse_geocoding", List.of()));

        assertThatThrownBy(() -> new WeatherLookup(client, "p.").byCoordinates(0, 0))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("No place is near");
    }

    @Test
    void anErrorTextInsteadOfJsonIsReported() {
        var client = new CannedClient(Map.of("p.direct_geocoding", "x".repeat(400)));

        assertThatThrownBy(() -> new WeatherLookup(client, "p.").byPlaceName("Tokyo"))
                .isInstanceOf(IllegalStateException.class).hasMessageStartingWith("Unexpected geocoding result: xxx")
                .hasMessageEndingWith("...");
    }

    @Test
    void wrongFieldTypesAreReported() {
        var noName = new CannedClient(Map.of("p.direct_geocoding", List.of(Map.of("lat", 1, "lon", 2)),
                "p.current_weather", CURRENT, "p.forecast", FORECAST));
        var textLatitude = new CannedClient(Map.of("p.direct_geocoding", List.of(Map.of("lat", "1"))));
        var entryNotObject = new CannedClient(Map.of("p.direct_geocoding", List.of("Tokyo")));

        assertThatThrownBy(() -> new WeatherLookup(noName, "p.").byPlaceName("x"))
                .isInstanceOf(IllegalStateException.class).hasMessage("Unexpected name result: null");
        assertThatThrownBy(() -> new WeatherLookup(textLatitude, "p.").byPlaceName("x"))
                .isInstanceOf(IllegalStateException.class).hasMessage("Unexpected lat result: 1");
        assertThatThrownBy(() -> new WeatherLookup(entryNotObject, "p.").byPlaceName("x"))
                .isInstanceOf(IllegalStateException.class).hasMessage("Unexpected geocoding result: Tokyo");
    }

    /** Returns canned results by tool name and records the calls. */
    private static final class CannedClient implements UtcpClient {

        private final Map<String, Object> results;
        private final List<String> calls = new ArrayList<>();
        private final Map<String, Map<String, Object>> arguments = new HashMap<>();

        CannedClient(Map<String, Object> results) {
            this.results = results;
        }

        @Override
        public @Nullable Object callTool(String toolName, Map<String, ?> toolArgs) {
            calls.add(toolName);
            arguments.put(toolName, new HashMap<>(toolArgs));
            return results.get(toolName);
        }

        @Override
        public UtcpClientConfig config() {
            return UtcpClientConfig.defaults();
        }

        @Override
        public Path rootDir() {
            return Path.of("");
        }

        @Override
        public RegisterManualResult registerManual(CallTemplate manualCallTemplate) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<RegisterManualResult> registerManuals(List<? extends CallTemplate> manualCallTemplates) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean deregisterManual(String manualName) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ToolStream callToolStreaming(String toolName, Map<String, ?> toolArgs) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<Tool> searchTools(String query, int limit, @Nullable List<String> anyOfTagsRequired) {
            return List.of();
        }

        @Override
        public List<String> getRequiredVariablesForManualAndTools(CallTemplate manualCallTemplate) {
            return List.of();
        }

        @Override
        public List<String> getRequiredVariablesForRegisteredTool(String toolName) {
            return List.of();
        }

        @Override
        public void close() {
            // Nothing to close.
        }
    }
}
