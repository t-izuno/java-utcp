package io.nncdevel.utcp.websocket;

import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.auth.Auth;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Call template of the {@code websocket} protocol.
 *
 * <p>
 * The fields follow {@code WebSocketCallTemplate} of the specification's API reference. The URL is checked against the
 * trust boundary when a connection is opened, not here, because a template may still contain variable references such
 * as {@code ${WS_URL}} that are substituted later.
 *
 * @param name the name of the call template; for a manual call template, the manual name
 * @param url the WebSocket URL; must resolve to {@code wss://...} or {@code ws://} with a literal loopback host
 * @param message the message template, a string or a JSON object with {@code UTCP_ARG_<name>_UTCP_ARG} placeholders, or
 *     {@code null} to send the arguments as a JSON object
 * @param protocol the WebSocket subprotocol to request, or {@code null} for none
 * @param keepAlive whether tool calls reuse one connection instead of opening a connection per call
 * @param responseFormat how a response message is converted, or {@code null} to return it unconverted
 * @param timeout the timeout in seconds for connecting and for waiting for a response message; positive
 * @param headers static headers of the opening handshake; empty for none
 * @param headerFields names of tool arguments sent as handshake headers instead of in the message; empty for none
 * @param auth the authentication applied to the handshake, or {@code null}
 * @param allowedCommunicationProtocols the protocol types tools of this manual may use, or {@code null}
 */
public record WebSocketCallTemplate(String name, String url, @Nullable Object message, @Nullable String protocol,
        boolean keepAlive, @Nullable ResponseFormat responseFormat, int timeout, Map<String, String> headers,
        List<String> headerFields, @Nullable Auth auth, @Nullable List<String> allowedCommunicationProtocols)
        implements
            CallTemplate {

    /** The value of {@code call_template_type}. */
    public static final String TYPE = "websocket";

    /** The timeout in seconds used when {@code timeout} is absent. */
    public static final int DEFAULT_TIMEOUT_SECONDS = 30;

    /** How a response message is converted into the tool result. */
    public enum ResponseFormat {
        /** The message is parsed as JSON. */
        JSON("json"),
        /** The message is returned as a string; a binary message is decoded as UTF-8. */
        TEXT("text"),
        /** The message is returned as received: text as a string, binary as a Base64 string. */
        RAW("raw");

        private final String value;

        ResponseFormat(String value) {
            this.value = value;
        }

        /**
         * Returns the JSON value of this format.
         *
         * @return {@code json}, {@code text}, or {@code raw}
         */
        public String value() {
            return value;
        }

        /**
         * Returns the format with a JSON value, compared case-insensitively.
         *
         * @param value the JSON value
         * @return the format, or empty when the value is unknown
         */
        public static Optional<ResponseFormat> fromValue(String value) {
            String lower = value.toLowerCase(Locale.ROOT);
            for (ResponseFormat format : values()) {
                if (format.value.equals(lower)) {
                    return Optional.of(format);
                }
            }
            return Optional.empty();
        }
    }

    /**
     * Validates the fields and makes the collections unmodifiable copies.
     *
     * @throws IllegalArgumentException if {@code message} is neither a string nor a map, or {@code timeout} is not
     *     positive
     */
    public WebSocketCallTemplate {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(url, "url");
        Objects.requireNonNull(headers, "headers");
        Objects.requireNonNull(headerFields, "headerFields");
        if (message != null && !(message instanceof String) && !(message instanceof Map<?, ?>)) {
            throw new IllegalArgumentException("message must be a string or a map");
        }
        if (timeout <= 0) {
            throw new IllegalArgumentException("timeout must be positive: " + timeout);
        }
        if (message instanceof Map<?, ?> map) {
            message = copyValue(map);
        }
        headers = Collections.unmodifiableMap(new LinkedHashMap<>(headers));
        headerFields = List.copyOf(headerFields);
        allowedCommunicationProtocols = allowedCommunicationProtocols == null
                ? null
                : List.copyOf(allowedCommunicationProtocols);
    }

    @Override
    public String callTemplateType() {
        return TYPE;
    }

    /** Copies a JSON value deeply into unmodifiable maps and lists, so that the record stays immutable. */
    private static @Nullable Object copyValue(@Nullable Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, @Nullable Object> copy = new LinkedHashMap<>();
            map.forEach((k, v) -> copy.put(String.valueOf(k), copyValue(v)));
            return Collections.unmodifiableMap(copy);
        }
        if (value instanceof List<?> list) {
            List<@Nullable Object> copy = new ArrayList<>(list.size());
            list.forEach(item -> copy.add(copyValue(item)));
            return Collections.unmodifiableList(copy);
        }
        return value;
    }
}
