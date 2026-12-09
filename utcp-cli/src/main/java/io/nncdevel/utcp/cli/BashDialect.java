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
 * quotes, and comments are skipped.
 *
 * <p>
 * Limitations:
 * <ul>
 * <li>A placeholder where Bash evaluates arithmetic is rejected: inside {@code $((...))}, {@code ((...))} (also in
 * {@code for ((...))}), {@code [[...]]}, among the arguments of {@code let}, and in command substitutions nested in
 * them. There Bash evaluates the value of a variable as an arithmetic expression even when it is quoted, and a value
 * such as {@code a[$(cmd)]} runs {@code cmd}. A word {@code let} or {@code [[} counts wherever it starts a word, also
 * where it is not a command.</li>
 * <li>Other places where Bash evaluates arithmetic are not detected: {@code $[...]}, array subscripts, and assignments
 * to variables declared with {@code -i}.</li>
 * <li>Here-documents and {@code case} patterns inside command substitutions are not modeled; a placeholder there is
 * still never parsed as shell syntax, but may expand with quotes around it or not at all.</li>
 * </ul>
 */
final class BashDialect implements ShellDialect {

    private static final List<String> DEFAULT_INHERITED = List.of("PATH", "HOME", "LANG", "LC_ALL", "LC_CTYPE",
            "USER", "LOGNAME", "SHELL", "TMPDIR", "TZ", "TERM");

    private static final String COMMAND_SUBSTITUTION = "$(";
    private static final String ARITHMETIC_EXPANSION = "$((";
    private static final String ARITHMETIC_COMMAND = "((";
    private static final String ARITHMETIC_END = "))";
    private static final String CONDITIONAL_COMMAND = "[[";
    private static final String CONDITIONAL_END = "]]";
    private static final String LET_COMMAND = "let";
    private static final String ANSI_C_QUOTE = "$'";

    /** A backslash and the character it escapes. */
    private static final int ESCAPE_SEQUENCE_LENGTH = 2;

    /** Characters after which a new word starts. */
    private static final String WORD_BOUNDARIES = " \t\n;&|()";

    /**
     * Characters after which a new command word starts: the word boundaries and a backtick, which opens a command
     * substitution. A backtick is not a word boundary for comments, because Bash continues the word after a closing
     * backtick.
     */
    private static final String COMMAND_WORD_BOUNDARIES = WORD_BOUNDARIES + "`";

    /** Characters that end a simple command, and with it the arguments of {@code let}. */
    private static final String COMMAND_TERMINATORS = ";&|\n";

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
                requireOutsideArithmetic(frames, placeholder.text());
                out.append(reference(frames.element().quote, bindings.bind(placeholder.name())));
                i = placeholder.end();
            } else {
                i = advance(command, i, frames, out);
            }
        }
        return out.toString();
    }

    private static void requireOutsideArithmetic(Deque<Frame> frames, String placeholder) {
        if (frames.stream().anyMatch(frame -> frame.closer.evaluatesArithmetic)) {
            throw new IllegalArgumentException("Placeholder " + placeholder + " appears inside $((...)), ((...)),"
                    + " [[...]] or the arguments of let, where Bash evaluates the value as an arithmetic expression"
                    + " even when it is quoted, so the value could run commands");
        }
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
                    yield copy(command, i, ESCAPE_SEQUENCE_LENGTH, out);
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
            return copy(command, i, ESCAPE_SEQUENCE_LENGTH, out);
        }
        if (command.startsWith(ARITHMETIC_EXPANSION, i)) {
            return open(Closer.ARITHMETIC_EXPANSION, ARITHMETIC_EXPANSION, command, i, frames, out);
        }
        if (command.startsWith(COMMAND_SUBSTITUTION, i)) {
            return open(Closer.PAREN, COMMAND_SUBSTITUTION, command, i, frames, out);
        }
        if (ch == '"') {
            frame.quote = Quote.NONE;
        } else if (ch == '`') {
            frames.push(new Frame(Closer.BACKTICK));
        }
        return copy(command, i, 1, out);
    }

    private static int advanceUnquoted(String command, int i, Deque<Frame> frames, StringBuilder out) {
        Frame frame = frames.element();
        char ch = command.charAt(i);
        if (frame.closer == Closer.LET && endsLetArguments(frame, ch)) {
            // The character belongs to the enclosing context, which reads it again.
            frames.pop();
            return i;
        }
        if (frame.closer == Closer.CONDITIONAL && command.startsWith(CONDITIONAL_END, i)) {
            frames.pop();
            return copy(command, i, CONDITIONAL_END.length(), out);
        }
        if (startsCommandWord(command, i)) {
            int next = openArithmeticCommand(command, i, frames, out);
            if (next > i) {
                return next;
            }
        }
        switch (ch) {
            case '\\' -> {
                return copy(command, i, ESCAPE_SEQUENCE_LENGTH, out);
            }
            case '\'' -> frame.quote = Quote.SINGLE;
            case '"' -> frame.quote = Quote.DOUBLE;
            case '$' -> {
                return advanceAtDollar(command, i, frames, out);
            }
            case '`' -> {
                if (frame.closer == Closer.BACKTICK) {
                    frames.pop();
                } else {
                    frames.push(new Frame(Closer.BACKTICK));
                }
            }
            case '(' -> frame.parenDepth++;
            case ')' -> {
                return closeParen(command, i, frames, out);
            }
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

    private static int advanceAtDollar(String command, int i, Deque<Frame> frames, StringBuilder out) {
        if (command.startsWith(ANSI_C_QUOTE, i)) {
            frames.element().quote = Quote.ANSI_C;
            return copy(command, i, ANSI_C_QUOTE.length(), out);
        }
        if (command.startsWith(ARITHMETIC_EXPANSION, i)) {
            return open(Closer.ARITHMETIC_EXPANSION, ARITHMETIC_EXPANSION, command, i, frames, out);
        }
        if (command.startsWith(COMMAND_SUBSTITUTION, i)) {
            return open(Closer.PAREN, COMMAND_SUBSTITUTION, command, i, frames, out);
        }
        return copy(command, i, 1, out);
    }

    /**
     * Opens the context of {@code ((}, {@code [[} or {@code let} when one starts the word at {@code i}.
     *
     * @return the index after the opening token, or {@code i} when none starts there
     */
    private static int openArithmeticCommand(String command, int i, Deque<Frame> frames, StringBuilder out) {
        if (command.startsWith(ARITHMETIC_COMMAND, i)) {
            return open(Closer.ARITHMETIC_COMMAND, ARITHMETIC_COMMAND, command, i, frames, out);
        }
        if (startsKeyword(command, i, CONDITIONAL_COMMAND)) {
            return open(Closer.CONDITIONAL, CONDITIONAL_COMMAND, command, i, frames, out);
        }
        if (startsKeyword(command, i, LET_COMMAND)) {
            return open(Closer.LET, LET_COMMAND, command, i, frames, out);
        }
        return i;
    }

    private static int open(Closer closer, String token, String command, int i, Deque<Frame> frames,
            StringBuilder out) {
        frames.push(new Frame(closer));
        return copy(command, i, token.length(), out);
    }

    /**
     * Handles a {@code )} outside quotes: it closes a nested parenthesis, a command substitution, or with a second
     * {@code )} an arithmetic context.
     */
    private static int closeParen(String command, int i, Deque<Frame> frames, StringBuilder out) {
        Frame frame = frames.element();
        if (frame.parenDepth > 0) {
            frame.parenDepth--;
            return copy(command, i, 1, out);
        }
        switch (frame.closer) {
            case PAREN -> frames.pop();
            case ARITHMETIC_EXPANSION, ARITHMETIC_COMMAND -> {
                if (command.startsWith(ARITHMETIC_END, i)) {
                    frames.pop();
                    return copy(command, i, ARITHMETIC_END.length(), out);
                }
                reopenAsSubshell(frames);
            }
            default -> {
                // A stray parenthesis does not change the context.
            }
        }
        return copy(command, i, 1, out);
    }

    /**
     * Turns an arithmetic context whose first parenthesis closed alone into the subshell it really was: Bash reads
     * {@code $((cmd) )} as a command substitution holding a subshell, and {@code ((cmd) )} as two nested subshells.
     */
    private static void reopenAsSubshell(Deque<Frame> frames) {
        Frame arithmetic = frames.pop();
        if (arithmetic.closer == Closer.ARITHMETIC_EXPANSION) {
            frames.push(new Frame(Closer.PAREN));
        } else {
            frames.element().parenDepth++;
        }
    }

    private static boolean endsLetArguments(Frame frame, char ch) {
        return COMMAND_TERMINATORS.indexOf(ch) >= 0 || ch == '`' || (ch == ')' && frame.parenDepth == 0);
    }

    /** Tells whether {@code keyword} starts at {@code i} as a whole word followed by a blank. */
    private static boolean startsKeyword(String command, int i, String keyword) {
        int end = i + keyword.length();
        return command.startsWith(keyword, i) && end < command.length()
                && (command.charAt(end) == ' ' || command.charAt(end) == '\t');
    }

    private static boolean startsWord(String command, int i) {
        return i == 0 || WORD_BOUNDARIES.indexOf(command.charAt(i - 1)) >= 0;
    }

    private static boolean startsCommandWord(String command, int i) {
        return i == 0 || COMMAND_WORD_BOUNDARIES.indexOf(command.charAt(i - 1)) >= 0;
    }

    private static int copy(String command, int i, int length, StringBuilder out) {
        return ScriptTextUtils.copy(command, i, length, out);
    }

    private static int copyLineComment(String command, int i, StringBuilder out) {
        return ScriptTextUtils.copyLineComment(command, i, out);
    }

    /** The quoting state inside one command context. */
    private enum Quote {
        NONE, DOUBLE, SINGLE, ANSI_C
    }

    /** What ends a nested context, and whether Bash evaluates arithmetic inside it. */
    private enum Closer {
        NONE(false), PAREN(false), BACKTICK(false), ARITHMETIC_EXPANSION(true), ARITHMETIC_COMMAND(true), CONDITIONAL(
                true), LET(true);

        private final boolean evaluatesArithmetic;

        Closer(boolean evaluatesArithmetic) {
            this.evaluatesArithmetic = evaluatesArithmetic;
        }
    }

    /** One context: the top level, a command substitution, or an arithmetic context. */
    private static final class Frame {
        private final Closer closer;
        private Quote quote = Quote.NONE;
        private int parenDepth;

        Frame(Closer closer) {
            this.closer = closer;
        }
    }
}
