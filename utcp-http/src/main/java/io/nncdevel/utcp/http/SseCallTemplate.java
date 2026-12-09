package io.nncdevel.utcp.http;

import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.auth.Auth;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Call template of the {@code sse} protocol: a tool whose results arrive as Server-Sent Events.
 *
 * <p>
 * Arguments are routed as for {@link HttpCallTemplate}. The request is a {@code GET}, or a {@code POST} when the call
 * carries a body.
 *
 * @param name the call template name; for a manual call template, the manual name
 * @param url the event stream URL, possibly with {@code {name}} path placeholders
 * @param eventType the only event type delivered, or {@code null} for every type; events without an {@code event:}
 *     field have the type {@code message}
 * @param reconnect whether a stream that drops is reopened (only for calls without a request body)
 * @param retryTimeout the delay before reconnecting in milliseconds, until the server sends a {@code retry:} field;
 *     must not be negative
 * @param auth the authentication of the requests, or {@code null}
 * @param headers static headers sent with every request, or {@code null}
 * @param bodyField the argument sent as the request body, or {@code null} for no body
 * @param headerFields the arguments sent as headers, or {@code null}
 * @param allowedCommunicationProtocols the protocol types tools of this manual may use, or {@code null}
 */
public record SseCallTemplate(String name, String url, @Nullable String eventType, boolean reconnect, int retryTimeout,
        @Nullable Auth auth, @Nullable Map<String, String> headers, @Nullable String bodyField,
        @Nullable List<String> headerFields, @Nullable List<String> allowedCommunicationProtocols)
        implements
            CallTemplate {

    /** The value of {@code call_template_type}. */
    public static final String TYPE = "sse";

    /** The reconnection delay used when {@code retry_timeout} is omitted, in milliseconds. */
    public static final int DEFAULT_RETRY_TIMEOUT = 30_000;

    /**
     * Validates and copies the components.
     *
     * @throws IllegalArgumentException if {@code retryTimeout} is negative
     */
    public SseCallTemplate {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(url, "url");
        if (retryTimeout < 0) {
            throw new IllegalArgumentException("retry_timeout must not be negative: " + retryTimeout);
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
     * @param method the HTTP method of the request
     * @param extraHeaders headers added after the static headers
     * @return the request fields
     */
    RequestSpec requestSpec(String method, Map<String, String> extraHeaders) {
        Map<String, String> all = new LinkedHashMap<>();
        if (headers != null) {
            all.putAll(headers);
        }
        all.putAll(extraHeaders);
        return new RequestSpec(method, url, all, bodyField, headerFields, HttpCallTemplate.DEFAULT_CONTENT_TYPE, auth);
    }
}
