package io.nncdevel.utcp.spi;

import io.nncdevel.utcp.data.UtcpClientConfig;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Replaces variable references in call templates with their values. */
public interface VariableSubstitutor {

    /**
     * Substitutes variables in a JSON-like value.
     *
     * @param value a map, list, string, or other JSON value; map keys are not substituted
     * @param config the config that supplies variables and loaders
     * @param variableNamespace the manual name used as namespace, or {@code null}
     * @return a new value with every reference replaced
     * @throws io.nncdevel.utcp.exception.UtcpVariableNotFoundException if a variable has no value
     */
    @Nullable
    Object substitute(@Nullable Object value, UtcpClientConfig config, @Nullable String variableNamespace);

    /**
     * Lists the variables a value references.
     *
     * @param value a map, list, string, or other JSON value
     * @param variableNamespace the manual name used as namespace, or {@code null}
     * @return the fully qualified (namespaced) variable names, without duplicates, in order of appearance
     */
    List<String> findRequiredVariables(@Nullable Object value, @Nullable String variableNamespace);
}
