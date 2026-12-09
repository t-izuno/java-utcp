package io.nncdevel.utcp.cli;

import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * A script built from command steps, with the environment variables that carry the tool arguments.
 *
 * @param text the script source; contains no argument values
 * @param argumentEnvironment variables that carry the tool arguments, names to values
 * @param outputFileVariable the variable that must hold the path of a private, empty temporary file the script writes
 *     step output to, or {@code null} when the script needs no file
 */
record ShellScript(String text, Map<String, String> argumentEnvironment, @Nullable String outputFileVariable) {

    /** Validates and copies the components. */
    ShellScript {
        Objects.requireNonNull(text, "text");
        argumentEnvironment = Map.copyOf(argumentEnvironment);
    }
}
