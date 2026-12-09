package io.nncdevel.utcp.examples.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema;
import io.nncdevel.utcp.examples.owm.OpenWeatherClient;
import io.nncdevel.utcp.examples.stub.OpenWeatherStubServer;
import io.nncdevel.utcp.examples.stub.RedirectingServer;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Calls the tool handlers in this JVM; {@link McpSampleTest} reaches them over stdio. */
class OpenWeatherMcpServerTest {

    private static final String KEY = "mcp-test-key";

    private OpenWeatherStubServer stub;

    @BeforeEach
    void start() {
        stub = new OpenWeatherStubServer(KEY);
        stub.start();
    }

    @AfterEach
    void stop() {
        stub.close();
    }

    @Test
    void declaresFourToolsWithTheirRequiredInputs() {
        List<SyncToolSpecification> tools = OpenWeatherMcpServer.tools(new OpenWeatherClient(stub.baseUrl(), KEY));

        assertThat(tools).extracting(tool -> tool.tool().name()).containsExactly("direct_geocoding",
                "reverse_geocoding", "current_weather", "forecast");
        assertThat(tools.get(3).tool().inputSchema()).containsEntry("required", List.of("lat", "lon"));
    }

    @Test
    void eachToolReturnsTheJsonResponseAsText() {
        Map<String, SyncToolSpecification> tools = byName(new OpenWeatherClient(stub.baseUrl(), KEY));

        assertThat(text(call(tools, "direct_geocoding", Map.of("q", "London", "limit", 1)))).contains(
                "\"name\":\"London\"");
        assertThat(text(call(tools, "reverse_geocoding", Map.of("lat", new BigDecimal("35.70"), "lon", 139.7))))
                .contains("\"name\":\"Tokyo\"");
        assertThat(text(call(tools, "current_weather", Map.of("lat", 40.7, "lon", -74.0, "units", "metric"))))
                .contains("\"name\":\"New York\"");
        assertThat(text(call(tools, "forecast", Map.of("lat", 51.5, "lon", -0.12, "cnt", 2)))).contains("\"cnt\":2");
        assertThat(stub.requests().get(1).parameter("lat")).hasValue("35.70");
        assertThat(stub.requests().get(3).query()).doesNotContainKey("units");
    }

    @Test
    void errorsAreToolResultsFlaggedAsErrors() {
        Map<String, SyncToolSpecification> wrongKey = byName(new OpenWeatherClient(stub.baseUrl(), "wrong"));
        Map<String, SyncToolSpecification> tools = byName(new OpenWeatherClient(stub.baseUrl(), KEY));
        Map<String, Object> missingLon = new HashMap<>();
        missingLon.put("lat", 1);

        McpSchema.CallToolResult unauthorized = call(wrongKey, "current_weather", Map.of("lat", 1, "lon", 2));
        McpSchema.CallToolResult missing = call(tools, "forecast", missingLon);
        McpSchema.CallToolResult noArguments = tools.get("direct_geocoding").callHandler().apply(null,
                McpSchema.CallToolRequest.builder("direct_geocoding").build());

        assertThat(unauthorized.isError()).isTrue();
        assertThat(text(unauthorized)).contains("401");
        assertThat(missing.isError()).isTrue();
        assertThat(text(missing)).isEqualTo("Missing argument 'lon'");
        assertThat(noArguments.isError()).isTrue();
        assertThat(text(noArguments)).isEqualTo("Missing argument 'q'");
    }

    @Test
    void toolCall_whenTheServerRedirectsOutsideTheTrustBoundary_isAToolResultFlaggedAsError() {
        try (RedirectingServer redirecting = RedirectingServer.redirectingTo("http://api.example.com/geo")) {
            Map<String, SyncToolSpecification> tools = byName(new OpenWeatherClient(redirecting.baseUrl(), KEY));

            McpSchema.CallToolResult result = call(tools, "direct_geocoding", Map.of("q", "Tokyo"));

            assertThat(result.isError()).isTrue();
            assertThat(text(result)).contains("not allowed");
        }
    }

    private static Map<String, SyncToolSpecification> byName(OpenWeatherClient client) {
        Map<String, SyncToolSpecification> tools = new HashMap<>();
        OpenWeatherMcpServer.tools(client).forEach(tool -> tools.put(tool.tool().name(), tool));
        return tools;
    }

    private static McpSchema.CallToolResult call(Map<String, SyncToolSpecification> tools, String name,
            Map<String, Object> arguments) {
        return tools.get(name).callHandler().apply(null,
                McpSchema.CallToolRequest.builder(name).arguments(arguments).build());
    }

    private static String text(McpSchema.CallToolResult result) {
        return ((McpSchema.TextContent) result.content().get(0)).text();
    }
}
