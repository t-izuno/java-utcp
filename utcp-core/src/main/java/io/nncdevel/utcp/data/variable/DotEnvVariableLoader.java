package io.nncdevel.utcp.data.variable;

import io.nncdevel.utcp.exception.UtcpException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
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
 * and {@code \\} escapes, which may span several lines. Variable references inside values are not expanded.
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
        return path.isAbsolute() ? this : new DotEnvVariableLoader(baseDirectory.resolve(path).toString());
    }

    /**
     * Parses the content of a {@code .env} file.
     *
     * @param content the file content
     * @return the variables in file order; a later definition of the same key wins
     */
    public static Map<String, String> parse(String content) {
        Map<String, String> result = new LinkedHashMap<>();
        String[] lines = content.split("\r?\n", -1);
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
                char quote = rest.charAt(0);
                StringBuilder raw = new StringBuilder(rest.substring(1));
                int end = closingQuote(raw, quote);
                while (end < 0 && i + 1 < lines.length) {
                    i++;
                    raw.append('\n').append(lines[i]);
                    end = closingQuote(raw, quote);
                }
                String body = end < 0 ? raw.toString() : raw.substring(0, end);
                result.put(key, quote == '"' ? unescape(body) : body);
            } else {
                result.put(key, stripInlineComment(rest).strip());
            }
        }
        return result;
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

    private static String unescape(String value) {
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\\' && i + 1 < value.length()) {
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
