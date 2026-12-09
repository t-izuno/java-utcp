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
import java.util.Map;
import java.util.Objects;
import java.util.StringJoiner;
import java.util.TreeMap;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;

/**
 * Builds HTTP requests from a {@link RequestSpec} and tool arguments, applying authentication and the request-side
 * rules of the trust boundary. Instances are stateless apart from the token cache of the {@link OAuth2TokenClient}, and
 * are safe for concurrent use.
 */
final class RequestFactory {

    private static final String CONTENT_TYPE = "Content-Type";

    private static final String AUTHORIZATION = "Authorization";

    private static final String FORM_MEDIA_TYPE = "application/x-www-form-urlencoded";

    private static final String ENCODED_DOT = "%2E";

    private final JsonCodec codec;

    private final OAuth2TokenClient tokens;

    /**
     * Creates a factory.
     *
     * @param codec writes JSON bodies and structured argument values
     * @param tokens fetches OAuth2 access tokens
     */
    RequestFactory(JsonCodec codec, OAuth2TokenClient tokens) {
        this.codec = codec;
        this.tokens = tokens;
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
     * @throws UtcpException if a path placeholder has no argument, an object or array body has a media type other than
     *     JSON or form, the token request fails, or the JDK refuses a header
     * @throws IOException if the token request fails to send or receive
     * @throws InterruptedException if the thread is interrupted while fetching a token
     */
    PreparedRequest prepare(RequestSpec spec, Map<String, ?> args, Duration timeout, String context)
            throws IOException, InterruptedException {
        Map<String, @Nullable Object> remaining = new LinkedHashMap<>(args);
        String url = substitutePath(spec.urlTemplate(), remaining);

        String bodyField = spec.bodyField();
        Object body = null;
        if (bodyField != null) {
            body = remaining.remove(bodyField);
        }

        Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        Map<String, String> staticHeaders = spec.headers();
        if (staticHeaders != null) {
            headers.putAll(staticHeaders);
        }
        for (String field : Objects.requireNonNullElse(spec.headerFields(), List.<String>of())) {
            Object value = remaining.remove(field);
            if (value != null) {
                headers.put(field, toText(value));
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
            publisher = HttpRequest.BodyPublishers.ofString(encodeBody(body, contentType, context),
                    StandardCharsets.UTF_8);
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
     * Drops the cached token of an OAuth2 configuration when the server rejected it with 401, so the next call fetches
     * a new one.
     *
     * @param auth the authentication of the request, or {@code null}
     * @param statusCode the status code of the response
     */
    void tokenRejected(@Nullable Auth auth, int statusCode) {
        if (statusCode == HttpResponses.UNAUTHORIZED && auth instanceof OAuth2Auth oauth2) {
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
        return replacePathPlaceholders(template, name -> {
            Object value = remaining.remove(name);
            if (value == null) {
                throw new UtcpException("Missing required path parameter: " + name);
            }
            return encodePathSegment(toText(value));
        });
    }

    /**
     * Percent-encodes a path argument. A whole value of {@code .} or {@code ..} would be a dot segment, which removing
     * dot segments (RFC 3986, section 5.2.4) turns into the current or parent directory; its dots are encoded as well,
     * so the value stays one segment for that step, which works on the encoded path.
     */
    private static String encodePathSegment(String value) {
        return switch (value) {
            case "." -> ENCODED_DOT;
            case ".." -> ENCODED_DOT + ENCODED_DOT;
            default -> encode(value);
        };
    }

    /**
     * Replaces every placeholder <code>{name}</code> of a path template, left to right. A name is at least one
     * character and contains no brace; a brace that does not open such a placeholder is kept as text.
     *
     * @param template the path template
     * @param replacement maps a placeholder name to its replacement text
     * @return the template with every placeholder replaced
     */
    static String replacePathPlaceholders(String template, UnaryOperator<String> replacement) {
        StringBuilder sb = new StringBuilder(template.length());
        int copied = 0;
        int open = template.indexOf('{');
        while (open >= 0) {
            int close = placeholderEnd(template, open);
            if (close < 0) {
                open = template.indexOf('{', open + 1);
                continue;
            }
            sb.append(template, copied, open).append(replacement.apply(template.substring(open + 1, close)));
            copied = close + 1;
            open = template.indexOf('{', copied);
        }
        return sb.append(template, copied, template.length()).toString();
    }

    /** Returns the index of the brace that closes a placeholder opened at {@code open}, or -1 when there is none. */
    private static int placeholderEnd(String template, int open) {
        int i = open + 1;
        while (i < template.length() && template.charAt(i) != '{' && template.charAt(i) != '}') {
            i++;
        }
        if (i == open + 1 || i == template.length() || template.charAt(i) == '{') {
            return -1;
        }
        return i;
    }

    private void addQueryParameter(List<String> query, String name, @Nullable Object value) {
        if (value instanceof List<?> list) {
            list.forEach(element -> addQueryValue(query, name, element));
        } else {
            addQueryValue(query, name, value);
        }
    }

    private void addQueryValue(List<String> query, String name, @Nullable Object value) {
        if (value != null) {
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

    private String encodeForm(Map<?, ?> fields) {
        StringJoiner form = new StringJoiner("&");
        for (Map.Entry<?, ?> field : fields.entrySet()) {
            Object value = field.getValue();
            if (value != null) {
                form.add(formEncode(String.valueOf(field.getKey())) + "=" + formEncode(toText(value)));
            }
        }
        return form.toString();
    }

    private String encodeBody(Object body, String contentType, String context) {
        String mediaType = HttpResponses.mediaType(contentType);
        if (HttpResponses.isJson(mediaType)) {
            return codec.writeJson(body);
        }
        if (mediaType.equals(FORM_MEDIA_TYPE) && body instanceof Map<?, ?> fields) {
            return encodeForm(fields);
        }
        if (body instanceof String text) {
            return text;
        }
        if (body instanceof Map<?, ?> || body instanceof List<?>) {
            // Writing JSON under another media type would send a body the server cannot read as declared.
            throw new UtcpException("The body of " + context + " is an object or array, which cannot be sent as '"
                    + contentType + "'; use a JSON or application/x-www-form-urlencoded content type, or a string");
        }
        return codec.writeJson(body);
    }

    private static String appendQuery(String url, List<String> query) {
        if (query.isEmpty()) {
            return url;
        }
        int hash = url.indexOf('#');
        if (hash >= 0) {
            return appendQuery(url.substring(0, hash), query) + url.substring(hash);
        }
        return url + querySeparator(url) + String.join("&", query);
    }

    /** Returns what goes between a URL without fragment and the parameters appended to its query. */
    private static String querySeparator(String base) {
        if (base.indexOf('?') < 0) {
            return "?";
        }
        if (base.endsWith("?") || base.endsWith("&")) {
            return "";
        }
        return "&";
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
