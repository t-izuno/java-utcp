package io.nncdevel.utcp.cli;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/**
 * Builds Bash scripts.
 *
 * <p>
 * Each step runs as a group command in the shell process itself, with its standard output redirected to a temporary
 * file, so that {@code cd} and variable assignments persist into later steps. Command substitution ({@code $(...)})
 * would run the step in a child shell and lose that state. Reading the file back uses {@code $(<file)}, which needs no
 * external program, so the script also works when the environment has no {@code PATH}. Standard error is not captured
 * and reaches the process's standard error.
 *
 * <p>
 * A placeholder becomes, depending on where it appears: {@code "$VAR"} outside quotes, {@code ${VAR}} inside double
 * quotes, {@code '"$VAR"'} inside single quotes (closing and reopening the quotes), and {@code '"$VAR"$'} inside
 * {@code $'...'}. Command substitutions ({@code $(...)} and backticks) start a new quoting context, also inside double
 * quotes, and comments are skipped. Here-documents and {@code case} patterns inside command substitutions are not
 * modeled; a placeholder there is still never parsed as shell syntax, but may expand with quotes around it or not at
 * all.
 */
final class BashDialect implements ShellDialect {

    private static final List<String> DEFAULT_INHERITED = List.of("PATH", "HOME", "LANG", "LC_ALL", "LC_CTYPE",
            "USER", "LOGNAME", "SHELL", "TMPDIR", "TZ", "TERM");

    private final String executable;

    /**
     * Creates the dialect.
     *
     * @param executable the Bash program, a name looked up on the {@code PATH} of this JVM or an absolute path
     */
    BashDialect(String executable) {
        this.executable = executable;
    }

    @Override
    public String substitute(String command, ArgumentBindings bindings) {
        Deque<Frame> frames = new ArrayDeque<>();
        frames.push(new Frame(Closer.NONE));
        StringBuilder out = new StringBuilder(command.length());
        int i = 0;
        while (i < command.length()) {
            ArgumentBindings.Placeholder placeholder = ArgumentBindings.placeholderAt(command, i);
            if (placeholder != null) {
                out.append(reference(frames.element().quote, bindings.bind(placeholder.name())));
                i = placeholder.end();
            } else {
                i = advance(command, i, frames, out);
            }
        }
        return out.toString();
    }

    @Override
    public ShellScript buildScript(List<CommandStep> steps, ArgumentBindings bindings) {
        String outputFile = bindings.internalVariable("OUT");
        String status = bindings.internalVariable("STATUS");
        StringBuilder script = new StringBuilder();
        for (int i = 0; i < steps.size(); i++) {
            script.append("{\n").append(substitute(steps.get(i).command(), bindings)).append("\n} >\"${")
                    .append(outputFile).append("}\"\n");
            script.append(status).append("=$?\n");
            script.append("CMD_").append(i).append("_OUTPUT=$(<\"${").append(outputFile).append("}\")\n");
            script.append("if [ \"${").append(status).append("}\" -ne 0 ]; then exit \"${").append(status)
                    .append("}\"; fi\n");
        }
        for (int i = 0; i < steps.size(); i++) {
            if (ShellDialect.isAppended(steps, i)) {
                script.append("printf '%s\\n' \"${CMD_").append(i).append("_OUTPUT}\"\n");
            }
        }
        script.append("exit 0\n");
        return new ShellScript(script.toString(), bindings.environment(), outputFile);
    }

    @Override
    public List<String> commandLine(String script) {
        return List.of(executable, "-c", script);
    }

    @Override
    public List<String> defaultInheritedVariables() {
        return DEFAULT_INHERITED;
    }

    private static String reference(Quote quote, String variable) {
        return switch (quote) {
            case NONE -> "\"$" + variable + "\"";
            case DOUBLE -> "${" + variable + "}";
            case SINGLE -> "'\"$" + variable + "\"'";
            case ANSI_C -> "'\"$" + variable + "\"$'";
        };
    }

    /**
     * Copies the character (or escape sequence) at {@code i}, updates the quoting state, and returns the next index.
     */
    private static int advance(String command, int i, Deque<Frame> frames, StringBuilder out) {
        Frame frame = frames.element();
        char ch = command.charAt(i);
        return switch (frame.quote) {
            case SINGLE -> {
                if (ch == '\'') {
                    frame.quote = Quote.NONE;
                }
                yield copy(command, i, 1, out);
            }
            case ANSI_C -> {
                if (ch == '\\') {
                    yield copy(command, i, 2, out);
                }
                if (ch == '\'') {
                    frame.quote = Quote.NONE;
                }
                yield copy(command, i, 1, out);
            }
            case DOUBLE -> advanceInDoubleQuotes(command, i, frames, out);
            case NONE -> advanceUnquoted(command, i, frames, out);
        };
    }

    private static int advanceInDoubleQuotes(String command, int i, Deque<Frame> frames, StringBuilder out) {
        Frame frame = frames.element();
        char ch = command.charAt(i);
        if (ch == '\\') {
            return copy(command, i, 2, out);
        }
        if (ch == '"') {
            frame.quote = Quote.NONE;
        } else if (ch == '$' && startsWith(command, i, "$(")) {
            frames.push(new Frame(Closer.PAREN));
            return copy(command, i, 2, out);
        } else if (ch == '`') {
            frames.push(new Frame(Closer.BACKTICK));
        }
        return copy(command, i, 1, out);
    }

    private static int advanceUnquoted(String command, int i, Deque<Frame> frames, StringBuilder out) {
        Frame frame = frames.element();
        char ch = command.charAt(i);
        switch (ch) {
            case '\\' -> {
                return copy(command, i, 2, out);
            }
            case '\'' -> frame.quote = Quote.SINGLE;
            case '"' -> frame.quote = Quote.DOUBLE;
            case '$' -> {
                if (startsWith(command, i, "$'")) {
                    frame.quote = Quote.ANSI_C;
                    return copy(command, i, 2, out);
                }
                if (startsWith(command, i, "$(")) {
                    frames.push(new Frame(Closer.PAREN));
                    return copy(command, i, 2, out);
                }
            }
            case '`' -> {
                if (frame.closer == Closer.BACKTICK) {
                    frames.pop();
                } else {
                    frames.push(new Frame(Closer.BACKTICK));
                }
            }
            case '(' -> frame.parenDepth++;
            case ')' -> closeParen(frames);
            case '#' -> {
                if (startsWord(command, i)) {
                    return copyLineComment(command, i, out);
                }
            }
            default -> {
                // Other characters do not change the quoting state.
            }
        }
        return copy(command, i, 1, out);
    }

    /** Copies a comment up to the end of its line, or to the end of the command on the last line. */
    private static int copyLineComment(String command, int i, StringBuilder out) {
        int end = command.indexOf('\n', i);
        if (end < 0) {
            return copy(command, i, command.length() - i, out);
        }
        return copy(command, i, end - i, out);
    }

    private static void closeParen(Deque<Frame> frames) {
        Frame frame = frames.element();
        if (frame.parenDepth > 0) {
            frame.parenDepth--;
        } else if (frame.closer == Closer.PAREN) {
            frames.pop();
        }
    }

    private static boolean startsWord(String command, int i) {
        return i == 0 || " \t\n;&|()".indexOf(command.charAt(i - 1)) >= 0;
    }

    private static boolean startsWith(String command, int i, String prefix) {
        return command.startsWith(prefix, i);
    }

    private static int copy(String command, int i, int length, StringBuilder out) {
        int end = Math.min(command.length(), i + length);
        out.append(command, i, end);
        return end;
    }

    /** The quoting state inside one command context. */
    private enum Quote {
        NONE, DOUBLE, SINGLE, ANSI_C
    }

    /** What ends a nested command context. */
    private enum Closer {
        NONE, PAREN, BACKTICK
    }

    /** One command context: the top level, or a command substitution. */
    private static final class Frame {
        private final Closer closer;
        private Quote quote = Quote.NONE;
        private int parenDepth;

        Frame(Closer closer) {
            this.closer = closer;
        }
    }
}
