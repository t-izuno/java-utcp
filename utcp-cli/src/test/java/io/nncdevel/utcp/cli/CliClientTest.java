package io.nncdevel.utcp.cli;

import static org.assertj.core.api.Assertions.assertThat;

import io.nncdevel.utcp.Utcp;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

/** Registers and calls a cli manual through a {@link UtcpClient}, with the client's variable substitution. */
@DisabledOnOs(OS.WINDOWS)
class CliClientTest {

    private static final String TOOL_TEMPLATE = "{\"call_template_type\":\"cli\",\"commands\":["
            + "{\"command\":\"echo UTCP_ARG_word_UTCP_END\"},"
            + "{\"command\":\"echo \\\"$CMD_0_OUTPUT $HOME ${GREETING}\\\"\"}],"
            + "\"env_vars\":{\"HOME\":\"${TEST_HOME}\",\"GREETING\":\"$TEST_GREETING\"}}";

    @TempDir
    Path dir;

    @Test
    void commandsKeepTheirShellVariablesWhileEnvVarsAreSubstituted() throws Exception {
        Path manual = Files.writeString(dir.resolve("manual.json"), "{\"tools\":[{\"name\":\"say\","
                + "\"tool_call_template\":" + TOOL_TEMPLATE + "}]}");
        UtcpRegistry registry = UtcpRegistry.fromServiceLoader(getClass().getClassLoader());
        Map<String, Object> config = Map.of("variables", Map.of("shell_TEST_HOME", "/home/test",
                "shell_TEST_GREETING", "hello"));

        try (UtcpClient client = Utcp.createClient(dir, registry.configFromMap(config), registry)) {
            RegisterManualResult result = client.registerManual(registry.callTemplateFromMap(Map.of("name", "shell",
                    "call_template_type", "cli", "commands", List.of(Map.of("command", "cat \"" + manual
                            + "\" # $NOT_A_UTCP_VARIABLE")))));

            assertThat(result.errors()).isEmpty();
            assertThat(client.callTool("shell.say", Map.of("word", "hi"))).isEqualTo("hi /home/test hello");
            assertThat(client.getRequiredVariablesForRegisteredTool("shell.say")).containsExactlyInAnyOrder(
                    "shell_TEST_HOME", "shell_TEST_GREETING");
        }
    }
}
