package io.nncdevel.utcp.http;

import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.auth.Auth;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Call template of the {@code streamable_http} protocol: a tool whose response body is delivered in parts as it
 * arrives.
 *
 * <p>
 * Arguments are routed as for {@link HttpCallTemplate}. How the body is split depends on the response
 * {@code Content-Type} ({@code docs/protocols/streamable-http.md}, "Response Handling"): one value per line for
 * {@code application/x-ndjson}, one value for {@code application/json}, and {@code byte[]} chunks of at most
 * {@link #chunkSize()} bytes for anything else.
 *
 * @param name the call template name; for a manual call template, the manual name
 * @param url the URL, possibly with {@code {name}} path placeholders
 * @param httpMethod the HTTP method: {@code GET} or {@code POST}
 * @param contentType the {@code Content-Type} of a request body
 * @param chunkSize the largest binary chunk in bytes; must be positive
 * @param timeout how long to wait for the response headers in milliseconds; must be positive
 * @param headers static headers sent with every request, or {@code null}
 * @param auth the authentication of the requests, or {@code null}
 * @param bodyField the argument sent as the request body, or {@code null} for no body
 * @param headerFields the arguments sent as headers, or {@code null}
 * @param allowedCommunicationProtocols the protocol types tools of this manual may use, or {@code null}
 */
public record StreamableHttpCallTemplate(String name, String url, String httpMethod, String contentType, int chunkSize,
        int timeout, @Nullable Map<String, String> headers, @Nullable Auth auth, @Nullable String bodyField,
        @Nullable List<String> headerFields, @Nullable List<String> allowedCommunicationProtocols)
        implements
            CallTemplate {

    /** The value of {@code call_template_type}. */
    public static final String TYPE = "streamable_http";

    /** The methods the API reference allows for {@code http_method}. */
    public static final Set<String> HTTP_METHODS = Set.of("GET", "POST");

    /** The content type used when {@code content_type} is omitted. */
    public static final String DEFAULT_CONTENT_TYPE = "application/octet-stream";

    /** The chunk size used when {@code chunk_size} is omitted, in bytes. */
    public static final int DEFAULT_CHUNK_SIZE = 4096;

    /** The timeout used when {@code timeout} is omitted, in milliseconds. */
    public static final int DEFAULT_TIMEOUT = 60_000;

    /**
     * Validates and copies the components.
     *
     * @throws IllegalArgumentException if {@code httpMethod} is not {@code GET} or {@code POST}, or {@code chunkSize}
     *     or {@code timeout} is not positive
     */
    public StreamableHttpCallTemplate {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(url, "url");
        Objects.requireNonNull(httpMethod, "httpMethod");
        Objects.requireNonNull(contentType, "contentType");
        if (!HTTP_METHODS.contains(httpMethod)) {
            throw new IllegalArgumentException("Unsupported http_method: " + httpMethod);
        }
        if (chunkSize <= 0) {
            throw new IllegalArgumentException("chunk_size must be positive: " + chunkSize);
        }
        if (timeout <= 0) {
            throw new IllegalArgumentException("timeout must be positive: " + timeout);
        }
        if (headers != null) {
            headers = Collections.unmodifiableMap(new LinkedHashMap<>(headers));
        }
        if (headerFields != null) {
            headerFields = List.copyOf(headerFields);
        }
        if (allowedCommunicationProtocols != null) {
            allowedCommunicationProtocols = List.copyOf(allowedCommunicationProtocols);
        }
    }

    @Override
    public String callTemplateType() {
        return TYPE;
    }

    /**
     * Returns the part of this template that turns arguments into a request.
     *
     * @return the request fields
     */
    RequestSpec requestSpec() {
        return new RequestSpec(httpMethod, url, headers, bodyField, headerFields, contentType, auth);
    }
}
