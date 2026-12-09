package io.nncdevel.utcp.file;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.auth.BasicAuth;
import io.nncdevel.utcp.exception.UtcpSerializerValidationException;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class FileCallTemplateTest {

    private final UtcpRegistry registry = TestHttpCallTemplate.registry();

    @Test
    void readsEveryField() {
        CallTemplate template = registry.callTemplateFromMap(Map.of("name", "m", "call_template_type", "file",
                "file_path", "manuals/m.json", "auth_tools", Map.of("auth_type", "basic", "username", "u",
                        "password", "p"),
                "allowed_communication_protocols", List.of("file", "http")));

        assertThat(template).isInstanceOfSatisfying(FileCallTemplate.class, file -> {
            assertThat(file.name()).isEqualTo("m");
            assertThat(file.filePath()).isEqualTo("manuals/m.json");
            assertThat(file.authTools()).isInstanceOf(BasicAuth.class);
            assertThat(file.auth()).isNull();
            assertThat(file.allowedCommunicationProtocols()).containsExactly("file", "http");
            assertThat(file.callTemplateType()).isEqualTo("file");
        });
    }

    @Test
    void writesAndReadsBackTheSameTemplate() {
        CallTemplate template = registry.callTemplateFromMap(Map.of("name", "m", "call_template_type", "file",
                "file_path", "m.yaml", "auth_tools", Map.of("auth_type", "basic", "username", "u", "password",
                        "p")));

        Map<String, Object> map = registry.callTemplateToMap(template);

        assertThat(map).containsEntry("file_path", "m.yaml").containsKey("auth_tools").doesNotContainKey("auth");
        assertThat(registry.callTemplateFromMap(map)).isEqualTo(template);
    }

    @Test
    void omitsAbsentOptionalFields() {
        assertThat(registry.callTemplateToMap(new FileCallTemplate("m", "m.json"))).containsOnlyKeys("name",
                "call_template_type", "file_path");
    }

    @Test
    void rejectsAuthentication() {
        assertThatThrownBy(() -> registry.callTemplateFromMap(Map.of("call_template_type", "file", "file_path",
                "m.json", "auth", Map.of("auth_type", "basic", "username", "u", "password", "p")))).isInstanceOf(
                        UtcpSerializerValidationException.class)
                .hasMessageContaining("auth_tools");
    }

    @Test
    void requiresANonEmptyFilePath() {
        assertThatThrownBy(() -> registry.callTemplateFromMap(Map.of("call_template_type", "file"))).isInstanceOf(
                UtcpSerializerValidationException.class).hasMessageContaining("file_path is required");
        assertThatThrownBy(() -> registry.callTemplateFromMap(Map.of("call_template_type", "file", "file_path",
                ""))).isInstanceOf(UtcpSerializerValidationException.class).hasMessageContaining(
                        "file_path must not be empty");
        assertThatThrownBy(() -> new FileCallTemplate("m", "")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void copiesTheAllowedProtocols() {
        List<String> protocols = new ArrayList<>(List.of("file"));
        FileCallTemplate template = new FileCallTemplate("m", "m.json", null, protocols);
        protocols.add("http");

        assertThat(template.allowedCommunicationProtocols()).containsExactly("file");
    }
}
