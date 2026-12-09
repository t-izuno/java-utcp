package io.nncdevel.utcp.socket;

import io.nncdevel.utcp.registry.MapReader;
import io.nncdevel.utcp.registry.Serializer;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.nio.ByteOrder;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Converts {@link TcpCallTemplate} to and from its JSON object: {@code host}, {@code port},
 * {@code request_data_format}, {@code request_data_template}, {@code response_byte_format}, {@code framing_strategy},
 * {@code length_prefix_bytes}, {@code length_prefix_endian}, {@code message_delimiter},
 * {@code interpret_escape_sequences}, {@code fixed_message_length}, {@code max_response_size}, and {@code timeout}
 * (milliseconds).
 */
public final class TcpCallTemplateSerializer implements Serializer<TcpCallTemplate> {

    /** Creates the serializer. */
    public TcpCallTemplateSerializer() {
        // Stateless.
    }

    @Override
    public TcpCallTemplate fromMap(MapReader map) {
        SocketTemplateFields.requireNoAuth(map, TcpCallTemplate.TYPE);
        RequestDataFormat format = SocketTemplateFields.requestDataFormat(map);
        FramingStrategy framing = FramingStrategy.valueOf(map.optEnum("framing_strategy", "stream", "length_prefix",
                "delimiter", "fixed_length", "stream").toUpperCase(Locale.ROOT));
        int prefixBytes = map.optInt("length_prefix_bytes", TcpCallTemplate.DEFAULT_LENGTH_PREFIX_BYTES);
        if (!TcpCallTemplate.LENGTH_PREFIX_SIZES.contains(prefixBytes)) {
            throw map.error("length_prefix_bytes", "must be one of " + TcpCallTemplate.LENGTH_PREFIX_SIZES);
        }
        ByteOrder endian = switch (map.optEnum("length_prefix_endian", "big", "big", "little")) {
            case "big" -> ByteOrder.BIG_ENDIAN;
            default -> ByteOrder.LITTLE_ENDIAN;
        };
        String delimiter = map.optString("message_delimiter", TcpCallTemplate.DEFAULT_MESSAGE_DELIMITER);
        if (delimiter.isEmpty()) {
            throw map.error("message_delimiter", "must not be empty");
        }
        Integer fixedLength = map.optInt("fixed_message_length");
        if (fixedLength != null && fixedLength <= 0) {
            throw map.error("fixed_message_length", "must be positive");
        }
        if (framing == FramingStrategy.FIXED_LENGTH && fixedLength == null) {
            throw map.error("fixed_message_length", "is required when framing_strategy is fixed_length");
        }
        return new TcpCallTemplate(map.callTemplateName(), SocketTemplateFields.host(map),
                SocketTemplateFields.port(map), format, SocketTemplateFields.requestDataTemplate(map, format),
                SocketTemplateFields.responseByteFormat(map), framing, prefixBytes, endian, delimiter,
                map.optBoolean("interpret_escape_sequences", true), fixedLength,
                SocketTemplateFields.positiveInt(map, "max_response_size", TcpCallTemplate.DEFAULT_MAX_RESPONSE_SIZE),
                SocketTemplateFields.positiveInt(map, "timeout", TcpCallTemplate.DEFAULT_TIMEOUT_MILLIS),
                map.allowedCommunicationProtocols());
    }

    @Override
    public Map<String, Object> toMap(TcpCallTemplate value, UtcpRegistry registry) {
        Map<String, Object> map = registry.callTemplateBaseMap(value);
        map.put("host", value.host());
        map.put("port", value.port());
        SocketTemplateFields.putRequestAndResponse(map, value.requestDataFormat(), value.requestDataTemplate(),
                value.responseByteFormat());
        map.put("framing_strategy", value.framingStrategy().value());
        map.put("length_prefix_bytes", value.lengthPrefixBytes());
        map.put("length_prefix_endian", endianName(value.lengthPrefixEndian()));
        map.put("message_delimiter", value.messageDelimiter());
        map.put("interpret_escape_sequences", value.interpretEscapeSequences());
        if (value.fixedMessageLength() != null) {
            map.put("fixed_message_length", value.fixedMessageLength());
        }
        map.put("max_response_size", value.maxResponseSize());
        map.put("timeout", value.timeout());
        return map;
    }

    @Override
    public Set<String> explicitNullFields() {
        return Set.of(SocketTemplateFields.RESPONSE_BYTE_FORMAT);
    }

    private static String endianName(ByteOrder order) {
        if (order == ByteOrder.BIG_ENDIAN) {
            return "big";
        }
        return "little";
    }
}
