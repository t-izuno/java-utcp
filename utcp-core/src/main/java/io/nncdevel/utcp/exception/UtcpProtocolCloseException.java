package io.nncdevel.utcp.exception;

import java.util.List;

/** Thrown when one or more communication protocols fail to close. The individual failures are suppressed. */
public final class UtcpProtocolCloseException extends UtcpException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception from the individual close failures.
     *
     * @param failures the failures, added as suppressed exceptions
     * @param total the number of protocols that were asked to close, the failed ones included
     */
    public UtcpProtocolCloseException(List<? extends Throwable> failures, int total) {
        super(failures.size() + " of " + total + " communication protocols failed to close");
        failures.forEach(this::addSuppressed);
    }
}
