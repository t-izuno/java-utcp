package io.nncdevel.utcp.http;

import io.nncdevel.utcp.data.auth.ApiKeyAuth;
import io.nncdevel.utcp.data.auth.Auth;
import io.nncdevel.utcp.data.auth.BasicAuth;
import io.nncdevel.utcp.data.auth.OAuth2Auth;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.json.JsonCodec;
import io.nncdevel.utcp.security.CredentialLocations;
import io.nncdevel.utcp.security.HeaderValidator;
import io.nncdevel.utcp.security.OAuth2TokenClient;
import io.nncdevel.utcp.security.TrustBoundary;
import io.nncdevel.utcp.security.TrustBoundary.Transport;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.StringJoiner;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Builds HTTP requests from a {@link RequestSpec} and tool arguments, applying authentication and the request-side
 * rules of the trust boundary. Instances are stateless apart from the token cache of the {@link OAuth2TokenClient}, and
 * are safe for concurrent use.
 */
final class RequestFactory {

    private static final Pattern PATH_PLACEHOLDER = Pattern.compile("\\{([^{}]+)\\}");

    private static final String CONTENT_TYPE = "Content-Type";

    private static final String AUTHORIZATION = "Authorization";

    private static final String FORM_MEDIA_TYPE = "application/x-www-form-urlencoded";

    private final JsonCodec codec;

    private final OAuth2TokenClient tokens;

    /**
     * Creates a factory.
     *
     * @param codec writes JSON bodies and structured argument values
     * @param tokens fetches OAuth2 access tokens
     */
    RequestFactory(JsonCodec codec, OAuth2TokenClient tokens) {
        this.codec = Objects.requireNonNull(codec, "codec");
        this.tokens = Objects.requireNonNull(tokens, "tokens");
    }

    /**
     * Builds a request.
     *
     * <p>
     * Arguments fill the path placeholders first (percent-encoded, so a value cannot add path segments, a query, or an
     * authority), then the body field, then the header fields; the remaining arguments become query parameters
     * ({@code docs/protocols/http.md}, "Parameter Handling"). {@code null} arguments are left out, and a list becomes
     * one query parameter per element. Authentication is applied last, so it overrides a static header of the same
     * name.
     *
     * @param spec the request fields of the call template
     * @param args the tool arguments
     * @param timeout how long to wait for the response headers
     * @param context what the request is for; used in error messages
     * @return the request and the locations of its credentials
     * @throws io.nncdevel.utcp.exception.UtcpSecurityException if the URL is not allowed, became loopback through a
     *     placeholder, or a header name or value is invalid
     * @throws UtcpException if a path placeholder has no argument, the token request fails, or the JDK refuses a header
     * @throws IOException if the token request fails to send or receive
     * @throws InterruptedException if the thread is interrupted while fetching a token
     */
    PreparedRequest prepare(RequestSpec spec, Map<String, ?> args, Duration timeout, String context)
            throws IOException, InterruptedException {
        Map<String, @Nullable Object> remaining = new LinkedHashMap<>(args);
        String url = substitutePath(spec.urlTemplate(), remaining);

        String bodyField = spec.bodyField();
        Object body = bodyField == null ? null : remaining.remove(bodyField);

        Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        Map<String, String> staticHeaders = spec.headers();
        if (staticHeaders != null) {
            headers.putAll(staticHeaders);
        }
        List<String> headerFields = spec.headerFields();
        if (headerFields != null) {
            for (String field : headerFields) {
                Object value = remaining.remove(field);
                if (value != null) {
                    headers.put(field, toText(value));
                }
            }
        }

        List<String> query = new ArrayList<>();
        remaining.forEach((name, value) -> addQueryParameter(query, name, value));
        applyAuth(spec.auth(), headers, query);

        URI uri = TrustBoundary.requireAllowedUrl(appendQuery(url, query), Transport.HTTP, context);
        TrustBoundary.requireLoopbackDeclared(spec.urlTemplate(), uri, context);

        String contentType = headers.getOrDefault(CONTENT_TYPE, spec.contentType());
        HttpRequest.BodyPublisher publisher = HttpRequest.BodyPublishers.noBody();
        if (body != null) {
            headers.putIfAbsent(CONTENT_TYPE, contentType);
            publisher = HttpRequest.BodyPublishers.ofString(encodeBody(body, contentType), StandardCharsets.UTF_8);
        }
        headers.forEach(HeaderValidator::requireValid);

        HttpRequest.Builder builder = HttpRequest.newBuilder(uri).timeout(timeout).method(spec.method(), publisher);
        try {
            headers.forEach(builder::setHeader);
        } catch (IllegalArgumentException e) {
            // The JDK reserves headers such as Host and Content-Length; report the refusal as a call failure.
            throw new UtcpException("Header refused for " + context + ": " + e.getMessage(), e);
        }
        return new PreparedRequest(builder.build(), CredentialLocations.of(spec.auth()));
    }

    /**
     * Drops the cached token of an OAuth2 configuration after the server rejected it, so the next call fetches a new
     * one.
     *
     * @param auth the authentication of the rejected request, or {@code null}
     */
    void tokenRejected(@Nullable Auth auth) {
        if (auth instanceof OAuth2Auth oauth2) {
            tokens.invalidate(oauth2);
        }
    }

    /**
     * Converts an argument to the text sent in a path, header, or query parameter: strings as they are, numbers and
     * booleans in their JSON form, and objects and arrays as JSON.
     *
     * @param value the value
     * @return the text
     */
    String toText(Object value) {
        if (value instanceof String text) {
            return text;
        }
        if (value instanceof BigDecimal decimal) {
            return decimal.toPlainString();
        }
        if (value instanceof Number || value instanceof Boolean) {
            return String.valueOf(value);
        }
        return codec.writeJson(value);
    }

    private String substitutePath(String template, Map<String, @Nullable Object> remaining) {
        Matcher matcher = PATH_PLACEHOLDER.matcher(template);
        StringBuilder sb = new StringBuilder();
        while (matcher.find()) {
            String name = matcher.group(1);
            Object value = remaining.remove(name);
            if (value == null) {
                throw new UtcpException("Missing required path parameter: " + name);
            }
            matcher.appendReplacement(sb, Matcher.quoteReplacement(encode(toText(value))));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    private void addQueryParameter(List<String> query, String name, @Nullable Object value) {
        if (value instanceof List<?> list) {
            for (Object element : list) {
                if (element != null) {
                    query.add(encode(name) + "=" + encode(toText(element)));
                }
            }
        } else if (value != null) {
            query.add(encode(name) + "=" + encode(toText(value)));
        }
    }

    private void applyAuth(@Nullable Auth auth, Map<String, String> headers, List<String> query)
            throws IOException, InterruptedException {
        switch (auth) {
            case null -> {
                // No authentication.
            }
            case ApiKeyAuth apiKey -> {
                switch (apiKey.location()) {
                    case HEADER -> headers.put(apiKey.varName(), apiKey.apiKey());
                    case QUERY -> query.add(encode(apiKey.varName()) + "=" + encode(apiKey.apiKey()));
                    case COOKIE -> headers.put("Cookie", apiKey.varName() + "=" + apiKey.apiKey());
                }
            }
            case BasicAuth basic -> {
                String credentials = basic.username() + ":" + basic.password();
                headers.put(AUTHORIZATION, "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes(
                        StandardCharsets.UTF_8)));
            }
            case OAuth2Auth oauth2 -> headers.put(AUTHORIZATION, "Bearer " + tokens.accessToken(oauth2));
            default -> throw new UtcpException("Authentication type '" + auth.authType()
                    + "' is not supported by the HTTP protocols");
        }
    }

    private String encodeBody(Object body, String contentType) {
        String mediaType = mediaType(contentType);
        if (isJson(mediaType)) {
            return codec.writeJson(body);
        }
        if (mediaType.equals(FORM_MEDIA_TYPE) && body instanceof Map<?, ?> fields) {
            StringJoiner form = new StringJoiner("&");
            fields.forEach((name, value) -> {
                if (value != null) {
                    form.add(formEncode(String.valueOf(name)) + "=" + formEncode(toText(value)));
                }
            });
            return form.toString();
        }
        return body instanceof String text ? text : codec.writeJson(body);
    }

    /**
     * Returns the media type of a {@code Content-Type} value: lower case, without parameters.
     *
     * @param contentType the header value, possibly empty
     * @return the media type
     */
    static String mediaType(String contentType) {
        int semicolon = contentType.indexOf(';');
        return (semicolon < 0 ? contentType : contentType.substring(0, semicolon)).strip().toLowerCase(Locale.ROOT);
    }

    /**
     * Tells whether a media type is JSON: {@code application/json} or a {@code +json} suffix type.
     *
     * @param mediaType the media type from {@link #mediaType(String)}
     * @return {@code true} for JSON
     */
    static boolean isJson(String mediaType) {
        return mediaType.equals("application/json") || mediaType.endsWith("+json");
    }

    private static String appendQuery(String url, List<String> query) {
        if (query.isEmpty()) {
            return url;
        }
        int hash = url.indexOf('#');
        String base = hash < 0 ? url : url.substring(0, hash);
        String fragment = hash < 0 ? "" : url.substring(hash);
        String separator = base.indexOf('?') < 0 ? "?" : base.endsWith("?") || base.endsWith("&") ? "" : "&";
        return base + separator + String.join("&", query) + fragment;
    }

    /** Percent-encodes every character except the unreserved ones, so that a space becomes {@code %20}. */
    private static String encode(String value) {
        return formEncode(value).replace("+", "%20").replace("%7E", "~");
    }

    private static String formEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    /**
     * A request ready to send.
     *
     * @param request the request
     * @param credentials the credential locations that redirects must strip across origins
     */
    record PreparedRequest(HttpRequest request, CredentialLocations credentials) {
    }
}
