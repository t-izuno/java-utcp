package io.nncdevel.utcp.cli;

import io.nncdevel.utcp.json.JsonCodec;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Binds the tool arguments of one script to environment variables.
 *
 * <p>
 * Every variable name carries a random nonce chosen per script, so that a command template cannot contain a literal
 * reference to a binding variable: such a reference would be expanded where the shell does not quote it. Not safe for
 * concurrent use; create one instance per script.
 */
final class ArgumentBindings {

    private static final String PLACEHOLDER_START = "UTCP_ARG_";
    private static final String PLACEHOLDER_END = "_UTCP_END";

    private static final String PREFIX = "__UTCP_ARG_";
    private static final int NONCE_BYTES = 8;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final Map<String, ?> toolArgs;
    private final JsonCodec codec;
    private final String nonce;
    private final Map<String, String> environment = new LinkedHashMap<>();

    /**
     * Creates bindings with a fresh nonce.
     *
     * @param toolArgs the tool arguments
     * @param codec writes object and array arguments as JSON
     */
    ArgumentBindings(Map<String, ?> toolArgs, JsonCodec codec) {
        this(toolArgs, codec, newNonce());
    }

    /**
     * Creates bindings with a given nonce.
     *
     * @param toolArgs the tool arguments
     * @param codec writes object and array arguments as JSON
     * @param nonce letters and digits that make the variable names unpredictable
     */
    ArgumentBindings(Map<String, ?> toolArgs, JsonCodec codec, String nonce) {
        this.toolArgs = toolArgs;
        this.codec = Objects.requireNonNull(codec, "codec");
        this.nonce = nonce;
    }

    /**
     * Reads the placeholder {@code UTCP_ARG_<name>_UTCP_END} that starts at an index. The name is one or more ASCII
     * letters, ASCII digits, or underscores and ends at the first {@code _UTCP_END} after its first character, so that
     * adjacent placeholders stay apart.
     *
     * @param command the command
     * @param start the index
     * @return the placeholder, or {@code null} when none starts at the index
     */
    static @Nullable Placeholder placeholderAt(String command, int start) {
        if (!command.startsWith(PLACEHOLDER_START, start)) {
            return null;
        }
        int nameStart = start + PLACEHOLDER_START.length();
        int nameEnd = nameStart;
        while (nameEnd < command.length() && isNameCharacter(command.charAt(nameEnd))) {
            nameEnd++;
            if (command.startsWith(PLACEHOLDER_END, nameEnd)) {
                int end = nameEnd + PLACEHOLDER_END.length();
                return new Placeholder(command.substring(start, end), command.substring(nameStart, nameEnd), end);
            }
        }
        return null;
    }

    private static boolean isNameCharacter(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_';
    }

    /**
     * Returns the nonce of these bindings.
     *
     * @return the nonce
     */
    String nonce() {
        return nonce;
    }

    /**
     * Binds an argument and returns the name of the environment variable that carries its value.
     *
     * @param argName the argument name from a placeholder
     * @return the variable name
     * @throws IllegalArgumentException if the argument is missing or its value contains a NUL character
     */
    String bind(String argName) {
        String variable = PREFIX + nonce + "_" + argName;
        if (!environment.containsKey(variable)) {
            if (!toolArgs.containsKey(argName)) {
                throw new IllegalArgumentException("Missing argument '" + argName + "' for placeholder UTCP_ARG_"
                        + argName + "_UTCP_END");
            }
            String value = toText(toolArgs.get(argName));
            if (value.indexOf('\0') >= 0) {
                throw new IllegalArgumentException("Argument '" + argName + "' contains a NUL character, which an"
                        + " environment variable cannot carry");
            }
            environment.put(variable, value);
        }
        return variable;
    }

    /**
     * Returns the variables bound so far.
     *
     * @return an unmodifiable copy, variable names to values
     */
    Map<String, String> environment() {
        return Map.copyOf(environment);
    }

    /**
     * Returns the name of a variable that only the script itself uses, inside the namespace of this nonce.
     *
     * @param suffix letters, digits and underscores
     * @return the variable name
     */
    String internalVariable(String suffix) {
        return "__UTCP_" + suffix + "_" + nonce;
    }

    private String toText(@Nullable Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof String s) {
            return s;
        }
        if (value instanceof BigDecimal decimal) {
            return decimal.toPlainString();
        }
        if (value instanceof Map<?, ?> || value instanceof List<?>) {
            return codec.writeJson(value);
        }
        return String.valueOf(value);
    }

    private static String newNonce() {
        byte[] bytes = new byte[NONCE_BYTES];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    /**
     * A placeholder in a command.
     *
     * @param text the whole placeholder
     * @param name the argument name
     * @param end the index after the placeholder
     */
    record Placeholder(String text, String name, int end) {
    }
}
