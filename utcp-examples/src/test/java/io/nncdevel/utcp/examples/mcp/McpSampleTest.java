package io.nncdevel.utcp.examples.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.examples.environment.SampleFixture;
import io.nncdevel.utcp.examples.stub.OpenWeatherStubServer.RecordedRequest;
import io.nncdevel.utcp.examples.weather.WeatherReport;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.mcp.McpServerConfig;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Starts the MCP server as a child process over stdio, as the sample does. */
class McpSampleTest {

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
    void registersTheToolsOfTheServerUnderTheServerName() {
        try (UtcpClient client = McpSample.connect(fixture.rootDir(), Map.of())) {
            assertThat(client.searchTools("", 0)).extracting(Tool::name).containsExactlyInAnyOrder(
                    "openweather.weather.direct_geocoding", "openweather.weather.reverse_geocoding",
                    "openweather.weather.current_weather", "openweather.weather.forecast");
        }
    }

    @Test
    void looksUpTheWeatherThroughTheServer() {
        try (UtcpClient client = McpSample.connect(fixture.rootDir(), Map.of())) {
            WeatherReport report = McpSample.lookUp(client, "London");

            assertThat(report.place()).isEqualTo("London");
            assertThat(report.description()).isEqualTo("broken clouds");
            assertThat(report.forecast()).isNotEmpty();
        }
        assertThat(fixture.stub().requests()).extracting(RecordedRequest::path).containsExactly("/geo/1.0/direct",
                "/data/2.5/weather", "/data/2.5/forecast");
        assertThat(fixture.stub().requests()).allSatisfy(request -> assertThat(request.parameter("appid")).hasValue(
                SampleFixture.API_KEY));
    }

    @Test
    void anApiErrorFailsTheToolCall() {
        try (UtcpClient client = McpSample.connect(fixture.rootDir(), SampleFixture.wrongApiKey())) {
            assertThatThrownBy(() -> McpSample.lookUp(client, "Tokyo")).isInstanceOf(UtcpException.class)
                    .hasMessageContaining("Invalid API key");
        }
    }

    @Test
    void theApiKeyReachesTheServerThroughItsEnvironmentOnly() {
        McpServerConfig server = McpSample.manualCallTemplate().mcpServers().get(McpSample.SERVER_NAME);

        assertThat(server).isInstanceOfSatisfying(McpServerConfig.Stdio.class, stdio -> {
            assertThat(stdio.env()).containsEntry("OPENWEATHER_API_KEY", "${API_KEY}").containsEntry(
                    "OPENWEATHER_BASE_URL", "${BASE_URL}");
            assertThat(stdio.args()).last().isEqualTo(OpenWeatherMcpServer.class.getName());
            assertThat(String.join(" ", stdio.args())).doesNotContain("API_KEY");
        });
    }
}
