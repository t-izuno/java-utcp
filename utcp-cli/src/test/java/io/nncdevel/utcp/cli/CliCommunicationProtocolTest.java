package io.nncdevel.utcp.cli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.data.auth.Auth;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

@DisabledOnOs(OS.WINDOWS)
class CliCommunicationProtocolTest {

    private static final UtcpClient CALLER = (UtcpClient) Proxy.newProxyInstance(
            CliCommunicationProtocolTest.class.getClassLoader(), new Class<?>[]{UtcpClient.class}, (proxy, method,
                    args) -> {
                throw new UnsupportedOperationException(method.getName());
            });

    private static final Map<String, String> HOST = Map.of("PATH", System.getenv("PATH"), "HOME", "/home/test",
            "SECRET_TOKEN", "host-secret", "OPENAI_API_KEY", "sk-host");

    private final UtcpRegistry registry = UtcpRegistry.of(new CliPlugin());

    @TempDir
    Path dir;

    private CliCommunicationProtocol protocol() {
        return protocol(CliCommunicationProtocol.DEFAULT_TIMEOUT, CliCommunicationProtocol.DEFAULT_MAX_OUTPUT_BYTES);
    }

    private CliCommunicationProtocol protocol(Duration timeout, int maxOutputBytes) {
        return new CliCommunicationProtocol(registry, new BashDialect("bash"), timeout, maxOutputBytes, HOST::get);
    }

    private static CliCallTemplate template(String... commands) {
        return CliCallTemplate.of("tools", Arrays.stream(commands).map(CommandStep::of).toList());
    }

    private static CliCallTemplate template(@Nullable List<String> inherit, @Nullable Map<String, String> env,
            String command) {
        return new CliCallTemplate("tools", List.of(CommandStep.of(command)), env, inherit, null, null);
    }

    private @Nullable Object call(CallTemplate template, Map<String, ?> args) {
        return protocol().callTool(CALLER, "tools.t", args, template);
    }

    private @Nullable Object call(CallTemplate template) {
        return call(template, Map.of());
    }

    // Manual discovery

    @Test
    void registerManualReadsTheManualFromOutput() throws Exception {
        String manual = "{\"utcp_version\":\"1.0.1\",\"manual_version\":\"2.0.0\",\"tools\":[{\"name\":\"echo\","
                + "\"description\":\"Echoes\",\"tool_call_template\":{\"call_template_type\":\"cli\","
                + "\"commands\":[{\"command\":\"echo UTCP_ARG_text_UTCP_END\"}]}}]}";
        Path file = Files.writeString(dir.resolve("manual.json"), manual);
        CliCallTemplate template = template("cat " + file);

        RegisterManualResult result = protocol().registerManual(CALLER, template);

        assertThat(result.errors()).isEmpty();
        assertThat(result.success()).isTrue();
        assertThat(result.manual().manualVersion()).isEqualTo("2.0.0");
        assertThat(result.manual().tools()).singleElement().satisfies(tool -> {
            assertThat(tool.name()).isEqualTo("echo");
            assertThat(tool.toolCallTemplate()).isInstanceOf(CliCallTemplate.class);
        });
        assertThat(result.manualCallTemplate()).isSameAs(template);
    }

    @Test
    void registerManualFailsOnNonZeroExitWithStandardError() {
        RegisterManualResult result = protocol().registerManual(CALLER, template("echo broken >&2; exit 3"));

        assertThat(result.success()).isFalse();
        assertThat(result.errors()).singleElement().asString().contains("code 3").contains("broken");
    }

    @Test
    void registerManualFailsWithoutOutput() {
        RegisterManualResult result = protocol().registerManual(CALLER, template("true"));

        assertThat(result.success()).isFalse();
        assertThat(result.errors()).singleElement().asString().contains("no output");
    }

    @Test
    void registerManualFailsOnOutputThatIsNotAManual() {
        assertThat(protocol().registerManual(CALLER, template("echo hello")).success()).isFalse();
        assertThat(protocol().registerManual(CALLER, template("echo '{\"tools\":[{}]}'")).success()).isFalse();
    }

    @Test
    void registerManualFailsOnPlaceholdersBecauseThereAreNoArguments() {
        RegisterManualResult result = protocol().registerManual(CALLER, template("echo UTCP_ARG_x_UTCP_END"));

        assertThat(result.success()).isFalse();
        assertThat(result.errors()).singleElement().asString().contains("Missing argument 'x'");
    }

    @Test
    void registerManualRejectsOtherCallTemplates() {
        assertThatThrownBy(() -> protocol().registerManual(CALLER, new OtherTemplate()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void deregisterAndCloseDoNothing() {
        CliCommunicationProtocol protocol = protocol();
        protocol.deregisterManual(CALLER, template("ls"));
        protocol.close();
        assertThat(call(template("echo still"))).isEqualTo("still");
    }

    // Tool calls

    @Test
    void callToolReturnsTextOutputWithoutTrailingLineBreaks() {
        assertThat(call(template("printf 'a\\nb\\n\\n'"))).isEqualTo("a\nb");
    }

    @Test
    void callToolParsesJsonOutput() {
        assertThat(call(template("echo '{\"a\": [1, 2]}'"))).isEqualTo(Map.of("a", List.of(1, 2)));
        assertThat(call(template("echo '  [true]'"))).isEqualTo(List.of(true));
    }

    @Test
    void callToolKeepsInvalidJsonAsText() {
        assertThat(call(template("echo '{not json'"))).isEqualTo("{not json");
    }

    @Test
    void onlyTheLastStepIsAppendedByDefault() {
        assertThat(call(template("echo first", "echo second"))).isEqualTo("second");
    }

    @Test
    void appendToFinalOutputSelectsSteps() {
        CliCallTemplate template = CliCallTemplate.of("tools", List.of(new CommandStep("echo one", true),
                new CommandStep("echo two", false), new CommandStep("echo three", false)));
        assertThat(call(template)).isEqualTo("one");

        CliCallTemplate both = CliCallTemplate.of("tools", List.of(new CommandStep("echo one", true),
                CommandStep.of("echo two")));
        assertThat(call(both)).isEqualTo("one\ntwo");
    }

    @Test
    void stepsReadEarlierOutputs() {
        assertThat(call(template("echo hello", "echo \"Previous: $CMD_0_OUTPUT\""))).isEqualTo("Previous: hello");
    }

    @Test
    void directoryChangesAndVariablesPersistBetweenSteps() throws Exception {
        Path sub = Files.createDirectory(dir.resolve("sub"));
        Object result = call(template("cd UTCP_ARG_dir_UTCP_END", "GREETING=hi", "echo \"$GREETING $(pwd -P)\""),
                Map.of("dir", sub.toString()));
        assertThat(result).isEqualTo("hi " + sub.toRealPath());
    }

    @Test
    void failingStepStopsTheScriptAndTheCallReturnsStandardError() throws Exception {
        Path marker = dir.resolve("marker");
        Object result = call(template("echo out; echo bad >&2; exit 4", "touch " + marker));
        assertThat(result).isEqualTo("bad");
        assertThat(marker).doesNotExist();
    }

    @Test
    void failingCommandInTheMiddleStopsTheScript() {
        assertThat(call(template("cd /does/not/exist", "echo reached"))).asString().contains("/does/not/exist")
                .doesNotContain("reached");
    }

    @Test
    void standardInputIsClosed() {
        assertThat(call(template("cat; echo done"))).isEqualTo("done");
    }

    @Test
    void argumentsKeepTheirValueAsOneWord() {
        assertThat(call(template("printf '[%s]' UTCP_ARG_x_UTCP_END"), Map.of("x", "a  b *"))).isEqualTo("[a  b *]");
    }

    @Test
    void objectArgumentsArePassedAsJson() {
        assertThat(call(template("echo UTCP_ARG_o_UTCP_END"), Map.of("o", Map.of("k", "v")))).isEqualTo(Map.of("k",
                "v"));
    }

    @Test
    void missingArgumentIsRejected() {
        assertThatThrownBy(() -> call(template("echo UTCP_ARG_x_UTCP_END"))).isInstanceOf(
                IllegalArgumentException.class);
    }

    @Test
    void callToolRejectsOtherCallTemplates() {
        assertThatThrownBy(() -> call(new OtherTemplate())).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void streamingYieldsTheResultAsOneChunk() {
        try (ToolStream stream = protocol().callToolStreaming(CALLER, "tools.t", Map.of(), template(
                "echo '[1]'"))) {
            List<@Nullable Object> chunks = new ArrayList<>();
            stream.forEachRemaining(chunks::add);
            assertThat(chunks).containsExactly(List.of(1));
        }
    }

    // Command injection (spec: tool arguments never become shell syntax)

    @Test
    void injectionOutsideQuotesIsNotExecuted() {
        assertNotInjected("echo UTCP_ARG_x_UTCP_END", "; touch %s", "$(touch %s)", "`touch %s`");
    }

    @Test
    void injectionInsideDoubleQuotesIsNotExecuted() {
        assertNotInjected("echo \"value: UTCP_ARG_x_UTCP_END\"", "\"; touch %s; \"", "$(touch %s)");
    }

    @Test
    void injectionInsideSingleQuotesIsNotExecuted() {
        assertNotInjected("echo 'value: UTCP_ARG_x_UTCP_END'", "'; touch %s; '");
    }

    @Test
    void injectionInsideCommandSubstitutionIsNotExecuted() {
        assertNotInjected("echo \"$(echo UTCP_ARG_x_UTCP_END)\"", "\"; touch %s; \"", "$(touch %s)");
    }

    private void assertNotInjected(String command, String... payloadFormats) {
        for (String format : payloadFormats) {
            Path marker = dir.resolve("pwned");
            String payload = String.format(format, marker);
            Object result = call(template(command), Map.of("x", payload));
            assertThat(marker).as(payload).doesNotExist();
            assertThat(result).asString().contains(payload);
        }
    }

    // Environment (spec: inherit_env_vars)

    @Test
    void hostSecretsAreNotInheritedByDefault() {
        Object result = call(template(null, null, "echo \"${SECRET_TOKEN-unset} ${HOME-unset}\""));
        assertThat(result).isEqualTo("unset /home/test");
    }

    @Test
    void namedHostVariablesAreInheritedAndReplaceTheDefaults() {
        Object result = call(template(List.of("OPENAI_API_KEY", "NOT_SET"),
                null, "echo \"${OPENAI_API_KEY-unset} ${HOME-unset} ${NOT_SET-unset}\""));
        assertThat(result).isEqualTo("sk-host unset unset");
    }

    @Test
    void emptyInheritListInheritsNothing() {
        // Bash assigns a default PATH of its own when none is passed, but does not export it.
        Object result = call(template(List.of(), Map.of("ONLY", "this"), "env"));
        assertThat(result).asString().contains("ONLY=this").doesNotContain("PATH=").doesNotContain("HOME=");
    }

    @Test
    void envVarsOverrideInheritedVariables() {
        Object result = call(template(List.of("HOME"), Map.of("HOME", "/override"), "echo \"$HOME\""));
        assertThat(result).isEqualTo("/override");
    }

    @Test
    void processSeesNoVariablesBesidesTheComposedOnes() {
        Object result = call(template(null, Map.of("A", "1"), "env"));
        assertThat(result).asString().contains("A=1").doesNotContain("SECRET_TOKEN").doesNotContain("__UTCP_ARG");
    }

    // Working directory, limits and failures

    @Test
    void workingDirIsUsed() throws Exception {
        CliCallTemplate template = new CliCallTemplate("tools", List.of(CommandStep.of("pwd -P")), null, null,
                dir.toString(), null);
        assertThat(call(template)).isEqualTo(dir.toRealPath().toString());
    }

    @Test
    void missingWorkingDirFails() {
        CliCallTemplate template = new CliCallTemplate("tools", List.of(CommandStep.of("pwd")), null, null,
                dir.resolve("missing").toString(), null);
        assertThatThrownBy(() -> call(template)).isInstanceOf(UtcpException.class);
    }

    @Test
    void timeoutKillsTheProcess() {
        CliCommunicationProtocol protocol = protocol(Duration.ofMillis(300), 1024);
        assertThatThrownBy(() -> protocol.callTool(CALLER, "tools.t", Map.of(), template("sleep 30")))
                .isInstanceOf(UtcpException.class)
                .hasMessageContaining("timed out");
    }

    @Test
    void excessOutputFails() {
        CliCommunicationProtocol protocol = protocol(Duration.ofSeconds(30), 1024);
        assertThatThrownBy(() -> protocol.callTool(CALLER, "tools.t", Map.of(), template(
                "while true; do echo xxxxxxxxxxxxxxxx; done")))
                .isInstanceOf(UtcpException.class)
                .hasMessageContaining("exceeded");
    }

    @Test
    void missingShellFails() {
        CliCommunicationProtocol protocol = new CliCommunicationProtocol(registry, new BashDialect(dir.resolve(
                "no-bash").toString()), Duration.ofSeconds(5), 1024, HOST::get);
        assertThatThrownBy(() -> protocol.callTool(CALLER, "tools.t", Map.of(), template("ls")))
                .isInstanceOf(UtcpException.class)
                .hasMessageContaining("Cannot start");
    }

    @Test
    void limitsMustBePositive() {
        assertThatThrownBy(() -> new CliCommunicationProtocol(registry, Duration.ZERO, 1)).isInstanceOf(
                IllegalArgumentException.class);
        assertThatThrownBy(() -> new CliCommunicationProtocol(registry, Duration.ofSeconds(1), 0)).isInstanceOf(
                IllegalArgumentException.class);
    }

    @Test
    void publicConstructorUsesThePlatformShell() {
        CliCommunicationProtocol protocol = new CliCommunicationProtocol(registry);
        assertThat(protocol.callTool(CALLER, "tools.t", Map.of(), template("echo ok"))).isEqualTo("ok");
    }

    @Test
    void pluginIsFoundByServiceLoader() {
        UtcpRegistry loaded = UtcpRegistry.fromServiceLoader(getClass().getClassLoader());
        assertThat(loaded.communicationProtocol("cli")).containsInstanceOf(CliCommunicationProtocol.class);
        assertThat(loaded.callTemplateTypes()).contains("cli");
    }

    /** A call template of another protocol. */
    private static final class OtherTemplate implements CallTemplate {
        @Override
        public String name() {
            return "other";
        }

        @Override
        public String callTemplateType() {
            return "http";
        }

        @Override
        public @Nullable Auth auth() {
            return null;
        }

        @Override
        public @Nullable List<String> allowedCommunicationProtocols() {
            return null;
        }
    }

    @Test
    void hostEnvironmentMayLackDefaultVariables() {
        Map<String, String> host = new HashMap<>();
        host.put("PATH", System.getenv("PATH"));
        CliCommunicationProtocol protocol = new CliCommunicationProtocol(registry, new BashDialect("bash"),
                Duration.ofSeconds(10), 1024, host::get);
        assertThat(protocol.callTool(CALLER, "tools.t", Map.of(), template("echo \"${HOME-unset}\""))).isEqualTo(
                "unset");
    }
}
