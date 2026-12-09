package io.nncdevel.utcp.http;

import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.security.TrustBoundary;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import org.jspecify.annotations.Nullable;

/** Status and header checks shared by the protocols of this module. */
final class HttpResponses {

    /** The status code of a rejected credential. */
    static final int UNAUTHORIZED = 401;

    private static final int STATUS_CLASS_DIVISOR = 100;

    private static final int SUCCESS_CLASS = 2;

    /** Longer error bodies are cut, so that a large error page does not flood the message. */
    private static final int MAX_BODY_EXCERPT = 200;

    /** How much of a streamed error response is read for the exception message. */
    private static final int MAX_ERROR_BODY_BYTES = 1024;

    private HttpResponses() {
        throw new AssertionError("not instantiable");
    }

    /**
     * Tells whether a status code is in the 2xx class.
     *
     * @param status the status code
     * @return {@code true} for success
     */
    static boolean isSuccess(int status) {
        return status / STATUS_CLASS_DIVISOR == SUCCESS_CLASS;
    }

    /**
     * Creates the exception for a response that is not a success.
     *
     * @param context what the request was for
     * @param response the response
     * @param body the response body, or {@code null} when it was not read
     * @return the exception; its message contains the status, the URL without query, and the start of the body
     */
    static UtcpException statusError(String context, HttpResponse<?> response, @Nullable String body) {
        StringBuilder message = new StringBuilder();
        message.append(context).append(" to ").append(TrustBoundary.redact(response.uri()))
                .append(" failed with status ")
                .append(response.statusCode());
        if (body != null && !body.isBlank()) {
            message.append(": ");
            excerpt(body).codePoints().forEach(c -> message.appendCodePoint(printable(c)));
        }
        return new UtcpException(message.toString());
    }

    private static String excerpt(String body) {
        if (body.length() <= MAX_BODY_EXCERPT) {
            return body;
        }
        return body.substring(0, MAX_BODY_EXCERPT) + "...";
    }

    /** Replaces a control character with a space, so that the message stays on one line. */
    private static int printable(int codePoint) {
        if (Character.isISOControl(codePoint)) {
            return ' ';
        }
        return codePoint;
    }

    /**
     * Reads the start of a streamed error body and closes the stream.
     *
     * @param body the response body
     * @return up to {@value #MAX_ERROR_BODY_BYTES} bytes decoded as UTF-8
     * @throws IOException if reading fails
     */
    static String readErrorBody(InputStream body) throws IOException {
        try (body) {
            return new String(body.readNBytes(MAX_ERROR_BODY_BYTES), StandardCharsets.UTF_8);
        }
    }

    /**
     * Returns the media type of the response, from {@link RequestFactory#mediaType(String)}.
     *
     * @param response the response
     * @return the media type, empty when the response has no {@code Content-Type}
     */
    static String mediaType(HttpResponse<?> response) {
        return RequestFactory.mediaType(response.headers().firstValue("Content-Type").orElse(""));
    }
}
