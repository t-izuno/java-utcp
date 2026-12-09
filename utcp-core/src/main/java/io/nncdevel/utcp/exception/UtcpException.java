package io.nncdevel.utcp.exception;

/** Base class of the exceptions defined by this library. */
public class UtcpException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates an exception with a message.
     *
     * @param message the detail message
     */
    public UtcpException(String message) {
        super(message);
    }

    /**
     * Creates an exception with a message and a cause.
     *
     * @param message the detail message
     * @param cause the cause
     */
    public UtcpException(String message, Throwable cause) {
        super(message, cause);
    }
}
