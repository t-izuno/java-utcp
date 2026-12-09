package io.nncdevel.utcp.data.variable;

import io.nncdevel.utcp.exception.UtcpException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Loads variables from a {@code .env} file.
 *
 * <p>
 * The file is read on every lookup so that edits take effect without recreating the client. Supported syntax:
 * {@code KEY=value} lines, an optional {@code export} prefix, {@code #} comment lines, inline comments after unquoted
 * values, single-quoted literal values, and double-quoted values with {@code \n}, {@code \r}, {@code \t}, {@code \"}
 * and {@code \\} escapes, which may span several lines. A quoted value that is never closed is an error rather than the
 * rest of the file, so that a missing quote does not silently swallow the following variables. Variable references
 * inside values are not expanded.
 *
 * @param envFilePath the path of the file; a relative path is resolved against the client's root directory
 */
public record DotEnvVariableLoader(String envFilePath) implements VariableLoader {

    /** The value of {@code variable_loader_type}. */
    public static final String TYPE = "dotenv";

    /** Validates the components. */
    public DotEnvVariableLoader {
        Objects.requireNonNull(envFilePath, "envFilePath");
    }

    @Override
    public String variableLoaderType() {
        return TYPE;
    }

    @Override
    public @Nullable String get(String key) {
        Path path = Path.of(envFilePath);
        if (!Files.isRegularFile(path)) {
            return null;
        }
        try {
            return parse(Files.readString(path, StandardCharsets.UTF_8)).get(key);
        } catch (IOException e) {
            throw new UtcpException("Failed to read the .env file " + envFilePath, e);
        }
    }

    @Override
    public VariableLoader resolveAgainst(Path baseDirectory) {
        Path path = Path.of(envFilePath);
        if (path.isAbsolute()) {
            return this;
        }
        return new DotEnvVariableLoader(baseDirectory.resolve(path).toString());
    }

    /**
     * Parses the content of a {@code .env} file.
     *
     * @param content the file content
     * @return the variables in file order; a later definition of the same key wins
     * @throws UtcpException if a quoted value is not closed before the end of the content
     */
    public static Map<String, String> parse(String content) {
        Map<String, String> result = new LinkedHashMap<>();
        String[] lines = lines(content);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].strip();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            if (line.startsWith("export ")) {
                line = line.substring("export ".length()).strip();
            }
            int eq = line.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String key = line.substring(0, eq).strip();
            String rest = line.substring(eq + 1).stripLeading();
            if (rest.startsWith("\"") || rest.startsWith("'")) {
                i = putQuoted(lines, i, key, rest, result);
            } else {
                result.put(key, stripInlineComment(rest).strip());
            }
        }
        return result;
    }

    /**
     * Stores a quoted value that may continue over the following lines.
     *
     * @return the index of the last line the value consumed
     */
    private static int putQuoted(String[] lines, int start, String key, String rest, Map<String, String> result) {
        char quote = rest.charAt(0);
        StringBuilder raw = new StringBuilder(rest.substring(1));
        int line = start;
        int end = closingQuote(raw, quote);
        while (end < 0 && line + 1 < lines.length) {
            line++;
            raw.append('\n').append(lines[line]);
            end = closingQuote(raw, quote);
        }
        if (end < 0) {
            // The key is named but the value is not: an unterminated value may hold a secret.
            throw new UtcpException("The quoted value of '" + key + "' starting on line " + (start + 1)
                    + " is not closed");
        }
        raw.setLength(end);
        String body = raw.toString();
        if (quote == '"') {
            body = unescape(body);
        }
        result.put(key, body);
        return line;
    }

    /**
     * Splits a text at every LF and drops a CR right before each LF. Empty lines are kept, and a CR that does not end a
     * line stays in the text.
     *
     * @param content the text
     * @return the lines
     */
    static String[] lines(String content) {
        List<String> lines = new ArrayList<>();
        int start = 0;
        int lineFeed = content.indexOf('\n');
        while (lineFeed >= 0) {
            int end = lineFeed;
            if (end > start && content.charAt(end - 1) == '\r') {
                end--;
            }
            lines.add(content.substring(start, end));
            start = lineFeed + 1;
            lineFeed = content.indexOf('\n', start);
        }
        lines.add(content.substring(start));
        return lines.toArray(String[]::new);
    }

    private static int closingQuote(CharSequence text, char quote) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\\' && quote == '"') {
                i++;
            } else if (c == quote) {
                return i;
            }
        }
        return -1;
    }

    private static String stripInlineComment(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (value.charAt(i) == '#' && (i == 0 || Character.isWhitespace(value.charAt(i - 1)))) {
                return value.substring(0, i);
            }
        }
        return value;
    }

    /**
     * Replaces the escape sequences of a double-quoted value. The value never ends in an unpaired backslash, because
     * {@link #closingQuote} pairs backslashes the same way and such a backslash would have escaped the closing quote.
     */
    private static String unescape(String value) {
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\\') {
                char next = value.charAt(++i);
                switch (next) {
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    case '"' -> sb.append('"');
                    case '\\' -> sb.append('\\');
                    default -> sb.append('\\').append(next);
                }
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
