package io.nncdevel.utcp.cli;

import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.exception.UtcpSerializerValidationException;
import io.nncdevel.utcp.registry.UtcpRegistry;
import io.nncdevel.utcp.spi.CommunicationProtocol;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * The {@code cli} communication protocol.
 *
 * <p>
 * The command steps of a {@link CliCallTemplate} run as one script in one shell process: Bash, or PowerShell on
 * Windows. Tool arguments never become part of the script text. Each {@code UTCP_ARG_<name>_UTCP_END} placeholder
 * becomes a reference to an environment variable with a name that is random per call, and the value travels in that
 * variable, so the shell expands it after parsing the script and the value cannot inject commands or leave its quotes.
 * The process does not inherit the environment of this JVM; see {@link CliCallTemplate} for what it receives.
 *
 * <p>
 * A manual is fetched by running the steps of the manual call template without arguments and reading their output as a
 * UTCP manual in JSON. A tool call returns the output of the appended steps when the script exits with 0: parsed JSON
 * when the output starts with <code>&#123;</code> or {@code [} and is valid JSON, otherwise the text without trailing
 * line breaks. When a step fails, the script stops and the call returns the standard error of the process as text.
 * Every run has a time limit and a limit on the size of its output.
 *
 * <p>
 * The protocol holds no per-call state and is shared by all clients of a registry.
 */
public final class CliCommunicationProtocol implements CommunicationProtocol {

    /** The default time limit of one run, used for manual discovery and tool calls alike. */
    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(60);

    /** The default limit, in bytes, for each of standard output and standard error of one run. */
    public static final int DEFAULT_MAX_OUTPUT_BYTES = 16 * 1024 * 1024;

    private static final int MAX_ERROR_DETAIL = 2000;
    private static final char NEXT_LINE = (char) 0x85;
    private static final char LINE_SEPARATOR = (char) 0x2028;
    private static final char PARAGRAPH_SEPARATOR = (char) 0x2029;

    private final UtcpRegistry registry;
    private final ShellDialect dialect;
    private final ProcessRunner runner;
    private final Function<String, @Nullable String> hostEnvironment;

    /**
     * Creates the protocol with the default time limit and output limit.
     *
     * @param registry converts manuals and supplies the JSON codec
     */
    public CliCommunicationProtocol(UtcpRegistry registry) {
        this(registry, DEFAULT_TIMEOUT, DEFAULT_MAX_OUTPUT_BYTES);
    }

    /**
     * Creates the protocol with given limits.
     *
     * @param registry converts manuals and supplies the JSON codec
     * @param timeout the time limit of one run; must be positive
     * @param maxOutputBytes the limit for each of standard output and standard error of one run; must be positive
     * @throws IllegalArgumentException if a limit is not positive
     */
    public CliCommunicationProtocol(UtcpRegistry registry, Duration timeout, int maxOutputBytes) {
        this(registry, platformDialect(), timeout, maxOutputBytes, System::getenv);
    }

    /**
     * Creates the protocol with a given shell and host environment, for tests.
     *
     * @param registry converts manuals and supplies the JSON codec
     * @param dialect the shell
     * @param timeout the time limit of one run; must be positive
     * @param maxOutputBytes the output limit; must be positive
     * @param hostEnvironment returns the value of a host variable, or {@code null} when it is not set
     */
    CliCommunicationProtocol(UtcpRegistry registry, ShellDialect dialect, Duration timeout, int maxOutputBytes,
            Function<String, @Nullable String> hostEnvironment) {
        Objects.requireNonNull(timeout, "timeout");
        if (timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
        if (maxOutputBytes <= 0) {
            throw new IllegalArgumentException("maxOutputBytes must be positive");
        }
        this.registry = Objects.requireNonNull(registry, "registry");
        this.dialect = Objects.requireNonNull(dialect, "dialect");
        this.runner = new ProcessRunner(timeout, maxOutputBytes);
        this.hostEnvironment = Objects.requireNonNull(hostEnvironment, "hostEnvironment");
    }

    /**
     * {@inheritDoc}
     *
     * <p>
     * Placeholders in the discovery commands fail the registration, because there are no arguments.
     *
     * @throws IllegalArgumentException if the call template is not a {@link CliCallTemplate}
     */
    @Override
    public RegisterManualResult registerManual(UtcpClient caller, CallTemplate manualCallTemplate) {
        CliCallTemplate template = cliTemplate(manualCallTemplate);
        try {
            ProcessRunner.Result result = run(template, Map.of());
            if (result.exitCode() != 0) {
                return failure(template, "Discovery commands of manual '" + template.name() + "' exited with code "
                        + result.exitCode() + ": " + abbreviate(result.stderr().strip()));
            }
            String output = result.stdout().strip();
            if (output.isEmpty()) {
                return failure(template, "Discovery commands of manual '" + template.name() + "' wrote no output");
            }
            Map<String, Object> manual = registry.jsonCodec().parseJsonObject(output);
            return RegisterManualResult.success(template, registry.manualFromMap(manual));
        } catch (UtcpException | IllegalArgumentException e) {
            return failure(template, "Cannot read the manual of '" + template.name() + "': " + e.getMessage());
        }
    }

    /** Does nothing: the protocol keeps no resources per manual. */
    @Override
    public void deregisterManual(UtcpClient caller, CallTemplate manualCallTemplate) {
        // Every run is a separate process that has already ended.
    }

    /**
     * {@inheritDoc}
     *
     * @return the parsed JSON or text output of the appended steps when the script exits with 0, otherwise the standard
     * error as text
     * @throws IllegalArgumentException if the call template is not a {@link CliCallTemplate}, an argument named by a
     *     placeholder is missing, or a placeholder appears where the shell cannot expand it
     * @throws UtcpException if the shell cannot start, exceeds the time limit, or writes too much output
     */
    @Override
    public @Nullable Object callTool(UtcpClient caller, String toolName, Map<String, ?> toolArgs,
            CallTemplate toolCallTemplate) {
        ProcessRunner.Result result = run(cliTemplate(toolCallTemplate), toolArgs);
        if (result.exitCode() != 0) {
            return withoutTrailingLineBreaks(result.stderr());
        }
        return parseOutput(withoutTrailingLineBreaks(result.stdout()));
    }

    /**
     * {@inheritDoc}
     *
     * <p>
     * The protocol cannot stream: the script runs to completion and the stream holds its result as one value.
     *
     * @throws IllegalArgumentException under the conditions of {@link #callTool}
     * @throws UtcpException under the conditions of {@link #callTool}
     */
    @Override
    public ToolStream callToolStreaming(UtcpClient caller, String toolName, Map<String, ?> toolArgs,
            CallTemplate toolCallTemplate) {
        return ToolStream.of(Collections.singletonList(callTool(caller, toolName, toolArgs, toolCallTemplate)));
    }

    private ProcessRunner.Result run(CliCallTemplate template, Map<String, ?> toolArgs) {
        ArgumentBindings bindings = new ArgumentBindings(toolArgs, registry.jsonCodec());
        ShellScript script = dialect.buildScript(template.commands(), bindings);
        Map<String, String> environment = environment(template);
        environment.putAll(script.argumentEnvironment());
        String outputFileVariable = script.outputFileVariable();
        if (outputFileVariable == null) {
            return runner.run(dialect.commandLine(script.text()), environment, template.workingDir(), null);
        }
        Path outputFile = createOutputFile();
        try {
            environment.put(outputFileVariable, outputFile.toString());
            return runner.run(dialect.commandLine(script.text()), environment, template.workingDir(), outputFile);
        } finally {
            deleteOutputFile(outputFile);
        }
    }

    /** Composes the inherited host variables and the template's variables; the template's variables win. */
    private Map<String, String> environment(CliCallTemplate template) {
        List<String> named = template.inheritEnvVars();
        List<String> inherited = Objects.requireNonNullElseGet(named, dialect::defaultInheritedVariables);
        Map<String, String> environment = new HashMap<>();
        for (String name : inherited) {
            String value = hostEnvironment.apply(name);
            if (value != null) {
                environment.put(name, value);
            }
        }
        Map<String, String> envVars = template.envVars();
        if (envVars != null) {
            environment.putAll(envVars);
        }
        return environment;
    }

    private @Nullable Object parseOutput(String output) {
        String trimmed = output.strip();
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            try {
                return registry.jsonCodec().parseJson(trimmed);
            } catch (UtcpSerializerValidationException e) {
                // Command output is not required to be JSON; text that merely starts like JSON, such as a log line
                // "[INFO] ...", is a valid result and must not fail the call.
                return output;
            }
        }
        return output;
    }

    private static Path createOutputFile() {
        try {
            // On POSIX file systems the file is readable and writable by its owner only.
            return Files.createTempFile("utcp-cli-", ".out");
        } catch (IOException e) {
            throw new UtcpException("Cannot create a temporary file for command output", e);
        }
    }

    private static void deleteOutputFile(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            // Failing the call here would hide its result or its own exception; the file is empty or holds only
            // step output, so removing it at JVM exit is enough.
            file.toFile().deleteOnExit();
        }
    }

    private static CliCallTemplate cliTemplate(CallTemplate template) {
        if (template instanceof CliCallTemplate cli) {
            return cli;
        }
        throw new IllegalArgumentException("The cli protocol cannot use a call template of type '"
                + template.callTemplateType() + "'");
    }

    private static RegisterManualResult failure(CliCallTemplate template, String message) {
        return RegisterManualResult.failure(template, List.of(message));
    }

    /**
     * Removes the run of CR and LF characters at the end of a text. When the text ends with another line terminator
     * (U+0085, U+2028, or U+2029), the run right before it is removed and the terminator is kept.
     *
     * @param text the text
     * @return the text without the run
     */
    static String withoutTrailingLineBreaks(String text) {
        int end = text.length();
        if (end > 0 && isOtherLineTerminator(text.charAt(end - 1))) {
            end--;
        }
        int start = end;
        while (start > 0 && isCrOrLf(text.charAt(start - 1))) {
            start--;
        }
        return text.substring(0, start) + text.substring(end);
    }

    private static boolean isCrOrLf(char c) {
        return c == '\r' || c == '\n';
    }

    private static boolean isOtherLineTerminator(char c) {
        return c == NEXT_LINE || c == LINE_SEPARATOR || c == PARAGRAPH_SEPARATOR;
    }

    private static String abbreviate(String text) {
        if (text.length() <= MAX_ERROR_DETAIL) {
            return text;
        }
        return text.substring(0, MAX_ERROR_DETAIL) + "...";
    }

    private static ShellDialect platformDialect() {
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
        if (windows) {
            return new PowerShellDialect("powershell.exe");
        }
        return new BashDialect("bash");
    }
}
