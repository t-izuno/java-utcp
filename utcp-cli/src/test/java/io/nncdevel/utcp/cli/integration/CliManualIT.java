package io.nncdevel.utcp.cli.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.Utcp;
import io.nncdevel.utcp.cli.CliCallTemplate;
import io.nncdevel.utcp.cli.CliCommunicationProtocol;
import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

/**
 * Discovers a manual by running a command, searches its tools, and calls them as real Bash processes that run a script
 * in a temporary directory, through the public API only.
 */
@DisabledOnOs(OS.WINDOWS)
class CliManualIT {

    private static final String SCRIPT = """
            #!/usr/bin/env bash
            if [ "$1" = "Atlantis" ]; then
              echo "unknown city: $1" >&2
              exit 2
            fi
            printf '{"city": "%s", "sky": "clear", "key": "%s"}\\n' "$1" "$WEATHER_KEY"
            """;

    @TempDir
    Path rootDir;

    private UtcpRegistry registry;

    @BeforeEach
    void writeFiles() throws IOException {
        registry = UtcpRegistry.fromServiceLoader(getClass().getClassLoader());
        Files.writeString(rootDir.resolve("weather.sh"), SCRIPT);
        Files.writeString(rootDir.resolve("manual.json"), manual());
    }

    private String manual() {
        String workingDir = registry.jsonCodec().writeJson(rootDir.toString());
        return """
                {
                  "utcp_version": "1.0.1",
                  "manual_version": "1.0.0",
                  "tools": [
                    {
                      "name": "get_weather",
                      "description": "Current weather forecast for a city",
                      "tags": ["weather"],
                      "inputs": {"type": "object", "properties": {"city": {"type": "string"}}},
                      "tool_call_template": {
                        "call_template_type": "cli",
                        "commands": [{"command": "bash weather.sh UTCP_ARG_city_UTCP_END"}],
                        "env_vars": {"WEATHER_KEY": "${API_KEY}"},
                        "working_dir": %1$s
                      }
                    },
                    {
                      "name": "list_files",
                      "description": "Lists the files of the working directory with a header",
                      "tags": ["files"],
                      "tool_call_template": {
                        "call_template_type": "cli",
                        "commands": [
                          {"command": "echo files:", "append_to_final_output": true},
                          {"command": "ls"},
                          {"command": "echo \\"$CMD_1_OUTPUT\\" | wc -l | tr -d ' '"}
                        ],
                        "working_dir": %1$s
                      }
                    }
                  ]
                }
                """.formatted(workingDir);
    }

    private Map<String, Object> config() {
        return Map.of("variables", Map.of("weather_API_KEY", "key-123"), "manual_call_templates", List.of(Map.of(
                "name", "weather", "call_template_type", "cli", "commands", List.of(Map.of("command",
                        "cat manual.json")),
                "working_dir", rootDir.toString())));
    }

    @Test
    void discoversManualAndCallsToolWithArgumentsAndEnvVars() {
        try (UtcpClient client = Utcp.createClient(rootDir, config())) {
            assertThat(client.searchTools("forecast", 1)).extracting(Tool::name).containsExactly(
                    "weather.get_weather");
            assertThat(client.getRequiredVariablesForRegisteredTool("weather.get_weather")).containsExactly(
                    "weather_API_KEY");

            Object weather = client.callTool("weather.get_weather", Map.of("city", "New York; rm -rf /"));

            assertThat(weather).isEqualTo(Map.of("city", "New York; rm -rf /", "sky", "clear", "key", "key-123"));
            try (ToolStream stream = client.callToolStreaming("weather.get_weather", Map.of("city", "Kyoto"))) {
                assertThat(stream).toIterable().containsExactly(Map.of("city", "Kyoto", "sky", "clear", "key",
                        "key-123"));
            }
        }
    }

    @Test
    void joinsTheOutputOfTheAppendedSteps() {
        try (UtcpClient client = Utcp.createClient(rootDir, config())) {
            assertThat(client.callTool("weather.list_files", Map.of())).isEqualTo("files:\n2");
        }
    }

    @Test
    void returnsStandardErrorOfAFailedCommand() {
        try (UtcpClient client = Utcp.createClient(rootDir, config())) {
            assertThat(client.callTool("weather.get_weather", Map.of("city", "Atlantis"))).isEqualTo(
                    "unknown city: Atlantis");
        }
    }

    @Test
    void registersManualAfterCreationAndDeregistersIt() {
        try (UtcpClient client = Utcp.createClient(rootDir, Map.of("variables", Map.of("weather__cli_API_KEY",
                "key-456")))) {
            RegisterManualResult result = client.registerManual(registry.callTemplateFromMap(Map.of("name",
                    "weather-cli", "call_template_type", "cli", "commands", List.of(Map.of("command",
                            "cat manual.json")),
                    "working_dir", rootDir.toString())));

            assertThat(result.success()).isTrue();
            assertThat(result.manual().tools()).extracting(Tool::name).containsExactly("weather_cli.get_weather",
                    "weather_cli.list_files");
            assertThat(client.callTool("weather_cli.get_weather", Map.of("city", "Osaka"))).isEqualTo(Map.of(
                    "city", "Osaka", "sky", "clear", "key", "key-456"));

            assertThat(client.deregisterManual("weather-cli")).isTrue();
            assertThat(client.searchTools("forecast", 10)).isEmpty();
            assertThatThrownBy(() -> client.callTool("weather_cli.get_weather", Map.of("city", "Osaka")))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void reportsFailingAndSilentDiscoveryAsFailedRegistrations() {
        try (UtcpClient client = Utcp.createClient(rootDir, Map.of())) {
            List<RegisterManualResult> results = client.registerManuals(List.of(discovery("failing",
                    "echo no manual here >&2; exit 3"), discovery("silent", "true"),
                    discovery("garbage",
                            "echo '{not json'")));

            assertThat(results).extracting(RegisterManualResult::success).containsExactly(false, false, false);
            assertThat(results.get(0).errors()).singleElement().asString().contains("exited with code 3",
                    "no manual here");
            assertThat(results.get(1).errors()).singleElement().asString().contains("wrote no output");
            assertThat(results.get(2).errors()).singleElement().asString().contains(
                    "Cannot read the manual of 'garbage'");
            assertThat(client.searchTools("forecast", 10)).isEmpty();
        }
    }

    @Test
    void reportsMissingWorkingDirectoryWhenCalled() throws IOException {
        Files.writeString(rootDir.resolve("manual.json"), manual().replace(registry.jsonCodec().writeJson(rootDir
                .toString()), registry.jsonCodec().writeJson(rootDir.resolve("missing").toString())));

        try (UtcpClient client = Utcp.createClient(rootDir, config())) {
            assertThatThrownBy(() -> client.callTool("weather.get_weather", Map.of("city", "Nara"))).isInstanceOf(
                    UtcpException.class).hasMessageContaining("does not exist or is not a directory");
        }
    }

    @Test
    void stopsCommandThatRunsLongerThanTheTimeout() {
        registry.registerCommunicationProtocol(CliCallTemplate.TYPE, new CliCommunicationProtocol(registry, Duration
                .ofMillis(500), 1024), true);

        try (UtcpClient client = Utcp.createClient(rootDir, registry.configFromMap(Map.of()), registry)) {
            client.registerManual(discovery("slow", "printf '%s' '{\"tools\": [{\"name\": \"wait\", \"description\":"
                    + " \"Waits\", \"tool_call_template\": {\"call_template_type\": \"cli\", \"commands\":"
                    + " [{\"command\": \"sleep 30\"}]}}]}'"));

            assertThatThrownBy(() -> client.callTool("slow.wait", Map.of())).isInstanceOf(UtcpException.class)
                    .hasMessageContaining("timed out after 500 ms");
        }
    }

    @Test
    void refusesOutputLargerThanTheLimit() {
        registry.registerCommunicationProtocol(CliCallTemplate.TYPE, new CliCommunicationProtocol(registry, Duration
                .ofSeconds(30), 1024), true);

        try (UtcpClient client = Utcp.createClient(rootDir, registry.configFromMap(Map.of()), registry)) {
            client.registerManual(discovery("noisy", "printf '%s' '{\"tools\": [{\"name\": \"flood\", \"description\":"
                    + " \"Floods\", \"tool_call_template\": {\"call_template_type\": \"cli\", \"commands\":"
                    + " [{\"command\": \"head -c 4096 /dev/zero\"}]}}]}'"));

            assertThatThrownBy(() -> client.callTool("noisy.flood", Map.of())).isInstanceOf(UtcpException.class)
                    .hasMessageContaining("exceeded 1024 bytes");
        }
    }

    private CliCallTemplate discovery(String name, String command) {
        return (CliCallTemplate) registry.callTemplateFromMap(Map.of("name", name, "call_template_type", "cli",
                "commands", List.of(Map.of("command", command)), "working_dir", rootDir.toString()));
    }
}
