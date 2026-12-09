package io.nncdevel.utcp.examples.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import io.nncdevel.utcp.mcp.McpServerConfig;
import org.junit.jupiter.api.Test;

class McpSampleTest {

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
