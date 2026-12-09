package io.nncdevel.utcp.socket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.exception.UtcpSerializerValidationException;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class SocketCallTemplateSerializerTest {

    private final UtcpRegistry registry = UtcpRegistry.fromServiceLoader(getClass().getClassLoader());

    private TcpCallTemplate tcp(Map<String, ?> fields) {
        Map<String, @Nullable Object> map = new HashMap<>(fields);
        map.put("call_template_type", "tcp");
        map.putIfAbsent("host", "127.0.0.1");
        map.putIfAbsent("port", 9000);
        return (TcpCallTemplate) registry.callTemplateFromMap(map);
    }

    private UdpCallTemplate udp(Map<String, ?> fields) {
        Map<String, @Nullable Object> map = new HashMap<>(fields);
        map.put("call_template_type", "udp");
        map.putIfAbsent("host", "127.0.0.1");
        map.putIfAbsent("port", 9000);
        return (UdpCallTemplate) registry.callTemplateFromMap(map);
    }

    @Test
    void tcpFromMap_withHostAndPortOnly_appliesDefaults() {
        TcpCallTemplate template = tcp(Map.of("name", "t"));

        assertThat(template.requestDataFormat()).isEqualTo(RequestDataFormat.JSON);
        assertThat(template.requestDataTemplate()).isNull();
        assertThat(template.responseByteFormat()).isEqualTo("utf-8");
        assertThat(template.framingStrategy()).isEqualTo(FramingStrategy.STREAM);
        assertThat(template.lengthPrefixBytes()).isEqualTo(4);
        assertThat(template.lengthPrefixEndian()).isEqualTo(ByteOrder.BIG_ENDIAN);
        assertThat(template.messageDelimiter()).isEqualTo("\0");
        assertThat(template.interpretEscapeSequences()).isTrue();
        assertThat(template.fixedMessageLength()).isNull();
        assertThat(template.maxResponseSize()).isEqualTo(65_536);
        assertThat(template.timeout()).isEqualTo(30_000);
        assertThat(template.auth()).isNull();
        assertThat(template.callTemplateType()).isEqualTo("tcp");
    }

    @Test
    void tcpToMapAndFromMap_withEveryField_roundTrip() {
        TcpCallTemplate template = tcp(Map.ofEntries(Map.entry("name", "t"), Map.entry("host", "::1"),
                Map.entry("port", 7000), Map.entry("request_data_format", "text"),
                Map.entry("request_data_template", "GET UTCP_ARG_k_UTCP_ARG"), Map.entry("response_byte_format",
                        "ISO-8859-1"),
                Map.entry("framing_strategy", "fixed_length"),
                Map.entry("length_prefix_bytes", 2), Map.entry("length_prefix_endian", "little"),
                Map.entry("message_delimiter", "\\r\\n"), Map.entry("interpret_escape_sequences", false),
                Map.entry("fixed_message_length", 16), Map.entry("max_response_size", 1024),
                Map.entry("timeout", 500), Map.entry("allowed_communication_protocols", List.of("tcp"))));

        Map<String, Object> written = registry.callTemplateToMap(template);

        assertThat(tcp(written)).isEqualTo(template);
        assertThat(written).containsEntry("framing_strategy", "fixed_length").containsEntry("length_prefix_endian",
                "little").containsEntry("request_data_format", "text");
    }

    @Test
    void tcpFromMap_withExplicitNullResponseByteFormat_returnsRawBytes() {
        Map<String, @Nullable Object> fields = new HashMap<>();
        fields.put("response_byte_format", null);

        assertThat(tcp(fields).responseByteFormat()).isNull();
    }

    @Test
    void tcpFromMap_withInvalidFields_isRejected() {
        List<Map<String, Object>> invalid = List.of(
                Map.of("auth", Map.of("auth_type", "basic", "username", "u", "password", "p")),
                Map.of("port", 0), Map.of("port", 70_000), Map.of("host", " "),
                Map.of("request_data_format", "text"), Map.of("request_data_format", "xml"),
                Map.of("response_byte_format", "no-such-charset"), Map.of("response_byte_format", "bad name!"),
                Map.of("framing_strategy", "lines"), Map.of("length_prefix_bytes", 3),
                Map.of("length_prefix_endian", "middle"), Map.of("message_delimiter", ""),
                Map.of("framing_strategy", "fixed_length"), Map.of("fixed_message_length", 0),
                Map.of("max_response_size", 0), Map.of("timeout", -1));
        for (Map<String, Object> fields : invalid) {
            assertThatThrownBy(() -> tcp(fields)).as(fields.toString())
                    .isInstanceOf(UtcpSerializerValidationException.class);
        }
        Map<String, Object> noPort = new HashMap<>(Map.of("call_template_type", "tcp", "host", "h"));
        assertThatThrownBy(() -> registry.callTemplateFromMap(noPort))
                .isInstanceOf(UtcpSerializerValidationException.class).hasMessageContaining("port");
    }

    @Test
    void tcpConstructor_withInconsistentFields_isRejected() {
        assertThatThrownBy(() -> new TcpCallTemplate("t", "h", 1, RequestDataFormat.TEXT, null, null,
                FramingStrategy.STREAM, 4, ByteOrder.BIG_ENDIAN, "\0", true, null, 1, 1, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TcpCallTemplate("t", "h", 1, RequestDataFormat.JSON, null, null,
                FramingStrategy.FIXED_LENGTH, 4, ByteOrder.BIG_ENDIAN, "\0", true, null, 1, 1, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TcpCallTemplate("t", "h", 1, RequestDataFormat.JSON, null, null,
                FramingStrategy.STREAM, 3, ByteOrder.BIG_ENDIAN, "\0", true, null, 1, 1, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void tcpConstructor_withLimitsOutOfRange_isRejectedNamingTheField() {
        assertThatThrownBy(() -> new TcpCallTemplate("t", "h", 1, RequestDataFormat.JSON, null, null,
                FramingStrategy.STREAM, 4, ByteOrder.BIG_ENDIAN, "", true, null, 1, 1, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("messageDelimiter must not be empty");
        assertThatThrownBy(() -> new TcpCallTemplate("t", "h", 1, RequestDataFormat.JSON, null, null,
                FramingStrategy.STREAM, 4, ByteOrder.BIG_ENDIAN, "\0", true, null, 0, 1, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("maxResponseSize must be positive");
        assertThatThrownBy(() -> new TcpCallTemplate("t", "h", 1, RequestDataFormat.JSON, null, null,
                FramingStrategy.STREAM, 4, ByteOrder.BIG_ENDIAN, "\0", true, null, 1, 0, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("timeout must be positive");
        assertThatThrownBy(() -> new TcpCallTemplate("t", "h", 1, RequestDataFormat.JSON, null, null,
                FramingStrategy.FIXED_LENGTH, 4, ByteOrder.BIG_ENDIAN, "\0", true, 0, 1, 1, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("fixedMessageLength must be positive");
    }

    @Test
    void udpConstructor_withAllowedCommunicationProtocols_keepsACopy() {
        List<String> allowed = new ArrayList<>(List.of("udp"));

        UdpCallTemplate template = new UdpCallTemplate("u", "h", 1, 1, RequestDataFormat.JSON, null, null, 1, allowed);
        allowed.add("http");

        assertThat(template.allowedCommunicationProtocols()).containsExactly("udp");
    }

    @Test
    void udpFromMap_withHostAndPortOnly_appliesDefaults() {
        UdpCallTemplate template = udp(Map.of("name", "u"));

        assertThat(template.numberOfResponseDatagrams()).isEqualTo(1);
        assertThat(template.requestDataFormat()).isEqualTo(RequestDataFormat.JSON);
        assertThat(template.responseByteFormat()).isEqualTo("utf-8");
        assertThat(template.timeout()).isEqualTo(30_000);
        assertThat(template.auth()).isNull();
        assertThat(template.callTemplateType()).isEqualTo("udp");
    }

    @Test
    void udpToMapAndFromMap_withEveryField_roundTrip() {
        UdpCallTemplate template = udp(Map.of("name", "u", "number_of_response_datagrams", 3,
                "request_data_format", "text", "request_data_template", "PING UTCP_ARG_x_UTCP_ARG",
                "response_byte_format", "utf-16", "timeout", 250));

        assertThat(udp(registry.callTemplateToMap(template))).isEqualTo(template);
    }

    @Test
    void udpFromMap_withInvalidFields_isRejected() {
        List<Map<String, Object>> invalid = List.of(Map.of("number_of_response_datagrams", -1),
                Map.of("auth", Map.of("auth_type", "basic", "username", "u", "password", "p")), Map.of("timeout", 0),
                Map.of("request_data_format", "text", "request_data_template", ""));
        for (Map<String, Object> fields : invalid) {
            assertThatThrownBy(() -> udp(fields)).as(fields.toString())
                    .isInstanceOf(UtcpSerializerValidationException.class);
        }
    }

    @Test
    void udpConstructor_withInvalidFields_isRejected() {
        assertThatThrownBy(() -> new UdpCallTemplate("u", "h", 0, 1, RequestDataFormat.JSON, null, null, 1, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new UdpCallTemplate("u", "h", 1, -1, RequestDataFormat.JSON, null, null, 1, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new UdpCallTemplate("u", "h", 1, 1, RequestDataFormat.JSON, null, null, 0, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new UdpCallTemplate("u", "h", 1, 1, RequestDataFormat.TEXT, null, null, 1, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void plugin_isFoundByTheServiceLoader() {
        assertThat(registry.callTemplateTypes()).contains("tcp", "udp");
        assertThat(registry.communicationProtocol("tcp")).containsInstanceOf(TcpCommunicationProtocol.class);
        assertThat(registry.communicationProtocol("udp")).containsInstanceOf(UdpCommunicationProtocol.class);
    }
}
