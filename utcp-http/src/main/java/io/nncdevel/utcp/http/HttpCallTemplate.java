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
 * Call template of the {@code http} protocol: a manual discovered from a URL, or a tool called with one HTTP request.
 *
 * <p>
 * Tool arguments are routed in this order ({@code docs/protocols/http.md}, "Parameter Handling"): arguments named by a
 * {@code {name}} placeholder of {@link #url()} fill the placeholder, URL-encoded; the argument named by
 * {@link #bodyField()} becomes the request body; the arguments listed in {@link #headerFields()} become headers; every
 * remaining argument becomes a query parameter.
 *
 * @param name the call template name; for a manual call template, the manual name
 * @param httpMethod the HTTP method: {@code GET}, {@code POST}, {@code PUT}, {@code DELETE}, or {@code PATCH}
 * @param url the URL, possibly with {@code {name}} path placeholders
 * @param contentType the {@code Content-Type} of a request body
 * @param auth the authentication of the requests, or {@code null}
 * @param authTools the authentication applied to tools converted from an OpenAPI document, or {@code null}
 * @param headers static headers sent with every request, or {@code null}
 * @param bodyField the argument sent as the request body, or {@code null} for no body
 * @param headerFields the arguments sent as headers, or {@code null}
 * @param allowedCommunicationProtocols the protocol types tools of this manual may use, or {@code null}
 */
public record HttpCallTemplate(String name, String httpMethod, String url, String contentType, @Nullable Auth auth,
        @Nullable Auth authTools, @Nullable Map<String, String> headers, @Nullable String bodyField,
        @Nullable List<String> headerFields, @Nullable List<String> allowedCommunicationProtocols)
        implements
            CallTemplate {

    /** The value of {@code call_template_type}. */
    public static final String TYPE = "http";

    /** The method used when {@code http_method} is omitted. */
    public static final String DEFAULT_HTTP_METHOD = "GET";

    /** The content type used when {@code content_type} is omitted. */
    public static final String DEFAULT_CONTENT_TYPE = "application/json";

    /** The methods the API reference allows for {@code http_method}. */
    public static final Set<String> HTTP_METHODS = Set.of("GET", "POST", "PUT", "DELETE", "PATCH");

    /**
     * Validates and copies the components.
     *
     * @throws IllegalArgumentException if {@code httpMethod} is not one of {@link #HTTP_METHODS}
     */
    public HttpCallTemplate {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(httpMethod, "httpMethod");
        Objects.requireNonNull(url, "url");
        Objects.requireNonNull(contentType, "contentType");
        if (!HTTP_METHODS.contains(httpMethod)) {
            throw new IllegalArgumentException("Unsupported http_method: " + httpMethod);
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
