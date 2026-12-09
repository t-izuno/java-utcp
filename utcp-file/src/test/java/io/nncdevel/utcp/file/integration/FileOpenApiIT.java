package io.nncdevel.utcp.file.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.Utcp;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.exception.UtcpException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Registers an OpenAPI document read from a file and calls the converted HTTP operation on a loopback server, through
 * the public API only.
 */
class FileOpenApiIT {

    @TempDir
    Path rootDir;

    private void writeDocument(String serverUrl) throws IOException {
        Files.writeString(rootDir.resolve("pets.yaml"), """
                openapi: 3.0.3
                info: {title: Pet store, version: 1.0.0}
                servers: [{url: "%s"}]
                components:
                  securitySchemes:
                    key: {type: apiKey, in: header, name: X-API-Key}
                security: [{key: []}]
                paths:
                  /pets/{petId}:
                    get:
                      operationId: getPet
                      summary: Find a pet by id
                      tags: [pet]
                      parameters:
                        - {name: petId, in: path, required: true, schema: {type: integer}}
                      responses:
                        "200": {description: The pet}
                """.formatted(serverUrl));
    }

    @Test
    void callsConvertedOperationWithApiKeyFromVariables() throws IOException {
        try (LoopbackHttpServer server = new LoopbackHttpServer(200, "{\"name\":\"Tama\"}")) {
            writeDocument(server.baseUrl());
            try (UtcpClient client = Utcp.createClient(rootDir, Map.of("variables", Map.of("pets_API_KEY",
                    "pet-secret"), "manual_call_templates",
                    List.of(Map.of("name", "pets", "call_template_type",
                            "file", "file_path", "pets.yaml", "allowed_communication_protocols", List.of(
                                    "http")))))) {
                assertThat(client.searchTools("pet", 10)).extracting(Tool::name).containsExactly("pets.getPet");

                Object pet = client.callTool("pets.getPet", Map.of("petId", 7));

                assertThat(pet).isEqualTo(Map.of("name", "Tama"));
                assertThat(server.requests()).containsExactly(new LoopbackHttpServer.Request("GET", "/pets/7",
                        "pet-secret"));
            }
        }
    }

    @Test
    void appliesAuthToolsToConvertedOperation() throws IOException {
        try (LoopbackHttpServer server = new LoopbackHttpServer(200, "{\"name\":\"Pochi\"}")) {
            writeDocument(server.baseUrl());
            try (UtcpClient client = Utcp.createClient(rootDir, Map.of("variables", Map.of("pets_TOKEN",
                    "from-auth-tools"), "manual_call_templates",
                    List.of(Map.of("name", "pets",
                            "call_template_type", "file", "file_path", "pets.yaml",
                            "allowed_communication_protocols", List.of("http"), "auth_tools", Map.of("auth_type",
                                    "api_key", "api_key", "${TOKEN}", "var_name", "X-API-Key", "location",
                                    "header")))))) {
                assertThat(client.callTool("pets.getPet", Map.of("petId", 3))).isEqualTo(Map.of("name", "Pochi"));
                assertThat(server.requests()).singleElement().extracting(LoopbackHttpServer.Request::apiKey)
                        .isEqualTo("from-auth-tools");
            }
        }
    }

    @Test
    void dropsHttpToolsWhenTheManualAllowsOnlyFile() throws IOException {
        try (LoopbackHttpServer server = new LoopbackHttpServer(200, "{}")) {
            writeDocument(server.baseUrl());
            try (UtcpClient client = Utcp.createClient(rootDir, Map.of("manual_call_templates", List.of(Map.of(
                    "name", "pets", "call_template_type", "file", "file_path", "pets.yaml"))))) {
                assertThat(client.searchTools("pet", 10)).isEmpty();
                assertThatThrownBy(() -> client.callTool("pets.getPet", Map.of("petId", 7))).isInstanceOf(
                        IllegalArgumentException.class);
                assertThat(server.requests()).isEmpty();
            }
        }
    }

    @Test
    void reportsServerErrorOfConvertedOperationAsException() throws IOException {
        try (LoopbackHttpServer server = new LoopbackHttpServer(503, "{\"error\":\"down\"}")) {
            writeDocument(server.baseUrl());
            try (UtcpClient client = Utcp.createClient(rootDir, Map.of("variables", Map.of("pets_API_KEY",
                    "pet-secret"), "manual_call_templates",
                    List.of(Map.of("name", "pets", "call_template_type",
                            "file", "file_path", "pets.yaml", "allowed_communication_protocols", List.of(
                                    "http")))))) {
                assertThatThrownBy(() -> client.callTool("pets.getPet", Map.of("petId", 7))).isInstanceOf(
                        UtcpException.class).hasMessageContaining("503");
            }
        }
    }
}
