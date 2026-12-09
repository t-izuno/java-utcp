package io.nncdevel.utcp.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.auth.ApiKeyAuth;
import io.nncdevel.utcp.exception.UtcpSerializerValidationException;
import io.nncdevel.utcp.registry.UtcpRegistry;
import io.nncdevel.utcp.websocket.WebSocketCallTemplate.ResponseFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class WebSocketCallTemplateSerializerTest {

    private final UtcpRegistry registry = UtcpRegistry.fromServiceLoader(getClass().getClassLoader());

    private WebSocketCallTemplate parse(Map<String, ?> map) {
        return (WebSocketCallTemplate) registry.callTemplateFromMap(map);
    }

    @Test
    void fromMap_withOnlyUrl_appliesSpecificationDefaults() {
        WebSocketCallTemplate template = parse(Map.of("call_template_type", "websocket", "name", "ws",
                "url", "wss://api.example.com/ws"));

        assertThat(template.name()).isEqualTo("ws");
        assertThat(template.url()).isEqualTo("wss://api.example.com/ws");
        assertThat(template.message()).isNull();
        assertThat(template.protocol()).isNull();
        assertThat(template.keepAlive()).isTrue();
        assertThat(template.responseFormat()).isNull();
        assertThat(template.timeout()).isEqualTo(30);
        assertThat(template.headers()).isEmpty();
        assertThat(template.headerFields()).isEmpty();
        assertThat(template.auth()).isNull();
        assertThat(template.callTemplateType()).isEqualTo("websocket");
    }

    @Test
    void constructor_withAllowedCommunicationProtocols_keepsACopy() {
        List<String> allowed = new ArrayList<>(List.of("websocket"));

        WebSocketCallTemplate template = new WebSocketCallTemplate("ws", "wss://api.example.com/ws", null, null, true,
                null, 30, Map.of(), List.of(), null, allowed);
        allowed.add("http");

        assertThat(template.allowedCommunicationProtocols()).containsExactly("websocket");
    }

    @Test
    void toMapAndFromMap_withEveryField_roundTrip() {
        Map<String, Object> source = Map.ofEntries(Map.entry("call_template_type", "websocket"),
                Map.entry("name", "ws"), Map.entry("url", "wss://api.example.com/ws"),
                Map.entry("message", Map.of("type", "request", "q", "UTCP_ARG_q_UTCP_ARG")),
                Map.entry("protocol", "utcp-v1"), Map.entry("keep_alive", false), Map.entry("response_format", "json"),
                Map.entry("timeout", 60), Map.entry("headers", Map.of("X-Client", "test")),
                Map.entry("header_fields", List.of("X-Trace")), Map.entry("auth", Map.of("auth_type", "api_key",
                        "api_key", "secret", "var_name", "X-Key", "location", "header")));

        WebSocketCallTemplate template = parse(source);
        Map<String, Object> written = registry.callTemplateToMap(template);

        assertThat(parse(written)).isEqualTo(template);
        assertThat(written).containsEntry("keep_alive", false).containsEntry("response_format", "json")
                .containsEntry("timeout", 60).containsEntry("protocol", "utcp-v1")
                .containsEntry("header_fields", List.of("X-Trace"));
        assertThat(template.auth()).isInstanceOf(ApiKeyAuth.class);
    }

    @Test
    void toMap_withDefaults_omitsEmptyCollectionsAndAbsentValues() {
        Map<String, Object> written = registry.callTemplateToMap(parse(Map.of("call_template_type", "websocket",
                "name", "ws", "url", "ws://localhost:1/")));

        assertThat(written).doesNotContainKeys("message", "protocol", "response_format", "headers", "header_fields",
                "auth");
    }

    @Test
    void fromMap_withStringMessage_keepsTheTemplateText() {
        WebSocketCallTemplate template = parse(Map.of("call_template_type", "websocket", "url", "wss://x/",
                "message", "CMD:UTCP_ARG_c_UTCP_ARG"));

        assertThat(template.message()).isEqualTo("CMD:UTCP_ARG_c_UTCP_ARG");
    }

    @Test
    void fromMap_withNumericMessage_isRejected() {
        assertThatThrownBy(() -> parse(Map.of("call_template_type", "websocket", "url", "wss://x/", "message", 3)))
                .isInstanceOf(UtcpSerializerValidationException.class).hasMessageContaining("message");
    }

    @Test
    void fromMap_withUnknownResponseFormat_isRejected() {
        assertThatThrownBy(() -> parse(Map.of("call_template_type", "websocket", "url", "wss://x/",
                "response_format", "xml")))
                .isInstanceOf(UtcpSerializerValidationException.class).hasMessageContaining("response_format");
    }

    @Test
    void fromMap_withNonPositiveTimeout_isRejected() {
        assertThatThrownBy(() -> parse(Map.of("call_template_type", "websocket", "url", "wss://x/", "timeout", 0)))
                .isInstanceOf(UtcpSerializerValidationException.class).hasMessageContaining("timeout");
    }

    @Test
    void fromMap_withoutUrl_isRejected() {
        assertThatThrownBy(() -> parse(Map.of("call_template_type", "websocket", "name", "ws")))
                .isInstanceOf(UtcpSerializerValidationException.class).hasMessageContaining("url");
    }

    @Test
    void fromValue_comparesCaseInsensitively() {
        assertThat(ResponseFormat.fromValue("JSON")).contains(ResponseFormat.JSON);
        assertThat(ResponseFormat.fromValue("Raw")).contains(ResponseFormat.RAW);
        assertThat(ResponseFormat.fromValue("binary")).isEmpty();
    }

    @Test
    void constructor_copiesTheMessageMap() {
        Map<String, Object> message = new HashMap<>(Map.of("a", "1"));
        WebSocketCallTemplate template = new WebSocketCallTemplate("ws", "wss://x/", message, null, true, null, 30,
                Map.of(), List.of(), null, null);

        message.put("b", "2");

        assertThat(template.message()).isEqualTo(Map.of("a", "1"));
    }

    @Test
    void constructor_withInvalidValues_isRejected() {
        assertThatThrownBy(() -> new WebSocketCallTemplate("ws", "wss://x/", 1, null, true, null, 30, Map.of(),
                List.of(), null, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WebSocketCallTemplate("ws", "wss://x/", null, null, true, null, -1, Map.of(),
                List.of(), null, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void plugin_isFoundByTheServiceLoader() {
        assertThat(registry.callTemplateTypes()).contains("websocket");
        assertThat(registry.communicationProtocolFactoryTypes()).contains("websocket");
        CallTemplate template = parse(Map.of("call_template_type", "websocket", "url", "wss://x/"));
        assertThat(template.name()).isNotEmpty();
    }
}
