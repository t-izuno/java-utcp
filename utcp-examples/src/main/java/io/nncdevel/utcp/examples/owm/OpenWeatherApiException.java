package io.nncdevel.utcp.examples.owm;

/**
 * Thrown when OpenWeatherMap answers with a status other than 2xx, such as 401 for a missing or invalid API key.
 */
public final class OpenWeatherApiException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** The HTTP status code of the response. */
    private final int status;

    /** The response body. */
    private final String body;

    /**
     * Creates the exception.
     *
     * @param status the HTTP status code of the response
     * @param body the response body, usually a JSON object with {@code cod} and {@code message}
     */
    public OpenWeatherApiException(int status, String body) {
        super("OpenWeatherMap answered with status " + status + ": " + body);
        this.status = status;
        this.body = body;
    }

    /**
     * Returns the HTTP status code of the response.
     *
     * @return the status code
     */
    public int status() {
        return status;
    }

    /**
     * Returns the response body.
     *
     * @return the body, never {@code null}
     */
    public String body() {
        return body;
    }
}
