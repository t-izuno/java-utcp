package io.nncdevel.utcp.impl;

import io.nncdevel.utcp.data.UtcpClientConfig;
import io.nncdevel.utcp.data.variable.VariableLoader;
import io.nncdevel.utcp.exception.UtcpVariableNotFoundException;
import io.nncdevel.utcp.spi.VariableSubstitutor;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * Replaces {@code ${VAR}} and {@code $VAR} references in JSON-like values.
 *
 * <p>
 * Maps and lists are walked recursively and copied; map keys and non-string values are left as they are. A string that
 * contains {@code $ref} not followed by a name character is a JSON Schema or OpenAPI reference and is left untouched as
 * a whole; a variable such as {@code $refresh_token} is substituted. Substituted values are not scanned again, so a
 * value containing {@code $} cannot pull in further variables.
 *
 * <p>
 * With a namespace (the manual name), a reference {@code VAR} is looked up under {@code namespace.replace("_", "__") +
 * "_" + VAR}, for example {@code weather__api_API_KEY} for manual {@code weather_api}, so that manuals cannot read each
 * other's variables. Doubling the underscores keeps the mapping unambiguous: {@code a_b} + {@code C} and {@code a} +
 * {@code b_C} would otherwise both become {@code a_b_C}. Without a namespace the name is used as it is. The value is
 * taken from the first source that defines the key: the config {@code variables}, then each of
 * {@code load_variables_from} in order, then the environment.
 */
public final class DefaultVariableSubstitutor implements VariableSubstitutor {

    private static final String REF_KEYWORD = "$ref";

    private final Function<String, @Nullable String> environment;

    /** Creates a substitutor that reads environment variables through {@link System#getenv(String)}. */
    public DefaultVariableSubstitutor() {
        this(System::getenv);
    }

    /**
     * Creates a substitutor with another environment, for example a fixed map in tests.
     *
     * @param environment returns the value of an environment variable, or {@code null} when it is not set
     */
    public DefaultVariableSubstitutor(Function<String, @Nullable String> environment) {
        this.environment = Objects.requireNonNull(environment, "environment");
    }

    @Override
    public @Nullable Object substitute(@Nullable Object value, UtcpClientConfig config,
            @Nullable String variableNamespace) {
        if (value instanceof String s) {
            return substituteString(s, config, variableNamespace);
        }
        if (value instanceof Map<?, ?> map) {
            Map<Object, @Nullable Object> out = new LinkedHashMap<>();
            map.forEach((k, v) -> out.put(k, substitute(v, config, variableNamespace)));
            return out;
        }
        if (value instanceof List<?> list) {
            List<@Nullable Object> out = new ArrayList<>(list.size());
            list.forEach(item -> out.add(substitute(item, config, variableNamespace)));
            return out;
        }
        return value;
    }

    @Override
    public List<String> findRequiredVariables(@Nullable Object value, @Nullable String variableNamespace) {
        Set<String> found = new LinkedHashSet<>();
        collect(value, variableNamespace, found);
        return List.copyOf(found);
    }

    private String substituteString(String text, UtcpClientConfig config, @Nullable String namespace) {
        if (isSchemaReference(text)) {
            return text;
        }
        StringBuilder out = new StringBuilder();
        int copied = 0;
        for (Reference reference : findReferences(text)) {
            out.append(text, copied, reference.start()).append(resolve(qualify(reference.name(), namespace), config));
            copied = reference.end();
        }
        return out.append(text, copied, text.length()).toString();
    }

    private void collect(@Nullable Object value, @Nullable String namespace, Set<String> found) {
        if (value instanceof String s && !isSchemaReference(s)) {
            findReferences(s).forEach(reference -> found.add(qualify(reference.name(), namespace)));
        } else if (value instanceof Map<?, ?> map) {
            map.values().forEach(v -> collect(v, namespace, found));
        } else if (value instanceof List<?> list) {
            list.forEach(item -> collect(item, namespace, found));
        }
    }

    private String resolve(String key, UtcpClientConfig config) {
        String value = config.variables().get(key);
        if (value != null) {
            return value;
        }
        for (VariableLoader loader : config.loadVariablesFrom()) {
            value = loader.get(key);
            if (value != null) {
                return value;
            }
        }
        value = environment.apply(key);
        if (value != null) {
            return value;
        }
        throw new UtcpVariableNotFoundException(key);
    }

    /**
     * Tells whether a string holds the JSON Schema keyword {@code $ref}: the text {@code $ref} not followed by a name
     * character, so that a variable such as {@code $refresh_token} does not count.
     *
     * @param text the string
     * @return {@code true} if the string holds the keyword
     */
    static boolean isSchemaReference(String text) {
        int index = text.indexOf(REF_KEYWORD);
        while (index >= 0) {
            int end = index + REF_KEYWORD.length();
            if (end == text.length() || !isNameCharacter(text.charAt(end))) {
                return true;
            }
            index = text.indexOf(REF_KEYWORD, index + 1);
        }
        return false;
    }

    private static String qualify(String name, @Nullable String namespace) {
        if (namespace == null) {
            return name;
        }
        return namespace.replace("_", "__") + "_" + name;
    }

    /**
     * Lists the {@code ${NAME}} and {@code $NAME} references of a string from left to right. A {@code $} that starts no
     * reference, including an unterminated {@code ${NAME}}, is ordinary text, and the search goes on at the next
     * character. References do not overlap: the search resumes after the end of each one.
     */
    private static List<Reference> findReferences(String text) {
        List<Reference> references = new ArrayList<>();
        int dollar = text.indexOf('$');
        while (dollar >= 0) {
            Reference reference = referenceAt(text, dollar);
            int next = dollar + 1;
            if (reference != null) {
                references.add(reference);
                next = reference.end();
            }
            dollar = text.indexOf('$', next);
        }
        return references;
    }

    /** Returns the reference that starts with the {@code $} at {@code dollar}, or {@code null} when none does. */
    private static @Nullable Reference referenceAt(String text, int dollar) {
        int nameStart = dollar + 1;
        if (nameStart < text.length() && text.charAt(nameStart) == '{') {
            return bracedReferenceAt(text, dollar);
        }
        int nameEnd = nameEnd(text, nameStart);
        if (nameEnd == nameStart) {
            return null;
        }
        return new Reference(dollar, nameEnd, text.substring(nameStart, nameEnd));
    }

    private static @Nullable Reference bracedReferenceAt(String text, int dollar) {
        int nameStart = dollar + 2;
        int nameEnd = nameEnd(text, nameStart);
        if (nameEnd == nameStart || nameEnd == text.length() || text.charAt(nameEnd) != '}') {
            return null;
        }
        return new Reference(dollar, nameEnd + 1, text.substring(nameStart, nameEnd));
    }

    private static int nameEnd(String text, int start) {
        int end = start;
        while (end < text.length() && isNameCharacter(text.charAt(end))) {
            end++;
        }
        return end;
    }

    /** Tests if a character may appear in a variable name: ASCII letters, ASCII digits, and the underscore. */
    private static boolean isNameCharacter(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_';
    }

    /**
     * One reference.
     *
     * @param start the index of its {@code $}
     * @param end the index after its last character
     * @param name the variable name
     */
    private record Reference(int start, int end, String name) {
    }
}
