package io.nncdevel.utcp.cli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.exception.UtcpSerializerValidationException;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CliCallTemplateSerializerTest {

    private final UtcpRegistry registry = UtcpRegistry.of(new CliPlugin());

    @Test
    void readsAllFields() {
        CallTemplate template = registry.callTemplateFromMap(Map.of("name", "tools", "call_template_type", "cli",
                "commands", List.of(Map.of("command", "cd UTCP_ARG_dir_UTCP_END", "append_to_final_output", false),
                        Map.of("command", "ls")),
                "env_vars", Map.of("A", "1", "N", 2), "inherit_env_vars", List.of("PATH"), "working_dir", "/tmp",
                "allowed_communication_protocols", List.of("cli", "http")));

        assertThat(template).isEqualTo(new CliCallTemplate("tools", List.of(new CommandStep(
                "cd UTCP_ARG_dir_UTCP_END", false), CommandStep.of("ls")), Map.of("A", "1", "N", "2"), List.of(
                        "PATH"),
                "/tmp", List.of("cli", "http")));
        assertThat(template.auth()).isNull();
        assertThat(template.callTemplateType()).isEqualTo("cli");
    }

    @Test
    void roundTripKeepsAbsentAndEmptyInheritEnvVarsApart() {
        CliCallTemplate absent = CliCallTemplate.of("a", List.of(CommandStep.of("ls")));
        CliCallTemplate empty = new CliCallTemplate("e", List.of(CommandStep.of("ls")), null, List.of(), null, null);

        Map<String, Object> absentMap = registry.callTemplateToMap(absent);
        Map<String, Object> emptyMap = registry.callTemplateToMap(empty);

        assertThat(absentMap).doesNotContainKey("inherit_env_vars");
        assertThat(emptyMap).containsEntry("inherit_env_vars", List.of());
        assertThat(registry.callTemplateFromMap(absentMap)).isEqualTo(absent);
        assertThat(registry.callTemplateFromMap(emptyMap)).isEqualTo(empty);
    }

    @Test
    void roundTripKeepsAllFields() {
        CliCallTemplate template = new CliCallTemplate("t", List.of(new CommandStep("a", true), CommandStep.of("b")),
                Map.of("K", "V"), List.of("HOME"), "dir", List.of("cli"));

        Map<String, Object> map = registry.callTemplateToMap(template);

        assertThat(map).containsEntry("commands", List.of(Map.of("command", "a", "append_to_final_output", true),
                Map.of("command", "b")));
        assertThat(registry.callTemplateFromMap(map)).isEqualTo(template);
    }

    @Test
    void rejectsMissingOrEmptyCommands() {
        assertThatThrownBy(() -> registry.callTemplateFromMap(Map.of("name", "t", "call_template_type", "cli")))
                .isInstanceOf(UtcpSerializerValidationException.class)
                .hasMessageContaining("commands");
        assertThatThrownBy(() -> registry.callTemplateFromMap(Map.of("name", "t", "call_template_type", "cli",
                "commands", List.of()))).isInstanceOf(UtcpSerializerValidationException.class);
    }

    @Test
    void rejectsBlankCommand() {
        assertThatThrownBy(() -> registry.callTemplateFromMap(Map.of("name", "t", "call_template_type", "cli",
                "commands", List.of(Map.of("command", " ")))))
                .isInstanceOf(UtcpSerializerValidationException.class)
                .hasMessageContaining("command");
    }

    @Test
    void rejectsNonBooleanAppendToFinalOutput() {
        assertThatThrownBy(() -> registry.callTemplateFromMap(Map.of("name", "t", "call_template_type", "cli",
                "commands", List.of(Map.of("command", "ls", "append_to_final_output", "yes")))))
                .isInstanceOf(UtcpSerializerValidationException.class)
                .hasMessageContaining("append_to_final_output");
    }

    @Test
    void rejectsAuth() {
        assertThatThrownBy(() -> registry.callTemplateFromMap(Map.of("name", "t", "call_template_type", "cli",
                "commands", List.of(Map.of("command", "ls")), "auth", Map.of("auth_type", "basic"))))
                .isInstanceOf(UtcpSerializerValidationException.class)
                .hasMessageContaining("auth");
    }

    @Test
    void recordsRejectEmptyCommandsAndBlankCommandText() {
        assertThatThrownBy(() -> CliCallTemplate.of("t", List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CommandStep.of("")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void toStringHidesEnvironmentValues() {
        CliCallTemplate template = new CliCallTemplate("t", List.of(CommandStep.of("ls")), Map.of("TOKEN",
                "secret-value"), null, null, null);
        assertThat(template.toString()).contains("TOKEN").doesNotContain("secret-value");
    }
}
