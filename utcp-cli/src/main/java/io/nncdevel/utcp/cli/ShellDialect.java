package io.nncdevel.utcp.cli;

import java.util.List;
import java.util.Objects;

/**
 * Builds and launches scripts for one shell. Implementations are stateless.
 */
interface ShellDialect {

    /**
     * Replaces the placeholders of a command with references to the variables that carry the arguments. The reference
     * fits the quoting context of the placeholder, so that the value expands to exactly one shell word and is never
     * parsed as shell syntax.
     *
     * @param command the command
     * @param bindings binds the arguments
     * @return the command with references
     * @throws IllegalArgumentException if an argument is missing or a placeholder cannot be expanded where it appears
     */
    String substitute(String command, ArgumentBindings bindings);

    /**
     * Builds the script that runs the steps in one shell process. The script stores the standard output of step
     * {@code i} in the shell variable {@code CMD_i_OUTPUT}, stops with the exit status of the first step that fails,
     * and finally writes the outputs of the appended steps, one per line.
     *
     * @param steps the steps; not empty
     * @param bindings binds the arguments
     * @return the script
     * @throws IllegalArgumentException if an argument is missing or a placeholder cannot be expanded where it appears
     */
    ShellScript buildScript(List<CommandStep> steps, ArgumentBindings bindings);

    /**
     * Returns the command line that runs a script. The script is one argument, never parsed by another shell.
     *
     * @param script the script source
     * @return the program and its arguments
     */
    List<String> commandLine(String script);

    /**
     * Returns the host variables inherited when a call template does not name any.
     *
     * @return the variable names
     */
    List<String> defaultInheritedVariables();

    /**
     * Tells whether the output of a step is part of the result.
     *
     * @param steps all steps
     * @param index the index of the step
     * @return the explicit setting of the step, or by default {@code true} only for the last step
     */
    static boolean isAppended(List<CommandStep> steps, int index) {
        Boolean explicit = steps.get(index).appendToFinalOutput();
        return Objects.requireNonNullElse(explicit, index == steps.size() - 1);
    }
}
