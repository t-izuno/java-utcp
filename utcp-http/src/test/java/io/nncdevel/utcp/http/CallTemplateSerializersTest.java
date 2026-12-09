package io.nncdevel.utcp.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.data.auth.ApiKeyAuth;
import io.nncdevel.utcp.data.auth.BasicAuth;
import io.nncdevel.utcp.exception.UtcpSerializerValidationException;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CallTemplateSerializersTest {

    private final UtcpRegistry registry = TestSupport.registry();

    @Test
    void httpTemplateGetsTheDefaultsOfTheApiReference() {
        HttpCallTemplate template = (HttpCallTemplate) registry.callTemplateFromMap(Map.of("name", "api",
                "call_template_type", "http", "url", "https://api.example.com/x"));

        assertThat(template.httpMethod()).isEqualTo("GET");
        assertThat(template.contentType()).isEqualTo("application/json");
        assertThat(template.bodyField()).isNull();
        assertThat(template.headerFields()).isNull();
        assertThat(template.auth()).isNull();
    }

    @Test
    void httpTemplateRoundTripsEveryField() {
        Map<String, Object> json = new LinkedHashMap<>(Map.of("name", "api", "call_template_type", "http",
                "http_method", "post", "url", "https://api.example.com/users/{id}", "content_type", "text/plain",
                "headers", Map.of("X-A", "1"), "body_field", "data", "header_fields", List.of("trace")));
        json.put("auth", Map.of("auth_type", "basic", "username", "u", "password", "p"));
        json.put("auth_tools", Map.of("auth_type", "api_key", "api_key", "k", "var_name", "X-Key", "location",
                "header"));
        json.put("allowed_communication_protocols", List.of("http"));

        HttpCallTemplate template = (HttpCallTemplate) registry.callTemplateFromMap(json);

        assertThat(template.httpMethod()).isEqualTo("POST");
        assertThat(template.auth()).isEqualTo(new BasicAuth("u", "p"));
        assertThat(template.authTools()).isEqualTo(new ApiKeyAuth("k", "X-Key", ApiKeyAuth.Location.HEADER));
        Map<String, Object> written = registry.callTemplateToMap(template);
        assertThat(written).containsEntry("http_method", "POST").containsEntry("body_field", "data").containsEntry(
                "header_fields", List.of("trace")).containsEntry("headers", Map.of("X-A", "1")).containsKey(
                        "auth_tools");
        assertThat(registry.callTemplateFromMap(written)).isEqualTo(template);
    }

    @Test
    void httpTemplateRefusesAnUnknownMethod() {
        assertThatThrownBy(() -> registry.callTemplateFromMap(Map.of("call_template_type", "http", "url", "https://x",
                "http_method", "TRACE"))).isInstanceOf(UtcpSerializerValidationException.class).hasMessageContaining(
                        "http_method");
    }

    @Test
    void httpTemplateRequiresAUrl() {
        assertThatThrownBy(() -> registry.callTemplateFromMap(Map.of("call_template_type", "http"))).isInstanceOf(
                UtcpSerializerValidationException.class).hasMessageContaining("url");
    }

    @Test
    void sseTemplateGetsTheDefaultsOfTheProtocolPage() {
        SseCallTemplate template = (SseCallTemplate) registry.callTemplateFromMap(Map.of("name", "s",
                "call_template_type", "sse", "url", "https://x/events"));

        assertThat(template.reconnect()).isTrue();
        assertThat(template.retryTimeout()).isEqualTo(30_000);
        assertThat(template.eventType()).isNull();
        assertThat(registry.callTemplateFromMap(registry.callTemplateToMap(template))).isEqualTo(template);
    }

    @Test
    void sseTemplateRoundTripsEveryField() {
        SseCallTemplate template = (SseCallTemplate) registry.callTemplateFromMap(Map.of("name", "s",
                "call_template_type", "sse", "url", "https://x/events/{id}", "event_type", "update", "reconnect", false,
                "retry_timeout", 100, "headers", Map.of("X-A", "1"), "body_field", "filter", "header_fields", List.of(
                        "h")));

        assertThat(registry.callTemplateFromMap(registry.callTemplateToMap(template))).isEqualTo(template);
        assertThat(registry.callTemplateToMap(template)).containsEntry("event_type", "update").containsEntry(
                "reconnect", false).containsEntry("retry_timeout", 100);
    }

    @Test
    void sseTemplateRefusesANegativeRetryTimeout() {
        assertThatThrownBy(() -> registry.callTemplateFromMap(Map.of("call_template_type", "sse", "url", "https://x",
                "retry_timeout", -1))).isInstanceOf(UtcpSerializerValidationException.class).hasMessageContaining(
                        "retry_timeout");
    }

    @Test
    void streamableTemplateGetsTheDefaultsOfTheProtocolPage() {
        StreamableHttpCallTemplate template = (StreamableHttpCallTemplate) registry.callTemplateFromMap(Map.of("name",
                "d", "call_template_type", "streamable_http", "url", "https://x/download"));

        assertThat(template.httpMethod()).isEqualTo("GET");
        assertThat(template.contentType()).isEqualTo("application/octet-stream");
        assertThat(template.chunkSize()).isEqualTo(4096);
        assertThat(template.timeout()).isEqualTo(60_000);
        assertThat(registry.callTemplateFromMap(registry.callTemplateToMap(template))).isEqualTo(template);
    }

    @Test
    void streamableTemplateAllowsOnlyGetAndPost() {
        assertThatThrownBy(() -> registry.callTemplateFromMap(Map.of("call_template_type", "streamable_http", "url",
                "https://x", "http_method", "PUT"))).isInstanceOf(UtcpSerializerValidationException.class);
    }

    @Test
    void streamableTemplateRefusesNonPositiveSizes() {
        assertThatThrownBy(() -> registry.callTemplateFromMap(Map.of("call_template_type", "streamable_http", "url",
                "https://x", "chunk_size", 0))).isInstanceOf(UtcpSerializerValidationException.class)
                .hasMessageContaining("chunk_size");
        assertThatThrownBy(() -> registry.callTemplateFromMap(Map.of("call_template_type", "streamable_http", "url",
                "https://x", "timeout", 0))).isInstanceOf(UtcpSerializerValidationException.class)
                .hasMessageContaining("timeout");
    }

    @Test
    void httpTemplateRejectsAMethodOutsideTheReference() {
        assertThatThrownBy(() -> new HttpCallTemplate("n", "HEAD", "https://x", "application/json", null, null, null,
                null, null, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void sseTemplateRejectsANegativeRetryTimeout() {
        assertThatThrownBy(() -> new SseCallTemplate("n", "https://x", null, true, -1, null, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void streamableTemplateRejectsAMethodOtherThanGetOrPost() {
        assertThatThrownBy(() -> new StreamableHttpCallTemplate("n", "https://x", "DELETE", "a/b", 1, 1, null, null,
                null, null, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void streamableTemplateRejectsAChunkSizeOfZero() {
        assertThatThrownBy(() -> new StreamableHttpCallTemplate("n", "https://x", "GET", "a/b", 0, 1, null, null, null,
                null, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void streamableTemplateRejectsATimeoutOfZero() {
        assertThatThrownBy(() -> new StreamableHttpCallTemplate("n", "https://x", "GET", "a/b", 1, 0, null, null, null,
                null, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void pluginRegistersThreeSharedProtocols() {
        assertThat(registry.communicationProtocol("http")).containsInstanceOf(HttpCommunicationProtocol.class);
        assertThat(registry.communicationProtocol("sse")).containsInstanceOf(SseCommunicationProtocol.class);
        assertThat(registry.communicationProtocol("streamable_http")).containsInstanceOf(
                StreamableHttpCommunicationProtocol.class);
        assertThat(UtcpRegistry.fromServiceLoader(getClass().getClassLoader()).callTemplateTypes()).contains("http",
                "sse", "streamable_http");
    }
}
