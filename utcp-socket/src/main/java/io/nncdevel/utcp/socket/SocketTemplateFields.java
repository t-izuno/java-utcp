package io.nncdevel.utcp.socket;

import io.nncdevel.utcp.registry.MapReader;
import java.nio.charset.Charset;
import java.nio.charset.IllegalCharsetNameException;
import java.util.Locale;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** Reads and writes the fields that the {@code tcp} and {@code udp} call templates share. */
final class SocketTemplateFields {

    /** The name of the field that selects the response charset, or raw bytes when it is {@code null}. */
    static final String RESPONSE_BYTE_FORMAT = "response_byte_format";

    /** The lowest port a template may name. */
    static final int MIN_PORT = 1;

    /** The highest port a template may name. */
    static final int MAX_PORT = 65_535;

    /** The port rule, for error messages. */
    static final String PORT_RANGE = "must be between " + MIN_PORT + " and " + MAX_PORT;

    private SocketTemplateFields() {
        throw new AssertionError("not instantiable");
    }

    /**
     * Rejects an {@code auth} field, because socket tools take no authentication.
     *
     * @param map the call template
     * @param type the call template type, for the error message
     * @throws io.nncdevel.utcp.exception.UtcpSerializerValidationException if {@code auth} is present
     */
    static void requireNoAuth(MapReader map, String type) {
        if (map.has("auth")) {
            throw map.error("auth", "is not supported by the " + type + " protocol");
        }
    }

    /**
     * Returns the required, non-empty {@code host}.
     *
     * @param map the call template
     * @return the host
     */
    static String host(MapReader map) {
        String host = map.requireString("host");
        if (host.isBlank()) {
            throw map.error("host", "must not be empty");
        }
        return host;
    }

    /**
     * Returns the required {@code port}.
     *
     * @param map the call template
     * @return the port, 1 to 65535
     */
    static int port(MapReader map) {
        Integer port = map.optInt("port");
        if (port == null) {
            throw map.error("port", "is required");
        }
        if (!isValidPort(port)) {
            throw map.error("port", PORT_RANGE);
        }
        return port;
    }

    /**
     * Tells whether a port is in the range a template may name.
     *
     * @param port the port
     * @return {@code true} for {@value #MIN_PORT} to {@value #MAX_PORT}
     */
    static boolean isValidPort(int port) {
        return port >= MIN_PORT && port <= MAX_PORT;
    }

    /**
     * Returns a positive integer field.
     *
     * @param map the call template
     * @param key the field
     * @param defaultValue returned when the field is absent
     * @return the value
     */
    static int positiveInt(MapReader map, String key, int defaultValue) {
        int value = map.optInt(key, defaultValue);
        if (value <= 0) {
            throw map.error(key, "must be positive");
        }
        return value;
    }

    /**
     * Returns {@code request_data_format}, {@code json} when absent.
     *
     * @param map the call template
     * @return the format
     */
    static RequestDataFormat requestDataFormat(MapReader map) {
        return RequestDataFormat.valueOf(map.optEnum("request_data_format", "json", "json", "text")
                .toUpperCase(Locale.ROOT));
    }

    /**
     * Returns {@code request_data_template}, which a text request requires.
     *
     * @param map the call template
     * @param format the request format
     * @return the template, or {@code null} when absent
     */
    static @Nullable String requestDataTemplate(MapReader map, RequestDataFormat format) {
        String template = map.optString("request_data_template");
        if (format == RequestDataFormat.TEXT && (template == null || template.isEmpty())) {
            throw map.error("request_data_template", "is required when request_data_format is text");
        }
        return template;
    }

    /**
     * Returns {@code response_byte_format}: {@code utf-8} when the field is absent, {@code null} (raw bytes) when it is
     * present with the value {@code null}, otherwise a supported charset name.
     *
     * @param map the call template
     * @return the charset name, or {@code null} for raw bytes
     */
    static @Nullable String responseByteFormat(MapReader map) {
        if (!map.raw().containsKey(RESPONSE_BYTE_FORMAT)) {
            return TcpCallTemplate.DEFAULT_RESPONSE_BYTE_FORMAT;
        }
        String name = map.optString(RESPONSE_BYTE_FORMAT);
        if (name == null) {
            return null;
        }
        try {
            if (Charset.isSupported(name)) {
                return name;
            }
        } catch (IllegalCharsetNameException e) {
            // Reported below like an unknown charset.
        }
        throw map.error(RESPONSE_BYTE_FORMAT, "is not a supported charset: '" + name + "'");
    }

    /**
     * Writes the shared request and response fields.
     *
     * @param map the JSON object to add to
     * @param format the request format
     * @param template the request template, or {@code null}
     * @param responseByteFormat the response charset, or {@code null}
     */
    static void putRequestAndResponse(Map<String, Object> map, RequestDataFormat format, @Nullable String template,
            @Nullable String responseByteFormat) {
        map.put("request_data_format", format.value());
        if (template != null) {
            map.put("request_data_template", template);
        }
        // An explicit null selects raw bytes; the serializers declare the field so that the registry keeps it.
        map.put(RESPONSE_BYTE_FORMAT, responseByteFormat);
    }
}
