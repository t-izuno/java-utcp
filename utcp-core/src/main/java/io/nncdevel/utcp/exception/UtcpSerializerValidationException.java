package io.nncdevel.utcp.exception;

/** Thrown when a map, JSON or YAML document does not match the UTCP data model. */
public class UtcpSerializerValidationException extends UtcpException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param message what is invalid, including the location of the invalid field
     */
    public UtcpSerializerValidationException(String message) {
        super(message);
    }

    /**
     * Creates the exception with a cause.
     *
     * @param message what is invalid
     * @param cause the cause
     */
    public UtcpSerializerValidationException(String message, Throwable cause) {
        super(message, cause);
    }
}
