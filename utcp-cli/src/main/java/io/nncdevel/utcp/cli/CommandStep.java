package io.nncdevel.utcp.cli;

import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * One command of a {@link CliCallTemplate}.
 *
 * <p>
 * The command may contain {@code UTCP_ARG_<name>_UTCP_END} placeholders. A placeholder is never replaced with the
 * argument value: it becomes a reference to an environment variable that carries the value, so the shell expands the
 * value after it has parsed the command. The command may also read the standard output of an earlier step through the
 * shell variable {@code CMD_<index>_OUTPUT}. The client does not substitute UTCP variables in the command; pass
 * configuration through {@link CliCallTemplate#envVars()} instead.
 *
 * @param command the command in the syntax of the shell (Bash, or PowerShell on Windows); must not be blank
 * @param appendToFinalOutput whether the standard output of this step is part of the result; {@code null} means
 *     {@code true} for the last step and {@code false} for the others
 */
public record CommandStep(String command, @Nullable Boolean appendToFinalOutput) {

    /**
     * Validates the components.
     *
     * @throws IllegalArgumentException if {@code command} is blank
     */
    public CommandStep {
        Objects.requireNonNull(command, "command");
        if (command.isBlank()) {
            throw new IllegalArgumentException("command must not be blank");
        }
    }

    /**
     * Creates a step whose output is appended according to the default rule.
     *
     * @param command the command; must not be blank
     * @return the step
     */
    public static CommandStep of(String command) {
        return new CommandStep(command, null);
    }
}
