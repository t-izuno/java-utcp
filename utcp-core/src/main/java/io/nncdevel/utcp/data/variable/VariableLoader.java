package io.nncdevel.utcp.data.variable;

import java.nio.file.Path;
import org.jspecify.annotations.Nullable;

/** A source of variable values, consulted after the config variables and before the environment. */
public interface VariableLoader {

    /**
     * Returns the loader type.
     *
     * @return the value of {@code variable_loader_type}
     */
    String variableLoaderType();

    /**
     * Returns the value of a variable.
     *
     * @param key the fully qualified (namespaced) variable name
     * @return the value, or {@code null} when this loader does not define the variable
     */
    @Nullable
    String get(String key);

    /**
     * Returns a loader whose relative paths are resolved against a base directory. Loaders without paths return
     * themselves.
     *
     * @param baseDirectory the client's root directory
     * @return the resolved loader
     */
    default VariableLoader resolveAgainst(Path baseDirectory) {
        return this;
    }
}
