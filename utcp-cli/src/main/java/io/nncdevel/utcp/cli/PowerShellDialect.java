package io.nncdevel.utcp.cli;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Deque;
import java.util.List;

/**
 * Builds PowerShell scripts.
 *
 * <p>
 * Each step is dot-sourced, so it runs in the script scope and its location and variables persist into later steps; its
 * output is collected with {@code Out-String}, without the trailing line break. A step fails when it throws (the script
 * sets {@code $ErrorActionPreference} to {@code Stop}) or when a native program exits with a non-zero code. The script
 * is passed with {@code -EncodedCommand}, so that the Windows command line, which a program splits by its own rules,
 * never has to quote it.
 *
 * <p>
 * A placeholder becomes {@code ${env:VAR}}; the braces keep letters that follow the placeholder out of the variable
 * name. PowerShell expands that reference outside quotes and inside double quotes. Single-quoted strings and
 * single-quoted here-strings expand nothing, so a placeholder there is rejected. PowerShell's typographic quotes count
 * as quotes, sub-expressions ({@code $(...)}) inside double quotes start a new quoting context, and comments are
 * skipped.
 */
final class PowerShellDialect implements ShellDialect {

    private static final String SINGLE_QUOTES = "'‘’‚‛";
    private static final String DOUBLE_QUOTES = "\"“”„";
    private static final char ESCAPE = '`';
    private static final String SUB_EXPRESSION = "$(";
    private static final String BLOCK_COMMENT_START = "<#";
    private static final String BLOCK_COMMENT_END = "#>";

    /** The escape character and the character it escapes. */
    private static final int ESCAPE_SEQUENCE_LENGTH = 2;

    /** A quote doubled inside a string of the same kind, which stands for one quote. */
    private static final int DOUBLED_QUOTE_LENGTH = 2;

    /** The {@code @} and the quote that open a here-string. */
    private static final int HERE_STRING_START_LENGTH = 2;

    /** The line break, the quote and the {@code @} that close a here-string. */
    private static final int HERE_STRING_END_LENGTH = 3;

    private static final List<String> DEFAULT_INHERITED = List.of("PATH", "PATHEXT", "SYSTEMROOT", "SYSTEMDRIVE",
            "WINDIR", "COMSPEC", "TEMP", "TMP", "USERPROFILE", "USERNAME", "COMPUTERNAME",
            "HOMEDRIVE", "HOMEPATH", "APPDATA", "LOCALAPPDATA", "PROGRAMDATA", "PROGRAMFILES",
            "PROGRAMFILES(X86)", "PSMODULEPATH", "OS", "PROCESSOR_ARCHITECTURE",
            "NUMBER_OF_PROCESSORS", "HOME", "LANG");

    private final String executable;

    /**
     * Creates the dialect.
     *
     * @param executable the PowerShell program, such as {@code powershell.exe} or {@code pwsh}
     */
    PowerShellDialect(String executable) {
        this.executable = executable;
    }

    @Override
    public String substitute(String command, ArgumentBindings bindings) {
        Deque<Frame> frames = new ArrayDeque<>();
        frames.push(new Frame(false));
        StringBuilder out = new StringBuilder(command.length());
        int i = 0;
        while (i < command.length()) {
            ArgumentBindings.Placeholder placeholder = ArgumentBindings.placeholderAt(command, i);
            if (placeholder != null) {
                requireExpanding(frames.element().quote, placeholder.text());
                out.append("${env:").append(bindings.bind(placeholder.name())).append('}');
                i = placeholder.end();
            } else {
                i = advance(command, i, frames, out);
            }
        }
        return out.toString();
    }

    private static void requireExpanding(Quote quote, String placeholder) {
        if (quote == Quote.SINGLE || quote == Quote.SINGLE_HERE) {
            throw new IllegalArgumentException("Placeholder " + placeholder
                    + " appears inside a single-quoted PowerShell string, which does not expand variables;"
                    + " use a double-quoted string instead");
        }
    }

    @Override
    public ShellScript buildScript(List<CommandStep> steps, ArgumentBindings bindings) {
        StringBuilder script = new StringBuilder();
        script.append("$ErrorActionPreference = 'Stop'\n");
        script.append("[Console]::OutputEncoding = [System.Text.UTF8Encoding]::new($false)\n");
        for (int i = 0; i < steps.size(); i++) {
            script.append("$global:LASTEXITCODE = 0\n");
            script.append("$CMD_").append(i).append("_OUTPUT = (. {\n")
                    .append(substitute(steps.get(i).command(), bindings))
                    .append("\n} | Out-String).TrimEnd([char[]]\"`r`n\")\n");
            script.append("if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }\n");
        }
        for (int i = 0; i < steps.size(); i++) {
            if (ShellDialect.isAppended(steps, i)) {
                script.append("Write-Output $CMD_").append(i).append("_OUTPUT\n");
            }
        }
        script.append("exit 0\n");
        return new ShellScript(script.toString(), bindings.environment(), null);
    }

    @Override
    public List<String> commandLine(String script) {
        String encoded = Base64.getEncoder().encodeToString(script.getBytes(StandardCharsets.UTF_16LE));
        return List.of(executable, "-NoProfile", "-NonInteractive", "-EncodedCommand", encoded);
    }

    @Override
    public List<String> defaultInheritedVariables() {
        return DEFAULT_INHERITED;
    }

    /**
     * Copies the character (or escape sequence) at {@code i}, updates the quoting state, and returns the next index.
     */
    private static int advance(String command, int i, Deque<Frame> frames, StringBuilder out) {
        Frame frame = frames.element();
        char ch = command.charAt(i);
        return switch (frame.quote) {
            case SINGLE -> advanceInSingleQuotes(command, i, frame, out);
            case SINGLE_HERE -> {
                if (ch == '\n' && i + 1 < command.length() && isSingleQuote(command.charAt(i + 1))
                        && command.startsWith("@", i + 2)) {
                    frame.quote = Quote.NONE;
                    yield copy(command, i, HERE_STRING_END_LENGTH, out);
                }
                yield copy(command, i, 1, out);
            }
            case DOUBLE, DOUBLE_HERE -> advanceInDoubleQuotes(command, i, frames, out);
            case NONE -> advanceUnquoted(command, i, frames, out);
        };
    }

    private static int advanceInSingleQuotes(String command, int i, Frame frame, StringBuilder out) {
        if (!isSingleQuote(command.charAt(i))) {
            return copy(command, i, 1, out);
        }
        if (i + 1 < command.length() && isSingleQuote(command.charAt(i + 1))) {
            return copy(command, i, DOUBLED_QUOTE_LENGTH, out);
        }
        frame.quote = Quote.NONE;
        return copy(command, i, 1, out);
    }

    private static int advanceInDoubleQuotes(String command, int i, Deque<Frame> frames, StringBuilder out) {
        Frame frame = frames.element();
        char ch = command.charAt(i);
        if (ch == ESCAPE) {
            return copy(command, i, ESCAPE_SEQUENCE_LENGTH, out);
        }
        if (command.startsWith(SUB_EXPRESSION, i)) {
            frames.push(new Frame(true));
            return copy(command, i, SUB_EXPRESSION.length(), out);
        }
        if (frame.quote == Quote.DOUBLE_HERE) {
            if (ch == '\n' && i + 1 < command.length() && isDoubleQuote(command.charAt(i + 1))
                    && command.startsWith("@", i + 2)) {
                frame.quote = Quote.NONE;
                return copy(command, i, HERE_STRING_END_LENGTH, out);
            }
            return copy(command, i, 1, out);
        }
        if (isDoubleQuote(ch)) {
            if (i + 1 < command.length() && isDoubleQuote(command.charAt(i + 1))) {
                return copy(command, i, DOUBLED_QUOTE_LENGTH, out);
            }
            frame.quote = Quote.NONE;
        }
        return copy(command, i, 1, out);
    }

    private static int advanceUnquoted(String command, int i, Deque<Frame> frames, StringBuilder out) {
        Frame frame = frames.element();
        char ch = command.charAt(i);
        if (ch == ESCAPE) {
            return copy(command, i, ESCAPE_SEQUENCE_LENGTH, out);
        }
        if (ch == '@' && i + 1 < command.length() && startsHereString(command, i + 1)) {
            if (isSingleQuote(command.charAt(i + 1))) {
                frame.quote = Quote.SINGLE_HERE;
            } else {
                frame.quote = Quote.DOUBLE_HERE;
            }
            return copy(command, i, HERE_STRING_START_LENGTH, out);
        }
        if (command.startsWith(BLOCK_COMMENT_START, i)) {
            return copyBlockComment(command, i, out);
        }
        if (startsLineComment(command, i)) {
            return copyLineComment(command, i, out);
        }
        if (isSingleQuote(ch)) {
            frame.quote = Quote.SINGLE;
        } else if (isDoubleQuote(ch)) {
            frame.quote = Quote.DOUBLE;
        } else if (ch == '(') {
            frame.parenDepth++;
        } else if (ch == ')') {
            closeParen(frames);
        }
        return copy(command, i, 1, out);
    }

    /** Tells whether a {@code #} at {@code i} starts a line comment: it must begin a token. */
    private static boolean startsLineComment(String command, int i) {
        if (command.charAt(i) != '#') {
            return false;
        }
        return i == 0 || Character.isWhitespace(command.charAt(i - 1))
                || ";|&(){}".indexOf(command.charAt(i - 1)) >= 0;
    }

    /** Tells whether a quote at {@code i} opens a here-string: the quote must end its line. */
    private static boolean startsHereString(String command, int i) {
        char quote = command.charAt(i);
        if (!isSingleQuote(quote) && !isDoubleQuote(quote)) {
            return false;
        }
        int next = i + 1;
        while (next < command.length() && (command.charAt(next) == ' ' || command.charAt(next) == '\t')) {
            next++;
        }
        return next < command.length() && (command.charAt(next) == '\n' || command.charAt(next) == '\r');
    }

    /** Copies a block comment through its closing {@code #>}, or to the end of the command when it is unclosed. */
    private static int copyBlockComment(String command, int i, StringBuilder out) {
        int end = command.indexOf(BLOCK_COMMENT_END, i + BLOCK_COMMENT_START.length());
        if (end < 0) {
            return copy(command, i, command.length() - i, out);
        }
        return copy(command, i, end + BLOCK_COMMENT_END.length() - i, out);
    }

    private static int copyLineComment(String command, int i, StringBuilder out) {
        return ScriptTextUtils.copyLineComment(command, i, out);
    }

    private static void closeParen(Deque<Frame> frames) {
        Frame frame = frames.element();
        if (frame.parenDepth > 0) {
            frame.parenDepth--;
        } else if (frame.subExpression) {
            frames.pop();
        }
    }

    private static boolean isSingleQuote(char ch) {
        return SINGLE_QUOTES.indexOf(ch) >= 0;
    }

    private static boolean isDoubleQuote(char ch) {
        return DOUBLE_QUOTES.indexOf(ch) >= 0;
    }

    private static int copy(String command, int i, int length, StringBuilder out) {
        return ScriptTextUtils.copy(command, i, length, out);
    }

    /** The quoting state inside one context. */
    private enum Quote {
        NONE, DOUBLE, SINGLE, DOUBLE_HERE, SINGLE_HERE
    }

    /** One context: the top level, or a sub-expression inside a double-quoted string. */
    private static final class Frame {
        private final boolean subExpression;
        private Quote quote = Quote.NONE;
        private int parenDepth;

        Frame(boolean subExpression) {
            this.subExpression = subExpression;
        }
    }
}
