package io.nncdevel.utcp.http.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.Utcp;
import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.http.LoopbackServer;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Registers UTCP manuals and OpenAPI documents served over HTTP, searches and calls their tools, and deregisters them,
 * through the public API only.
 */
class ManualRegistrationIT {

    @TempDir
    Path rootDir;

    private LoopbackServer server;

    @BeforeEach
    void startServer() throws IOException {
        server = new LoopbackServer();
    }

    @AfterEach
    void stopServer() {
        server.close();
    }

    @Test
    void registersUtcpManualFromConfigAndCallsTools() {
        server.on("/utcp", LoopbackServer.json(weatherManual()))
                .on("/weather/", (exchange, request) -> LoopbackServer.respond(exchange, 200, "application/json",
                        "{\"city\":\"" + request.query().get("city") + "\",\"sky\":\"clear\"}"))
                .on("/notes", (exchange, request) -> LoopbackServer.respond(exchange, 201, "application/json",
                        request.body()));

        try (UtcpClient client = Utcp.createClient(rootDir, Map.of("manual_call_templates", List.of(Map.of("name",
                "weather", "call_template_type", "http", "url", server.url("/utcp")))))) {
            assertThat(client.searchTools("forecast", 1)).extracting(Tool::name).containsExactly(
                    "weather.get_weather");
            assertThat(client.searchTools("notes", 10, List.of("storage"))).extracting(Tool::name)
                    .containsExactly("weather.save_note");

            Object weather = client.callTool("weather.get_weather", Map.of("city", "Tokyo"));
            assertThat(weather).isEqualTo(Map.of("city", "Tokyo", "sky", "clear"));

            Object saved = client.callTool("weather.save_note", Map.of("note", Map.of("text", "umbrella")));
            assertThat(saved).isEqualTo(Map.of("text", "umbrella"));
            LoopbackServer.Request post = server.lastRequest("/notes");
            assertThat(post.method()).isEqualTo("POST");
            assertThat(post.header("Content-Type")).contains("application/json");
        }
        assertThat(server.requests("/utcp")).singleElement().extracting(LoopbackServer.Request::method).isEqualTo(
                "GET");
    }

    @Test
    void registersManualAfterCreationAndDeregistersIt() {
        server.on("/utcp", LoopbackServer.json(weatherManual()))
                .on("/weather/", LoopbackServer.json("{\"sky\":\"rain\"}"));

        try (UtcpClient client = Utcp.createClient(rootDir, Map.of())) {
            RegisterManualResult result = client.registerManual(template(Map.of("name", "weather-api",
                    "call_template_type", "http", "url", server.url("/utcp"))));

            assertThat(result.success()).isTrue();
            assertThat(result.manual().tools()).extracting(Tool::name).containsExactly("weather_api.get_weather",
                    "weather_api.save_note");
            assertThat(client.callTool("weather_api.get_weather", Map.of("city", "Osaka"))).isEqualTo(Map.of("sky",
                    "rain"));

            assertThat(client.deregisterManual("weather-api")).isTrue();
            assertThat(client.deregisterManual("weather-api")).isFalse();
            assertThat(client.searchTools("forecast", 10)).isEmpty();
            assertThatThrownBy(() -> client.callTool("weather_api.get_weather", Map.of("city", "Osaka")))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(server.requests("/weather/current")).hasSize(1);
    }

    @Test
    void streamsPlainHttpToolAsSingleResult() {
        server.on("/utcp", LoopbackServer.json(weatherManual()))
                .on("/weather/", LoopbackServer.json("{\"sky\":\"fog\"}"));

        try (UtcpClient client = Utcp.createClient(rootDir, Map.of("manual_call_templates", List.of(Map.of("name",
                "weather", "call_template_type", "http", "url", server.url("/utcp")))));
                ToolStream stream = client.callToolStreaming("weather.get_weather", Map.of("city", "Kyoto"))) {
            assertThat(stream).toIterable().containsExactly(Map.of("sky", "fog"));
        }
    }

    @Test
    void registersOpenApiDocumentAndCallsConvertedOperation() {
        server.on("/openapi.json", LoopbackServer.json(petsDocument(server.url(""))))
                .on("/pets/", (exchange, request) -> LoopbackServer.respond(exchange, 200, "application/json",
                        "{\"path\":\"" + request.path() + "\",\"verbose\":\"" + request.query().get("verbose")
                                + "\"}"));

        try (UtcpClient client = Utcp.createClient(rootDir, Map.of("variables", Map.of("pets_API_KEY",
                "pet-secret"), "manual_call_templates",
                List.of(Map.of("name", "pets", "call_template_type",
                        "http", "url", server.url("/openapi.json")))))) {
            assertThat(client.searchTools("pet", 10)).extracting(Tool::name).containsExactly("pets.getPet");

            Object pet = client.callTool("pets.getPet", Map.of("petId", 7, "verbose", true));

            assertThat(pet).isEqualTo(Map.of("path", "/pets/7", "verbose", "true"));
            assertThat(server.lastRequest("/pets/7").header("X-API-Key")).contains("pet-secret");
        }
    }

    @Test
    void registersOpenApiYamlDocumentFromConfigFileAndSendsRequestBody() throws IOException {
        server.on("/openapi.yaml", (exchange, request) -> LoopbackServer.respond(exchange, 200, "application/yaml",
                ordersYamlDocument(server.url(""))))
                .on("/orders", (exchange, request) -> LoopbackServer.respond(exchange, 201, "application/json",
                        "{\"received\":" + request.body() + "}"));
        Path configFile = rootDir.resolve("utcp.yaml");
        Files.writeString(configFile, """
                manual_call_templates:
                  - name: shop
                    call_template_type: http
                    url: %s
                """.formatted(server.url("/openapi.yaml")));

        try (UtcpClient client = Utcp.createClient(rootDir, configFile)) {
            assertThat(client.searchTools("order", 10)).extracting(Tool::name).containsExactly("shop.createOrder");

            Object created = client.callTool("shop.createOrder", Map.of("body", Map.of("item", "tea", "count", 2)));

            assertThat(created).isEqualTo(Map.of("received", Map.of("item", "tea", "count", 2)));
        }
        LoopbackServer.Request post = server.lastRequest("/orders");
        assertThat(post.method()).isEqualTo("POST");
        assertThat(post.header("Content-Type")).contains("application/json");
    }

    @Test
    void discoversManualsThroughSseAndStreamableHttpTemplates() {
        server.on("/sse-manual", (exchange, request) -> LoopbackServer.respond(exchange, 200, "application/yaml",
                weatherManual().replace("\"name\": \"weather\"", "\"name\": \"events\"")))
                .on("/stream-manual", LoopbackServer.json(weatherManual().replace("\"name\": \"weather\"",
                        "\"name\": \"stream\"")))
                .on("/weather/", LoopbackServer.json("{\"sky\":\"snow\"}"));

        try (UtcpClient client = Utcp.createClient(rootDir, Map.of("manual_call_templates", List.of(Map.of("name",
                "events", "call_template_type", "sse", "url", server.url("/sse-manual"),
                "allowed_communication_protocols", List.of("http")),
                Map.of("name", "stream", "call_template_type",
                        "streamable_http", "http_method", "POST", "url", server.url("/stream-manual"),
                        "allowed_communication_protocols", List.of("http")))))) {
            assertThat(client.searchTools("forecast", 2)).extracting(Tool::name).containsExactlyInAnyOrder(
                    "events.get_weather", "stream.get_weather");
            assertThat(client.callTool("events.get_weather", Map.of("city", "Sapporo"))).isEqualTo(Map.of("sky",
                    "snow"));
            assertThat(client.callTool("stream.get_weather", Map.of("city", "Sendai"))).isEqualTo(Map.of("sky",
                    "snow"));
        }
        assertThat(server.lastRequest("/sse-manual").method()).isEqualTo("GET");
        assertThat(server.lastRequest("/stream-manual").method()).isEqualTo("POST");
    }

    @Test
    void reportsFailedRegistrationWithoutRegisteringTools() {
        server.on("/missing", LoopbackServer.status(404));

        try (UtcpClient client = Utcp.createClient(rootDir, Map.of("manual_call_templates", List.of(Map.of("name",
                "broken", "call_template_type", "http", "url", server.url("/missing")))))) {
            assertThat(client.searchTools("anything", 10)).isEmpty();

            RegisterManualResult result = client.registerManual(template(Map.of("name", "broken",
                    "call_template_type", "http", "url", server.url("/missing"))));

            assertThat(result.success()).isFalse();
            assertThat(result.errors()).singleElement().asString().contains("404");
            assertThat(client.deregisterManual("broken")).isFalse();
        }
    }

    @Test
    void reportsToolErrorStatusAsException() {
        server.on("/utcp", LoopbackServer.json(weatherManual()))
                .on("/weather/", LoopbackServer.status(500));

        try (UtcpClient client = Utcp.createClient(rootDir, Map.of("manual_call_templates", List.of(Map.of("name",
                "weather", "call_template_type", "http", "url", server.url("/utcp")))))) {
            assertThatThrownBy(() -> client.callTool("weather.get_weather", Map.of("city", "Nara")))
                    .isInstanceOf(UtcpException.class)
                    .hasMessageContaining("500");
        }
    }

    private static CallTemplate template(Map<String, ?> map) {
        return UtcpRegistry.defaultRegistry().callTemplateFromMap(map);
    }

    private String weatherManual() {
        return """
                {
                  "utcp_version": "1.0.1",
                  "manual_version": "1.0.0",
                  "tools": [
                    {
                      "name": "get_weather",
                      "description": "Current weather forecast for a city",
                      "tags": ["weather"],
                      "inputs": {"type": "object", "properties": {"city": {"type": "string"}}},
                      "tool_call_template": {
                        "name": "weather",
                        "call_template_type": "http",
                        "http_method": "GET",
                        "url": "%s"
                      }
                    },
                    {
                      "name": "save_note",
                      "description": "Save notes about the weather",
                      "tags": ["storage"],
                      "inputs": {"type": "object", "properties": {"note": {"type": "object"}}},
                      "tool_call_template": {
                        "name": "weather",
                        "call_template_type": "http",
                        "http_method": "POST",
                        "url": "%s",
                        "body_field": "note"
                      }
                    }
                  ]
                }
                """.formatted(server.url("/weather/current"), server.url("/notes"));
    }

    private static String ordersYamlDocument(String baseUrl) {
        return """
                openapi: 3.0.3
                info:
                  title: Shop
                  version: 1.0.0
                servers:
                  - url: %s
                paths:
                  /orders:
                    post:
                      operationId: createOrder
                      summary: Place an order
                      tags: [order]
                      requestBody:
                        required: true
                        content:
                          application/json:
                            schema:
                              type: object
                              properties:
                                item: {type: string}
                                count: {type: integer}
                      responses:
                        "201":
                          description: The order
                """.formatted(baseUrl);
    }

    private static String petsDocument(String baseUrl) {
        return """
                {
                  "openapi": "3.0.3",
                  "info": {"title": "Pet store", "version": "1.0.0"},
                  "servers": [{"url": "%s"}],
                  "components": {
                    "securitySchemes": {
                      "key": {"type": "apiKey", "in": "header", "name": "X-API-Key"}
                    }
                  },
                  "security": [{"key": []}],
                  "paths": {
                    "/pets/{petId}": {
                      "get": {
                        "operationId": "getPet",
                        "summary": "Find a pet by id",
                        "tags": ["pet"],
                        "parameters": [
                          {"name": "petId", "in": "path", "required": true, "schema": {"type": "integer"}},
                          {"name": "verbose", "in": "query", "schema": {"type": "boolean"}}
                        ],
                        "responses": {"200": {"description": "The pet"}}
                      }
                    }
                  }
                }
                """.formatted(baseUrl);
    }
}
