package io.nncdevel.utcp.websocket;

import io.nncdevel.utcp.registry.MapReader;
import io.nncdevel.utcp.registry.Serializer;
import io.nncdevel.utcp.registry.UtcpRegistry;
import io.nncdevel.utcp.websocket.WebSocketCallTemplate.ResponseFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Converts {@link WebSocketCallTemplate} to and from its JSON object, with the field names of the specification's API
 * reference: {@code url}, {@code message}, {@code protocol}, {@code keep_alive}, {@code response_format},
 * {@code timeout}, {@code headers}, and {@code header_fields}.
 */
public final class WebSocketCallTemplateSerializer implements Serializer<WebSocketCallTemplate> {

    /** Creates the serializer. */
    public WebSocketCallTemplateSerializer() {
        // Stateless.
    }

    @Override
    public WebSocketCallTemplate fromMap(MapReader map) {
        Object message = map.opt("message");
        if (message != null && !(message instanceof String) && !(message instanceof Map<?, ?>)) {
            throw map.error("message", "must be a string or an object");
        }
        int timeout = map.optInt("timeout", WebSocketCallTemplate.DEFAULT_TIMEOUT_SECONDS);
        if (timeout <= 0) {
            throw map.error("timeout", "must be a positive number of seconds");
        }
        Map<String, String> headers = map.optStringMap("headers");
        return new WebSocketCallTemplate(map.callTemplateName(), map.requireString("url"), message,
                map.optString("protocol"), map.optBoolean("keep_alive", true), responseFormat(map), timeout,
                Objects.requireNonNullElse(headers, Map.of()), map.stringList("header_fields"), map.callTemplateAuth(),
                map.allowedCommunicationProtocols());
    }

    @Override
    public Map<String, Object> toMap(WebSocketCallTemplate value, UtcpRegistry registry) {
        Map<String, Object> map = registry.callTemplateBaseMap(value);
        map.put("url", value.url());
        putIfPresent(map, "message", value.message());
        putIfPresent(map, "protocol", value.protocol());
        map.put("keep_alive", value.keepAlive());
        ResponseFormat format = value.responseFormat();
        if (format != null) {
            map.put("response_format", format.value());
        }
        map.put("timeout", value.timeout());
        if (!value.headers().isEmpty()) {
            map.put("headers", value.headers());
        }
        List<String> headerFields = value.headerFields();
        if (!headerFields.isEmpty()) {
            map.put("header_fields", headerFields);
        }
        return map;
    }

    private static @Nullable ResponseFormat responseFormat(MapReader map) {
        String value = map.optString("response_format");
        if (value == null) {
            return null;
        }
        return ResponseFormat.fromValue(value)
                .orElseThrow(() -> map.error("response_format", "must be one of json, text, raw but was '" + value
                        + "'"));
    }

    private static void putIfPresent(Map<String, Object> map, String key, @Nullable Object value) {
        if (value != null) {
            map.put(key, value);
        }
    }
}
