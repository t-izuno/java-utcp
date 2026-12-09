package io.nncdevel.utcp.text;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.auth.ApiKeyAuth;
import io.nncdevel.utcp.exception.UtcpSerializerValidationException;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TextCallTemplateTest {

    private final UtcpRegistry registry = TestHttpCallTemplate.registry();

    @Test
    void readsEveryField() {
        CallTemplate template = registry.callTemplateFromMap(Map.of("name", "m", "call_template_type", "text",
                "content", "{}", "base_url", "https://api.example.com", "auth_tools", Map.of("auth_type", "api_key",
                        "api_key", "${KEY}", "var_name", "X-Key", "location", "header"),
                "allowed_communication_protocols", List.of("text", "http")));

        assertThat(template).isInstanceOfSatisfying(TextCallTemplate.class, text -> {
            assertThat(text.name()).isEqualTo("m");
            assertThat(text.content()).isEqualTo("{}");
            assertThat(text.baseUrl()).isEqualTo("https://api.example.com");
            assertThat(text.authTools()).isInstanceOf(ApiKeyAuth.class);
            assertThat(text.auth()).isNull();
            assertThat(text.allowedCommunicationProtocols()).containsExactly("text", "http");
            assertThat(text.callTemplateType()).isEqualTo("text");
        });
    }

    @Test
    void writesAndReadsBackTheSameTemplate() {
        CallTemplate template = registry.callTemplateFromMap(Map.of("name", "m", "call_template_type", "text",
                "content", "tools: []", "auth_tools", Map.of("auth_type", "basic", "username", "u", "password",
                        "p")));

        Map<String, Object> map = registry.callTemplateToMap(template);

        assertThat(map).containsEntry("call_template_type", "text").containsEntry("content", "tools: []")
                .doesNotContainKeys("base_url", "auth");
        assertThat(registry.callTemplateFromMap(map)).isEqualTo(template);
    }

    @Test
    void omitsAbsentOptionalFields() {
        Map<String, Object> map = registry.callTemplateToMap(new TextCallTemplate("m", "x"));

        assertThat(map).containsOnlyKeys("name", "call_template_type", "content");
    }

    @Test
    void rejectsFilePathAndPointsToTheFileProtocol() {
        assertThatThrownBy(() -> registry.callTemplateFromMap(Map.of("call_template_type", "text", "file_path",
                "manual.json"))).isInstanceOf(UtcpSerializerValidationException.class).hasMessageContaining(
                        "file_path")
                .hasMessageContaining("'file'");
    }

    @Test
    void rejectsAuthentication() {
        assertThatThrownBy(() -> registry.callTemplateFromMap(Map.of("call_template_type", "text", "content", "{}",
                "auth", Map.of("auth_type", "basic", "username", "u", "password", "p")))).isInstanceOf(
                        UtcpSerializerValidationException.class)
                .hasMessageContaining("auth_tools");
    }

    @Test
    void requiresContent() {
        assertThatThrownBy(() -> registry.callTemplateFromMap(Map.of("call_template_type", "text"))).isInstanceOf(
                UtcpSerializerValidationException.class).hasMessageContaining("content is required");
    }

    @Test
    void rejectsAnEmptyBaseUrl() {
        assertThatThrownBy(() -> registry.callTemplateFromMap(Map.of("call_template_type", "text", "content", "{}",
                "base_url", ""))).isInstanceOf(UtcpSerializerValidationException.class).hasMessageContaining(
                        "base_url must not be empty");
    }

    @Test
    void copiesTheAllowedProtocols() {
        List<String> protocols = new ArrayList<>(List.of("text"));
        TextCallTemplate template = new TextCallTemplate("m", "x", null, null, protocols);
        protocols.add("http");

        assertThat(template.allowedCommunicationProtocols()).containsExactly("text");
    }
}
