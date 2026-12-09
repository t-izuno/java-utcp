package io.nncdevel.utcp.websocket;

import io.nncdevel.utcp.exception.UtcpException;
import java.io.Serial;

/**
 * The server answered the opening handshake with an HTTP status instead of upgrading the connection. The status lets
 * the protocol react to {@code 401} by dropping a cached OAuth2 token.
 */
final class HandshakeRejectedException extends UtcpException {

    @Serial
    private static final long serialVersionUID = 1L;

    /** The status code of the rejecting response. */
    private final int statusCode;

    /**
     * Creates the exception.
     *
     * @param statusCode the status code of the rejecting response
     * @param message the message
     */
    HandshakeRejectedException(int statusCode, String message) {
        super(message);
        this.statusCode = statusCode;
    }

    /**
     * Returns the status code of the rejecting response.
     *
     * @return the status code
     */
    int statusCode() {
        return statusCode;
    }
}
