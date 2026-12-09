package io.nncdevel.utcp.exception;

/**
 * Thrown when a request would cross the client-enforced trust boundary of the UTCP specification.
 *
 * <p>
 * Examples are a plain HTTP URL to a non-loopback host, a redirect into loopback from a remote origin, a remote manual
 * that declares a loopback URL, or a header value that contains CR or LF.
 */
public final class UtcpSecurityException extends UtcpException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param message what was refused and in which context; never contains credentials
     */
    public UtcpSecurityException(String message) {
        super(message);
    }
}
