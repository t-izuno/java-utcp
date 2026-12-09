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
import io.nncdevel.utcp.spi.ResponseCap;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@DisabledOnOs(OS.WINDOWS)
class CliCommunicationProtocolTest {

    private static final UtcpClient CALLER = UnsupportedCaller.INSTANCE;

    private static final Map<String, String> HOST = Map.of("PATH", System.getenv("PATH"), "HOME", "/home/test",
            "SECRET_TOKEN", "host-secret", "OPENAI_API_KEY", "sk-host");

    private final UtcpRegistry registry = UtcpRegistry.of(new CliPlugin());

    @TempDir
    Path dir;

    private CliCommunicationProtocol protocol() {
        return protocol(CliCommunicationProtocol.DEFAULT_TIMEOUT, ResponseCap.MAX_BUFFERED_BYTES);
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

    private @Nullable Object callWithLimits(Duration timeout, int maxOutputBytes, String command) {
        return protocol(timeout, maxOutputBytes).callTool(CALLER, "tools.t", Map.of(), template(command));
    }

    /** Creates an executable shell script in the temporary directory that prints its environment. */
    private Path environmentPrinter() throws IOException {
        Path script = Files.writeString(dir.resolve("print-env"), "#!/bin/sh\n/usr/bin/env\n");
        Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwx------"));
        return script;
    }

    /** Reads the process ID that a command wrote to a file. */
    private static long pidIn(Path file) throws IOException {
        return Long.parseLong(Files.readString(file).strip());
    }

    /** Tells whether the process is gone within a few seconds; a killed process may take a moment to be reaped. */
    private static boolean exitsSoon(long pid) throws InterruptedException, ExecutionException {
        Optional<ProcessHandle> handle = ProcessHandle.of(pid);
        if (handle.isEmpty()) {
            return true;
        }
        try {
            handle.get().onExit().get(5, TimeUnit.SECONDS);
            return true;
        } catch (TimeoutException e) {
            return false;
        }
    }

    /** The outcome of a call whose thread was interrupted while the command ran. */
    private record InterruptedCall(@Nullable Throwable failure, boolean interruptKept) {
    }

    /**
     * Runs a command with a 30 s timeout on its own thread, interrupts that thread once the command has written a
     * process ID to the file, and returns what the call threw and whether the thread was still interrupted afterwards.
     */
    private InterruptedCall callInterruptedOnceThePidIsWritten(String command, Path pidFile) throws Exception {
        Throwable[] failure = new Throwable[1];
        boolean[] interruptKept = new boolean[1];
        Thread caller = Thread.ofPlatform().start(() -> {
            try {
                callWithLimits(Duration.ofSeconds(30), 1024, command);
            } catch (RuntimeException e) {
                failure[0] = e;
            }
            interruptKept[0] = Thread.currentThread().isInterrupted();
        });
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while ((!Files.exists(pidFile) || Files.readString(pidFile).isBlank()) && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        caller.interrupt();
        caller.join(TimeUnit.SECONDS.toMillis(10));
        return new InterruptedCall(failure[0], interruptKept[0]);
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
    void registerManualKeepsAStandardErrorOfExactlyTheDetailLimit() {
        RegisterManualResult result = protocol().registerManual(CALLER, template(
                "printf 'x%.0s' {1..2000} >&2; exit 1"));

        assertThat(result.errors()).singleElement().asString().endsWith("code 1: " + "x".repeat(2000));
    }

    @Test
    void registerManualAbbreviatesAStandardErrorOverTheDetailLimit() {
        RegisterManualResult result = protocol().registerManual(CALLER, template(
                "printf 'x%.0s' {1..2001} >&2; exit 1"));

        assertThat(result.errors()).singleElement().asString().endsWith("code 1: " + "x".repeat(2000) + "...");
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
    void appendToFinalOutputFalseExcludesTheLastStep() {
        CliCallTemplate template = CliCallTemplate.of("tools", List.of(new CommandStep("echo one", true),
                new CommandStep("echo two", false), new CommandStep("echo three", false)));
        assertThat(call(template)).isEqualTo("one");
    }

    @Test
    void appendToFinalOutputTrueAddsAnEarlierStepBeforeTheLastStep() {
        CliCallTemplate template = CliCallTemplate.of("tools", List.of(new CommandStep("echo one", true),
                CommandStep.of("echo two")));
        assertThat(call(template)).isEqualTo("one\ntwo");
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

    @ParameterizedTest
    @ValueSource(strings = {"; touch %s", "$(touch %s)", "`touch %s`"})
    void injectionOutsideQuotesIsNotExecuted(String payloadFormat) {
        Path marker = dir.resolve("pwned");
        String payload = payloadFormat.formatted(marker);

        Object result = call(template("echo UTCP_ARG_x_UTCP_END"), Map.of("x", payload));

        assertThat(marker).doesNotExist();
        assertThat(result).asString().contains(payload);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"; touch %s; \"", "$(touch %s)"})
    void injectionInsideDoubleQuotesIsNotExecuted(String payloadFormat) {
        Path marker = dir.resolve("pwned");
        String payload = payloadFormat.formatted(marker);

        Object result = call(template("echo \"value: UTCP_ARG_x_UTCP_END\""), Map.of("x", payload));

        assertThat(marker).doesNotExist();
        assertThat(result).asString().contains(payload);
    }

    @Test
    void injectionInsideSingleQuotesIsNotExecuted() {
        Path marker = dir.resolve("pwned");
        String payload = "'; touch " + marker + "; '";

        Object result = call(template("echo 'value: UTCP_ARG_x_UTCP_END'"), Map.of("x", payload));

        assertThat(marker).doesNotExist();
        assertThat(result).asString().contains(payload);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"; touch %s; \"", "$(touch %s)"})
    void injectionInsideCommandSubstitutionIsNotExecuted(String payloadFormat) {
        Path marker = dir.resolve("pwned");
        String payload = payloadFormat.formatted(marker);

        Object result = call(template("echo \"$(echo UTCP_ARG_x_UTCP_END)\""), Map.of("x", payload));

        assertThat(marker).doesNotExist();
        assertThat(result).asString().contains(payload);
    }

    // Bash evaluates a variable's value as an arithmetic expression in these contexts, even when it is quoted.
    @ParameterizedTest
    @ValueSource(strings = {"echo $(( \"UTCP_ARG_x_UTCP_END\" + 1 ))", "(( \"UTCP_ARG_x_UTCP_END\" > 0 ))",
            "[[ \"UTCP_ARG_x_UTCP_END\" -eq 1 ]]", "let \"n = UTCP_ARG_x_UTCP_END\"",
            "echo $[ \"UTCP_ARG_x_UTCP_END\" + 1 ]", "a=(1 2); echo \"${a[UTCP_ARG_x_UTCP_END]}\""})
    void placeholderInArithmeticContextIsRejectedBeforeAnythingRuns(String command) {
        Path marker = dir.resolve("pwned");
        String payload = "a[$(touch " + marker + ")]";

        assertThatThrownBy(() -> call(template(command), Map.of("x", payload)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("arithmetic");
        assertThat(marker).doesNotExist();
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
    void missingWorkingDirFailsNamingTheDirectory() {
        String missing = dir.resolve("missing").toString();
        CliCallTemplate template = new CliCallTemplate("tools", List.of(CommandStep.of("pwd")), null, null, missing,
                null);
        assertThatThrownBy(() -> call(template))
                .isInstanceOf(UtcpException.class)
                .hasMessage("The working directory '" + missing + "' does not exist or is not a directory");
    }

    @Test
    void workingDirThatIsAFileFails() throws Exception {
        Path file = Files.writeString(dir.resolve("file.txt"), "x");
        CliCallTemplate template = new CliCallTemplate("tools", List.of(CommandStep.of("pwd")), null, null,
                file.toString(), null);
        assertThatThrownBy(() -> call(template))
                .isInstanceOf(UtcpException.class)
                .hasMessageContaining("is not a directory");
    }

    @Test
    void timeoutFailsTheCallAndKillsTheShell() throws Exception {
        Path pidFile = dir.resolve("pid");

        assertThatThrownBy(() -> callWithLimits(Duration.ofSeconds(1), 1024, "echo $$ > " + pidFile + "; sleep 30"))
                .isInstanceOf(UtcpException.class)
                .hasMessageContaining("timed out");
        assertThat(exitsSoon(pidIn(pidFile))).isTrue();
    }

    @Test
    void timeoutKillsTheDescendantsOfTheShell() throws Exception {
        Path pidFile = dir.resolve("pid");

        assertThatThrownBy(() -> callWithLimits(Duration.ofSeconds(1), 1024, "sleep 30 & echo $! > " + pidFile
                + "; wait"))
                .isInstanceOf(UtcpException.class)
                .hasMessageContaining("timed out");
        assertThat(exitsSoon(pidIn(pidFile))).isTrue();
    }

    @Test
    void outputFileThatCannotBeMeasuredFailsTheCallAndKillsTheShell() throws Exception {
        Path pidFile = dir.resolve("pid");

        // The command deletes the runner's output file, found through its internal variable, so the size check fails.
        assertThatThrownBy(() -> callWithLimits(Duration.ofSeconds(30), 1024, "echo $$ > " + pidFile
                + "; for v in ${!__UTCP_OUT_@}; do rm -- \"${!v}\"; done; sleep 30"))
                .isInstanceOf(UtcpException.class)
                .hasMessageStartingWith("Cannot read the size of ");
        assertThat(exitsSoon(pidIn(pidFile))).isTrue();
    }

    @Test
    void interruptedCallKillsTheShellBeforeThrowingAndKeepsTheInterrupt() throws Exception {
        Path pidFile = dir.resolve("pid");

        InterruptedCall call = callInterruptedOnceThePidIsWritten("echo $$ > " + pidFile + "; sleep 30", pidFile);

        assertThat(call.failure()).isInstanceOf(UtcpException.class).hasMessage(
                "Interrupted while waiting for the command");
        assertThat(call.interruptKept()).isTrue();
        assertThat(ProcessHandle.of(pidIn(pidFile)).map(ProcessHandle::isAlive)).isNotEqualTo(Optional.of(true));
    }

    @Test
    void backgroundProcessHoldingTheOutputIsKilledAfterTheGracePeriod() throws Exception {
        Path pidFile = dir.resolve("pid");

        // The shell waits long enough for the runner to see the background process while the shell still runs.
        assertThatThrownBy(() -> callWithLimits(Duration.ofSeconds(30), 1024, "sleep 30 & echo $! > " + pidFile
                + "; sleep 1"))
                .isInstanceOf(UtcpException.class)
                .hasMessageContaining("kept its output open");
        assertThat(exitsSoon(pidIn(pidFile))).isTrue();
    }

    // Steps write to the output file; an EXIT trap runs after them, where standard output is the pipe again.
    @Test
    void backgroundProcessHoldingStandardOutputIsKilledAfterTheGracePeriod() throws Exception {
        Path pidFile = dir.resolve("pid");

        assertThatThrownBy(() -> callWithLimits(Duration.ofSeconds(30), 1024, "trap 'sleep 30 & echo $! > "
                + pidFile + "; sleep 1' EXIT"))
                .isInstanceOf(UtcpException.class)
                .hasMessageContaining("kept its output open");
        assertThat(exitsSoon(pidIn(pidFile))).isTrue();
    }

    @Test
    void callReturnsItsResultWhenTheOutputFileCannotBeDeleted() throws Exception {
        Path pathFile = dir.resolve("output-file-path");

        // The command replaces the runner's output file with a directory that is not empty, so deleting it fails.
        Object result = call(template("for v in ${!__UTCP_OUT_@}; do f=\"${!v}\"; done; rm -- \"$f\"; mkdir -- \"$f\";"
                + " : > \"$f/keep\"; echo \"$f\" > " + pathFile + "; echo kept >&2; exit 3"));

        Path outputFile = Path.of(Files.readString(pathFile).strip());
        assertThat(result).isEqualTo("kept");
        assertThat(outputFile).isDirectory();
        Files.delete(outputFile.resolve("keep"));
        Files.delete(outputFile);
    }

    @Test
    void endlessOutputFails() {
        assertThatThrownBy(() -> callWithLimits(Duration.ofSeconds(30), 1024,
                "while true; do echo xxxxxxxxxxxxxxxx; done"))
                .isInstanceOf(UtcpException.class)
                .hasMessage("Command output exceeded 1024 bytes");
    }

    // The script prints the output of the last step followed by a line break, so 1023 characters make 1024 bytes.
    @Test
    void outputOfExactlyTheLimitIsReturned() {
        assertThat(callWithLimits(Duration.ofSeconds(30), 1024, "printf 'x%.0s' {1..1023}")).asString().hasSize(1023);
    }

    @Test
    void outputOfOneByteOverTheLimitFails() {
        assertThatThrownBy(() -> callWithLimits(Duration.ofSeconds(30), 1024, "printf 'x%.0s' {1..1024}"))
                .isInstanceOf(UtcpException.class)
                .hasMessage("Command output exceeded 1024 bytes");
    }

    @Test
    void standardErrorOverTheLimitFails() {
        assertThatThrownBy(() -> callWithLimits(Duration.ofSeconds(30), 1024, "printf 'x%.0s' {1..1025} >&2"))
                .isInstanceOf(UtcpException.class)
                .hasMessage("Command output exceeded 1024 bytes");
    }

    // 200,000 bytes are more than a pipe buffer holds, so an unread standard error would block the command.
    @Test
    void largeStandardErrorDoesNotBlockTheCommand() {
        assertThat(callWithLimits(Duration.ofSeconds(30), 1 << 20, "printf 'x%.0s' {1..200000} >&2; echo ok"))
                .isEqualTo("ok");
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
    void zeroTimeoutIsRejected() {
        assertThatThrownBy(() -> new CliCommunicationProtocol(registry, Duration.ZERO, 1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("timeout must be positive");
    }

    @Test
    void negativeTimeoutIsRejected() {
        assertThatThrownBy(() -> new CliCommunicationProtocol(registry, Duration.ofSeconds(-1), 1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("timeout must be positive");
    }

    @Test
    void zeroOutputLimitIsRejected() {
        assertThatThrownBy(() -> new CliCommunicationProtocol(registry, Duration.ofSeconds(1), 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("maxOutputBytes must be positive");
    }

    @Test
    void publicConstructorUsesThePlatformShell() {
        CliCommunicationProtocol protocol = new CliCommunicationProtocol(registry);
        assertThat(protocol.callTool(CALLER, "tools.t", Map.of(), template("echo ok"))).isEqualTo("ok");
    }

    @Test
    void dialectThatNeedsNoOutputFileGetsNoOutputFileVariable() throws IOException {
        CliCommunicationProtocol protocol = new CliCommunicationProtocol(registry, new PowerShellDialect(
                environmentPrinter().toString()), Duration.ofSeconds(10), 1 << 20, HOST::get);

        assertThat(protocol.callTool(CALLER, "tools.t", Map.of(), template("Get-Date"))).asString()
                .contains("HOME=/home/test")
                .doesNotContain("__UTCP_OUT");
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
