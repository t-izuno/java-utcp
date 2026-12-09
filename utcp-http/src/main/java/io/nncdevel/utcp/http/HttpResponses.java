package io.nncdevel.utcp.http;

import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.exception.UtcpSerializerValidationException;
import io.nncdevel.utcp.json.JsonCodec;
import io.nncdevel.utcp.security.TrustBoundary;
import io.nncdevel.utcp.spi.ResponseCap;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

/**
 * Status, header, and body handling shared by the protocols of this module.
 *
 * <p>
 * Tool results, manuals, and NDJSON lines are decoded with {@link #charset(HttpResponse)}: the {@code charset}
 * parameter of the {@code Content-Type} when present, otherwise UTF-8. Event streams are not, because the HTML Living
 * Standard (section 9.2.6) makes them UTF-8 whatever the header says. A charset the JVM does not know fails the call
 * rather than falling back, since decoding with a guessed charset would return a silently corrupted result. Error
 * bodies are the exception: they only feed the excerpt of an error message, and are decoded as UTF-8 so that a bad
 * charset cannot hide the status that failed.
 */
final class HttpResponses {

    /** The status code of a rejected credential. */
    static final int UNAUTHORIZED = 401;

    /**
     * The largest response body, in bytes, and the largest SSE event or NDJSON line, in characters (the cap shared by
     * all protocols). A fixed limit keeps a hostile server from exhausting memory without adding a setting.
     */
    static final int MAX_BODY_SIZE = ResponseCap.MAX_BUFFERED_BYTES;

    private static final String CONTENT_TYPE = "Content-Type";

    private static final String CHARSET = "charset";

    private static final String JSON_MEDIA_TYPE = "application/json";

    private static final String JSON_SUFFIX = "+json";

    private static final int STATUS_CLASS_DIVISOR = 100;

    private static final int SUCCESS_CLASS = 2;

    /** Longer error bodies are cut, so that a large error page does not flood the message. */
    private static final int MAX_BODY_EXCERPT = 200;

    /** How much of an error response is read for the exception message. */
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
     * @param body the start of the response body, or {@code null} when it was not read
     * @return the exception; its message contains the status, the redacted URL, and the start of the body
     */
    static UtcpException statusError(String context, HttpResponse<?> response, @Nullable String body) {
        StringBuilder message = new StringBuilder();
        message.append(context).append(" to ").append(TrustBoundary.redact(response.uri()))
                .append(" failed with status ")
                .append(response.statusCode());
        if (body != null && !body.isBlank()) {
            message.append(": ");
            excerpt(body).codePoints().forEach(c -> message.appendCodePoint(replaceControlCharacter(c)));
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
    private static int replaceControlCharacter(int codePoint) {
        if (Character.isISOControl(codePoint)) {
            return ' ';
        }
        return codePoint;
    }

    /**
     * Returns the charset of a response body.
     *
     * @param response the response
     * @return the charset named by the {@code charset} parameter of the {@code Content-Type}, or UTF-8 without one
     * @throws UtcpException if the parameter names a charset that is invalid or not supported by the JVM
     */
    static Charset charset(HttpResponse<?> response) {
        String name = charsetParameter(response.headers().firstValue(CONTENT_TYPE).orElse(""));
        if (name == null) {
            return StandardCharsets.UTF_8;
        }
        try {
            return Charset.forName(name);
        } catch (IllegalArgumentException e) {
            throw new UtcpException("The response declares the charset '" + name + "', which is not supported", e);
        }
    }

    /** Returns the value of the {@code charset} parameter of a {@code Content-Type}, without quotes, or null. */
    private static @Nullable String charsetParameter(String contentType) {
        int start = contentType.indexOf(';');
        while (start >= 0) {
            int end = contentType.indexOf(';', start + 1);
            if (end < 0) {
                end = contentType.length();
            }
            String parameter = contentType.substring(start + 1, end);
            int equals = parameter.indexOf('=');
            if (equals >= 0 && parameter.substring(0, equals).strip().equalsIgnoreCase(CHARSET)) {
                return unquote(parameter.substring(equals + 1).strip());
            }
            start = contentType.indexOf(';', end);
        }
        return null;
    }

    private static String unquote(String value) {
        if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
            return value.substring(1, value.length() - 1);
        }
        return value;
    }

    /**
     * Reads the start of an error body and closes the stream.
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
     * Reads a whole body and closes it.
     *
     * @param response the response with its body stream
     * @return the body decoded with {@link #charset(HttpResponse)}
     * @throws IOException if reading fails
     * @throws UtcpException if the body is longer than {@value #MAX_BODY_SIZE} bytes or its charset is not supported
     */
    static String readBody(HttpResponse<InputStream> response) throws IOException {
        try (InputStream body = response.body()) {
            Charset charset = charset(response);
            byte[] bytes = body.readNBytes(MAX_BODY_SIZE + 1);
            if (bytes.length > MAX_BODY_SIZE) {
                throw new UtcpException("The response body is longer than " + MAX_BODY_SIZE + " bytes");
            }
            return new String(bytes, charset);
        }
    }

    /**
     * Opens a reader of a streamed body in its charset.
     *
     * @param response the response with its body stream
     * @return a reader that decodes the body with {@link #charset(HttpResponse)}; closing it closes the body
     * @throws UtcpException if the charset is not supported; the body is closed first
     */
    static Reader reader(HttpResponse<InputStream> response) {
        try {
            return new InputStreamReader(response.body(), charset(response));
        } catch (UtcpException e) {
            closeQuietly(response.body());
            throw e;
        }
    }

    /**
     * Parses a text as JSON, or returns it unchanged when it is not JSON: a server may label a body as JSON and send
     * something else, and the text is still the tool's answer.
     *
     * @param codec the JSON codec
     * @param text the text
     * @return the parsed value, or the text
     */
    static @Nullable Object parseJsonOrText(JsonCodec codec, String text) {
        try {
            return codec.parseJson(text);
        } catch (UtcpSerializerValidationException e) {
            return text;
        }
    }

    /**
     * Closes a stream whose remaining content is no longer wanted.
     *
     * @param stream the stream
     */
    static void closeQuietly(Closeable stream) {
        try {
            stream.close();
        } catch (IOException e) {
            // Closing aborts the connection; there is nothing left to report to the caller.
        }
    }

    /**
     * Returns the media type of the response.
     *
     * @param response the response
     * @return the media type as {@link #mediaType(String)} returns it, empty when the response has no
     * {@code Content-Type}
     */
    static String mediaType(HttpResponse<?> response) {
        return mediaType(response.headers().firstValue(CONTENT_TYPE).orElse(""));
    }

    /**
     * Returns the media type of a {@code Content-Type} value: lower case, without parameters.
     *
     * @param contentType the header value, possibly empty
     * @return the media type
     */
    static String mediaType(String contentType) {
        int semicolon = contentType.indexOf(';');
        String type = contentType;
        if (semicolon >= 0) {
            type = contentType.substring(0, semicolon);
        }
        return type.strip().toLowerCase(Locale.ROOT);
    }

    /**
     * Tells whether a media type is JSON: {@code application/json} or a {@code +json} suffix type.
     *
     * @param mediaType the media type from {@link #mediaType(String)}
     * @return {@code true} for JSON
     */
    static boolean isJson(String mediaType) {
        return mediaType.equals(JSON_MEDIA_TYPE) || mediaType.endsWith(JSON_SUFFIX);
    }
}
