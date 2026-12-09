package io.nncdevel.utcp.openapi;

import static io.nncdevel.utcp.openapi.Fixtures.REGISTRY;
import static io.nncdevel.utcp.openapi.Fixtures.convert;
import static io.nncdevel.utcp.openapi.Fixtures.template;
import static io.nncdevel.utcp.openapi.Fixtures.tool;
import static io.nncdevel.utcp.openapi.Fixtures.yaml;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.data.UtcpManual;
import io.nncdevel.utcp.data.UtcpVersion;
import io.nncdevel.utcp.exception.UtcpSerializerValidationException;
import io.nncdevel.utcp.impl.CorePlugin;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class OpenApiConverterTest {

    @Nested
    class Detection {

        @Test
        void documentWithOpenapiFieldIsOpenApi() {
            assertThat(OpenApiConverter.isOpenApiDocument(Map.of("openapi", "3.0.3"))).isTrue();
        }

        @Test
        void documentWithSwaggerFieldIsOpenApi() {
            assertThat(OpenApiConverter.isOpenApiDocument(Map.of("swagger", "2.0"))).isTrue();
        }

        @Test
        void utcpManualIsNotOpenApi() {
            assertThat(OpenApiConverter.isOpenApiDocument(Map.of("utcp_version", "1.0.1", "tools", List.of())))
                    .isFalse();
        }
    }

    @Nested
    class Operations {

        @Test
        void everyOperationWithASupportedMethodBecomesATool() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    info: {title: Pets, version: 1.0.0}
                    servers: [{url: 'https://api.example.com'}]
                    paths:
                      /pets:
                        get: {operationId: listPets, responses: {'200': {description: ok}}}
                        post: {operationId: createPet, responses: {'201': {description: created}}}
                      /pets/{id}:
                        put: {operationId: replacePet, responses: {'200': {description: ok}}}
                        patch: {operationId: updatePet, responses: {'200': {description: ok}}}
                        delete: {operationId: deletePet, responses: {'204': {description: gone}}}
                    """);

            assertThat(manual.tools()).extracting(Tool::name).containsExactly("listPets", "createPet", "replacePet",
                    "updatePet", "deletePet");
            assertThat(manual.tools()).extracting(t -> template(t).get("http_method")).containsExactly("GET", "POST",
                    "PUT", "PATCH", "DELETE");
        }

        @Test
        void methodsTheHttpCallTemplateCannotExpressAreSkipped() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    paths:
                      /pets:
                        summary: not an operation
                        parameters: []
                        head: {operationId: headPets}
                        options: {operationId: optionsPets}
                        trace: {operationId: tracePets}
                        get: {operationId: listPets}
                    """);

            assertThat(manual.tools()).extracting(Tool::name).containsExactly("listPets");
        }

        @Test
        void operationWithoutOperationIdIsNamedAfterMethodAndPath() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    paths:
                      /users/{user-id}/posts.json:
                        get: {}
                      /:
                        post: {}
                    """);

            assertThat(manual.tools()).extracting(Tool::name).containsExactly("get_users_user_id_posts_json", "post");
        }

        @ParameterizedTest
        @CsvSource({
                "/, get",
                "/a, get_a",
                "/a/, get_a",
                "//a//, get_a",
                "/_a_, get_a",
                "/a__b, get_a_b",
                "/{id}, get_id",
                "/caf\u00e9, get_caf"
        })
        void generatedNameHasNoUnderscoreAtEitherEndOfThePathPart(String path, String expected) {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    paths:
                      '%s':
                        get: {}
                    """.formatted(path));

            assertThat(manual.tools()).extracting(Tool::name).containsExactly(expected);
        }

        @Test
        void duplicateOperationIdsFailTheConversionNamingBothOperations() {
            Map<String, Object> document = yaml("""
                    openapi: 3.0.3
                    paths:
                      /a:
                        get: {operationId: same}
                      /b:
                        post: {operationId: same}
                    """);

            assertThatThrownBy(() -> OpenApiConverter.builder(document, REGISTRY).build().convert())
                    .isInstanceOf(UtcpSerializerValidationException.class)
                    .hasMessageContaining("'GET /a'").hasMessageContaining("'POST /b'")
                    .hasMessageContaining("'same'");
        }

        @Test
        void generatedNamesThatCollideFailTheConversionNamingBothOperations() {
            Map<String, Object> document = yaml("""
                    openapi: 3.0.3
                    paths:
                      /a-b:
                        get: {}
                      /a/b:
                        get: {}
                    """);

            assertThatThrownBy(() -> OpenApiConverter.builder(document, REGISTRY).build().convert())
                    .isInstanceOf(UtcpSerializerValidationException.class)
                    .hasMessageContaining("'GET /a-b'").hasMessageContaining("'GET /a/b'")
                    .hasMessageContaining("'get_a_b'");
        }

        @Test
        void operationIdEqualToAGeneratedNameFailsTheConversion() {
            Map<String, Object> document = yaml("""
                    openapi: 3.0.3
                    paths:
                      /a:
                        get: {}
                      /b:
                        get: {operationId: get_a}
                    """);

            assertThatThrownBy(() -> OpenApiConverter.builder(document, REGISTRY).build().convert())
                    .isInstanceOf(UtcpSerializerValidationException.class)
                    .hasMessageContaining("'GET /a'").hasMessageContaining("'GET /b'");
        }

        @Test
        void descriptionIsTheSummaryWhenPresent() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    paths:
                      /a:
                        get: {operationId: both, summary: Short, description: Long text}
                      /b:
                        get: {operationId: descriptionOnly, description: Long text}
                      /c:
                        get: {operationId: neither}
                    """);

            assertThat(tool(manual, "both").description()).isEqualTo("Short");
            assertThat(tool(manual, "descriptionOnly").description()).isEqualTo("Long text");
            assertThat(tool(manual, "neither").description()).isEmpty();
        }

        @Test
        void tagsAreCopiedFromTheOperation() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    paths:
                      /pets:
                        get: {operationId: listPets, tags: [pets, read]}
                        post: {operationId: createPet}
                    """);

            assertThat(tool(manual, "listPets").tags()).containsExactly("pets", "read");
            assertThat(tool(manual, "createPet").tags()).isEmpty();
        }

        @Test
        void documentWithoutPathsGivesAnEmptyManual() {
            assertThat(convert("openapi: 3.1.0\ninfo: {title: Hooks, version: '1'}\n").tools()).isEmpty();
        }
    }

    @Nested
    class Manual {

        @Test
        void manualVersionIsTheDocumentVersion() {
            UtcpManual manual = convert("openapi: 3.0.3\ninfo: {title: T, version: 2.4.1}\npaths: {}\n");

            assertThat(manual.manualVersion()).isEqualTo("2.4.1");
            assertThat(manual.utcpVersion()).isEqualTo(UtcpVersion.SPEC_VERSION);
        }

        @Test
        void manualVersionDefaultsWithoutDocumentVersion() {
            assertThat(convert("openapi: 3.0.3\npaths: {}\n").manualVersion()).isEqualTo(
                    UtcpManual.DEFAULT_MANUAL_VERSION);
        }

        @Test
        void manualRoundTripsThroughTheRegistry() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    servers: [{url: 'https://api.example.com'}]
                    paths:
                      /pets/{id}:
                        get:
                          operationId: getPet
                          parameters: [{name: id, in: path, required: true, schema: {type: string}}]
                    """);

            assertThat(REGISTRY.manualFromMap(REGISTRY.manualToMap(manual))).isEqualTo(manual);
        }
    }

    @Nested
    class CallTemplate {

        @Test
        void callTemplateUsesTheHttpFieldsOfTheUtcpReference() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    info: {title: Pets, version: 1.0.0}
                    servers: [{url: 'https://api.example.com/v1/'}]
                    paths:
                      /pets/{id}:
                        get:
                          operationId: getPet
                          parameters: [{name: id, in: path, required: true, schema: {type: string}}]
                    """);

            assertThat(template(manual, "getPet")).isEqualTo(Map.of("name", "Pets", "call_template_type", "http",
                    "http_method", "GET", "url", "https://api.example.com/v1/pets/{id}"));
        }

        @Test
        void callTemplateNameIsTheTitleNormalizedAsAManualName() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    info: {title: '\u5929\u6c17 API v2.5 (beta) \u00bd', version: '1'}
                    paths: {/w: {get: {operationId: w}}}
                    """);

            assertThat(template(manual, "w")).containsEntry("name", "\u5929\u6c17_API_v2_5__beta__\u00bd");
        }

        @Test
        void explicitCallTemplateNameWinsOverTheTitle() {
            UtcpManual manual = OpenApiConverter.builder(yaml("""
                    openapi: 3.0.3
                    info: {title: Weather, version: '1'}
                    paths: {/w: {get: {operationId: w}}}
                    """), REGISTRY).callTemplateName("openweather").build().convert();

            assertThat(template(manual, "w")).containsEntry("name", "openweather");
        }

        @Test
        void withoutTitleEveryToolSharesOneGeneratedName() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    paths: {/a: {get: {operationId: a}}, /b: {get: {operationId: b}}}
                    """);

            Object name = template(manual, "a").get("name");
            assertThat(name).asString().startsWith("openapi_");
            assertThat(template(manual, "b")).containsEntry("name", name);
        }

        @Test
        void registryWithoutHttpCallTemplateIsRejected() {
            UtcpRegistry coreOnly = UtcpRegistry.of(new CorePlugin());
            OpenApiConverter converter = OpenApiConverter.builder(yaml("""
                    openapi: 3.0.3
                    paths: {/a: {get: {operationId: a}}}
                    """), coreOnly).build();

            assertThatThrownBy(converter::convert).isInstanceOf(UtcpSerializerValidationException.class)
                    .hasMessageContaining("call_template_type");
        }
    }

    @Nested
    class Outputs {

        @Test
        void outputsAreTheJsonSchemaOfTheLowestSuccessResponse() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    paths:
                      /pets:
                        post:
                          operationId: createPet
                          responses:
                            '400': {description: bad, content: {application/json: {schema: {type: string}}}}
                            '202': {description: accepted, content: {application/json: {schema: {type: integer}}}}
                            '201':
                              description: created
                              content:
                                application/json:
                                  schema: {type: object, properties: {id: {type: string}}, required: [id]}
                            default: {description: error, content: {application/json: {schema: {type: boolean}}}}
                    """);

            assertThat(tool(manual, "createPet").outputs().toMap()).isEqualTo(Map.of("type", "object", "properties",
                    Map.of("id", Map.of("type", "string")), "required", List.of("id")));
        }

        @Test
        void rangeResponseIsUsedWithoutExplicitSuccessCode() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    paths:
                      /a:
                        get:
                          operationId: a
                          responses:
                            2XX: {description: ok, content: {application/json: {schema: {type: array}}}}
                    """);

            assertThat(tool(manual, "a").outputs().toMap()).isEqualTo(Map.of("type", "array"));
        }

        @Test
        void otherJsonMediaTypeIsUsedWhenApplicationJsonIsAbsent() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    paths:
                      /a:
                        get:
                          operationId: a
                          responses:
                            '200':
                              description: ok
                              content:
                                text/plain: {schema: {type: string}}
                                application/hal+json; charset=utf-8: {schema: {type: object}}
                    """);

            assertThat(tool(manual, "a").outputs().toMap()).isEqualTo(Map.of("type", "object"));
        }

        @ParameterizedTest
        @ValueSource(strings = {"200", "299"})
        void explicitSuccessCodeGivesTheOutputs(String code) {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    paths:
                      /a:
                        get:
                          operationId: a
                          responses:
                            '%s': {description: ok, content: {application/json: {schema: {type: string}}}}
                    """.formatted(code));

            assertThat(tool(manual, "a").outputs().toMap()).isEqualTo(Map.of("type", "string"));
        }

        @ParameterizedTest
        @ValueSource(strings = {"199", "300", "20", "2000", "2\u0661\u0662", "2x0", "20x"})
        void keyThatIsNotTwoFollowedByTwoAsciiDigitsGivesNoOutputs(String code) {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    paths:
                      /a:
                        get:
                          operationId: a
                          responses:
                            '%s': {description: ok, content: {application/json: {schema: {type: string}}}}
                    """.formatted(code));

            assertThat(tool(manual, "a").outputs().toMap()).isEmpty();
        }

        @Test
        void outputsAreEmptyWithoutJsonContent() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    paths:
                      /a:
                        get:
                          operationId: a
                          responses:
                            '200': {description: ok, content: {text/csv: {schema: {type: string}}}}
                    """);

            assertThat(tool(manual, "a").outputs().toMap()).isEmpty();
        }

        @Test
        void outputsAreEmptyWithoutSuccessResponse() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    paths:
                      /a:
                        get:
                          operationId: a
                          responses:
                            default: {description: any, content: {application/json: {schema: {type: string}}}}
                      /b:
                        get: {operationId: b}
                    """);

            assertThat(tool(manual, "a").outputs().toMap()).isEmpty();
            assertThat(tool(manual, "b").outputs().toMap()).isEmpty();
        }

        @Test
        void swagger2OutputsAreTheResponseSchema() {
            UtcpManual manual = convert("""
                    swagger: '2.0'
                    host: api.example.com
                    paths:
                      /a:
                        get:
                          operationId: a
                          responses:
                            '200': {description: ok, schema: {type: array, items: {type: string}}}
                    """);

            assertThat(tool(manual, "a").outputs().toMap()).isEqualTo(Map.of("type", "array", "items", Map.of(
                    "type", "string")));
        }
    }
}
