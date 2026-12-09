package io.nncdevel.utcp.exception;

/** Thrown when a variable referenced by a call template cannot be resolved from any source. */
public class UtcpVariableNotFoundException extends UtcpException {

    private static final long serialVersionUID = 1L;

    /** The fully qualified (namespaced) name of the variable that was not found. */
    private final String variableName;

    /**
     * Creates the exception.
     *
     * @param variableName the fully qualified (namespaced) variable name that was not found
     */
    public UtcpVariableNotFoundException(String variableName) {
        super("Variable '" + variableName + "' is not defined in the config variables, the variable loaders, or the"
                + " environment");
        this.variableName = variableName;
    }

    /**
     * Returns the variable name that was not found.
     *
     * @return the fully qualified (namespaced) variable name
     */
    public String variableName() {
        return variableName;
    }
}
