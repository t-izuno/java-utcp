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
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Replaces {@code ${VAR}} and {@code $VAR} references in JSON-like values.
 *
 * <p>
 * Maps and lists are walked recursively and copied; map keys and non-string values are left as they are. A string that
 * contains {@code $ref} is a JSON Schema or OpenAPI reference and is left untouched as a whole. Substituted values are
 * not scanned again, so a value containing {@code $} cannot pull in further variables.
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

    private static final Pattern VARIABLE = Pattern.compile("\\$\\{([a-zA-Z0-9_]+)\\}|\\$([a-zA-Z0-9_]+)");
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
        if (text.contains(REF_KEYWORD)) {
            return text;
        }
        Matcher matcher = VARIABLE.matcher(text);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String key = qualify(name(matcher), namespace);
            matcher.appendReplacement(out, Matcher.quoteReplacement(resolve(key, config)));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private void collect(@Nullable Object value, @Nullable String namespace, Set<String> found) {
        if (value instanceof String s) {
            if (!s.contains(REF_KEYWORD)) {
                Matcher matcher = VARIABLE.matcher(s);
                while (matcher.find()) {
                    found.add(qualify(name(matcher), namespace));
                }
            }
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

    private static String name(Matcher matcher) {
        String braced = matcher.group(1);
        return braced != null ? braced : Objects.requireNonNull(matcher.group(2));
    }

    private static String qualify(String name, @Nullable String namespace) {
        return namespace == null ? name : namespace.replace("_", "__") + "_" + name;
    }
}
