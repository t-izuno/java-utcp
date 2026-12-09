package io.nncdevel.utcp.openapi;

import static io.nncdevel.utcp.openapi.Fixtures.convert;
import static io.nncdevel.utcp.openapi.Fixtures.template;
import static io.nncdevel.utcp.openapi.Fixtures.tool;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.data.UtcpManual;
import io.nncdevel.utcp.exception.UtcpSerializerValidationException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class InputConversionTest {

    @Nested
    class Parameters {

        @Test
        void pathParameterIsARequiredProperty() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    paths:
                      /users/{id}:
                        get:
                          operationId: getUser
                          parameters:
                            - {name: id, in: path, required: true, description: User id, schema: {type: string}}
                    """);

            assertThat(tool(manual, "getUser").inputs().toMap()).isEqualTo(Map.of("type", "object", "properties", Map
                    .of("id", Map.of("type", "string", "description", "User id")), "required", List.of("id")));
        }

        @Test
        void queryParametersAreRequiredOnlyWhenDeclaredSo() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    paths:
                      /weather:
                        get:
                          operationId: weather
                          parameters:
                            - {name: q, in: query, required: true, schema: {type: string}}
                            - {name: units, in: query, schema: {type: string, enum: [metric, imperial]}}
                    """);

            assertThat(tool(manual, "weather").inputs().toMap()).isEqualTo(Map.of("type", "object", "properties", Map
                    .of("q", Map.of("type", "string"), "units", Map.of("type", "string", "enum", List.of("metric",
                            "imperial"))),
                    "required", List.of("q")));
        }

        @Test
        void operationWithoutParametersHasAnEmptyObjectSchema() {
            UtcpManual manual = convert("openapi: 3.0.3\npaths: {/ping: {get: {operationId: ping}}}\n");

            assertThat(tool(manual, "ping").inputs().toMap()).isEqualTo(Map.of("type", "object", "properties", Map
                    .of()));
        }

        @Test
        void headerParametersAreListedAsHeaderFields() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    paths:
                      /items:
                        get:
                          operationId: items
                          parameters:
                            - {name: X-Request-Id, in: header, schema: {type: string}}
                            - {name: page, in: query, schema: {type: integer}}
                    """);

            assertThat(template(manual, "items")).containsEntry("header_fields", List.of("X-Request-Id"));
            assertThat(tool(manual, "items").inputs().properties()).containsOnlyKeys("X-Request-Id", "page");
        }

        @Test
        void cookieParametersAreLeftOut() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    paths:
                      /items:
                        get:
                          operationId: items
                          parameters:
                            - {name: session, in: cookie, required: true, schema: {type: string}}
                            - {name: page, in: query, schema: {type: integer}}
                    """);

            assertThat(tool(manual, "items").inputs().toMap()).isEqualTo(Map.of("type", "object", "properties", Map
                    .of("page", Map.of("type", "integer"))));
        }

        @Test
        void operationParameterOverridesPathParameterWithSameNameAndLocation() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    paths:
                      /items/{id}:
                        parameters:
                          - {name: id, in: path, required: true, schema: {type: string}}
                          - {name: limit, in: query, schema: {type: integer}}
                        get:
                          operationId: getItem
                          parameters:
                            - {name: limit, in: query, required: true, schema: {type: integer, maximum: 10}}
                    """);

            assertThat(tool(manual, "getItem").inputs().toMap()).isEqualTo(Map.of("type", "object", "properties", Map
                    .of("id", Map.of("type", "string"), "limit", Map.of("type", "integer", "maximum", 10)),
                    "required", List.of("id", "limit")));
        }

        @ParameterizedTest
        @CsvSource({"path, query", "query, header", "header, path"})
        void parametersOfTheSameNameInDifferentLocationsFailTheConversion(String first, String second) {
            assertThatThrownBy(() -> convert("""
                    openapi: 3.0.3
                    paths:
                      /items/{id}:
                        get:
                          operationId: getItem
                          parameters:
                            - {name: id, in: %s, required: true, schema: {type: string}}
                            - {name: id, in: %s, schema: {type: string}}
                    """.formatted(first, second))).isInstanceOf(UtcpSerializerValidationException.class)
                    .hasMessageContaining("'getItem'").hasMessageContaining("'id'")
                    .hasMessageContaining(first).hasMessageContaining(second);
        }

        @Test
        void cookieParameterMayShareItsNameWithAQueryParameter() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    paths:
                      /items:
                        get:
                          operationId: items
                          parameters:
                            - {name: page, in: cookie, schema: {type: string}}
                            - {name: page, in: query, schema: {type: integer}}
                    """);

            assertThat(tool(manual, "items").inputs().properties()).containsOnlyKeys("page");
        }

        @Test
        void referencedParameterIsResolved() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    paths:
                      /items:
                        get:
                          operationId: items
                          parameters: [{$ref: '#/components/parameters/Limit'}]
                    components:
                      parameters:
                        Limit: {name: limit, in: query, required: true, schema: {$ref: '#/components/schemas/Count'}}
                      schemas:
                        Count: {type: integer, minimum: 1}
                    """);

            assertThat(tool(manual, "items").inputs().toMap()).isEqualTo(Map.of("type", "object", "properties", Map
                    .of("limit", Map.of("type", "integer", "minimum", 1)), "required", List.of("limit")));
        }

        @Test
        void parameterWithContentUsesTheSchemaOfItsMediaType() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    paths:
                      /search:
                        get:
                          operationId: search
                          parameters:
                            - name: filter
                              in: query
                              content: {application/json: {schema: {type: object}}}
                    """);

            assertThat(tool(manual, "search").inputs().properties().get("filter").toMap()).isEqualTo(Map.of("type",
                    "object"));
        }

        @Test
        void swagger2ParameterKeywordsBecomeTheSchema() {
            UtcpManual manual = convert("""
                    swagger: '2.0'
                    host: api.example.com
                    paths:
                      /pets:
                        get:
                          operationId: findPets
                          parameters:
                            - name: tags
                              in: query
                              description: Tags to filter by
                              required: false
                              type: array
                              items: {type: string}
                              collectionFormat: csv
                    """);

            assertThat(tool(manual, "findPets").inputs().toMap()).isEqualTo(Map.of("type", "object", "properties", Map
                    .of("tags", Map.of("type", "array", "items", Map.of("type", "string"), "description",
                            "Tags to filter by"))));
        }

        @Test
        void parametersWithoutANameOrLocationAreSkipped() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    paths:
                      /items:
                        get:
                          operationId: items
                          parameters:
                            - {in: query, schema: {type: string}}
                            - {name: nowhere, schema: {type: string}}
                            - {name: page, in: query, schema: {type: integer}}
                    """);

            assertThat(tool(manual, "items").inputs().properties()).containsOnlyKeys("page");
        }

        @Test
        void parameterWithEmptyContentAcceptsAnyValue() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    paths:
                      /items:
                        get:
                          operationId: items
                          parameters:
                            - {name: filter, in: query, content: {}}
                    """);

            assertThat(tool(manual, "items").inputs().toMap()).isEqualTo(Map.of("type", "object", "properties", Map
                    .of("filter", Map.of())));
        }

        @Test
        void emptyOrNonTextDescriptionIsLeftOut() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    paths:
                      /items:
                        get:
                          operationId: items
                          parameters:
                            - {name: a, in: query, description: '', schema: {type: string}}
                            - {name: b, in: query, description: 5, schema: {type: string}}
                    """);

            assertThat(tool(manual, "items").inputs().toMap()).isEqualTo(Map.of("type", "object", "properties", Map
                    .of("a", Map.of("type", "string"), "b", Map.of("type", "string"))));
        }
    }

    @Nested
    class RequestBody {

        @Test
        void jsonRequestBodyBecomesTheBodyField() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    paths:
                      /pets:
                        post:
                          operationId: createPet
                          requestBody:
                            description: The pet to add
                            required: true
                            content:
                              application/xml: {schema: {type: string}}
                              application/json:
                                schema: {type: object, properties: {name: {type: string}}, required: [name]}
                    """);

            assertThat(tool(manual, "createPet").inputs().toMap()).isEqualTo(Map.of("type", "object", "properties", Map
                    .of("body", Map.of("type", "object", "properties", Map.of("name", Map.of("type", "string")),
                            "required", List.of("name"), "description", "The pet to add")),
                    "required", List.of(
                            "body")));
            assertThat(template(manual, "createPet")).containsEntry("body_field", "body").containsEntry(
                    "content_type", "application/json");
        }

        @Test
        void optionalRequestBodyIsNotRequired() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    paths:
                      /pets:
                        post:
                          operationId: createPet
                          requestBody:
                            content:
                              application/json:
                                schema: {type: object, required: [name]}
                    """);

            assertThat(tool(manual, "createPet").inputs().required()).isEmpty();
        }

        @Test
        void nonJsonRequestBodyKeepsItsMediaType() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    paths:
                      /login:
                        post:
                          operationId: login
                          requestBody:
                            content:
                              application/x-www-form-urlencoded:
                                schema: {type: object, properties: {user: {type: string}}}
                    """);

            assertThat(template(manual, "login")).containsEntry("content_type", "application/x-www-form-urlencoded")
                    .containsEntry("body_field", "body");
        }

        @Test
        void jsonMediaTypeWithParametersIsPreferredOverOtherMediaTypes() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    paths:
                      /login:
                        post:
                          operationId: login
                          requestBody:
                            content:
                              text/plain: {schema: {type: string}}
                              'application/json ; charset=utf-8': {schema: {type: object}}
                    """);

            assertThat(template(manual, "login")).containsEntry("content_type", "application/json ; charset=utf-8");
        }

        @Test
        void wildcardMediaTypeIsSentAsJson() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    paths:
                      /echo:
                        post:
                          operationId: echo
                          requestBody: {content: {'*/*': {schema: {type: object}}}}
                    """);

            assertThat(template(manual, "echo")).containsEntry("content_type", "application/json");
        }

        @Test
        void requestBodyWithoutContentAddsNoBody() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    paths:
                      /echo:
                        post:
                          operationId: echo
                          requestBody: {content: {}}
                    """);

            assertThat(template(manual, "echo")).doesNotContainKeys("body_field", "content_type");
            assertThat(tool(manual, "echo").inputs().properties()).isEmpty();
        }

        @Test
        void bodyPropertyIsRenamedWhenAParameterIsNamedBody() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    paths:
                      /notes:
                        post:
                          operationId: addNote
                          parameters: [{name: body, in: query, schema: {type: string}}]
                          requestBody: {content: {application/json: {schema: {type: object}}}}
                    """);

            assertThat(tool(manual, "addNote").inputs().properties()).containsOnlyKeys("body", "request_body");
            assertThat(template(manual, "addNote")).containsEntry("body_field", "request_body");
        }

        @Test
        void swagger2BodyParameterBecomesTheBodyField() {
            UtcpManual manual = convert("""
                    swagger: '2.0'
                    host: api.example.com
                    consumes: [application/xml, application/json]
                    paths:
                      /pets:
                        post:
                          operationId: addPet
                          parameters:
                            - {name: pet, in: body, required: true, description: Pet object, schema: {type: object}}
                    """);

            assertThat(tool(manual, "addPet").inputs().toMap()).isEqualTo(Map.of("type", "object", "properties", Map
                    .of("body", Map.of("type", "object", "description", "Pet object")), "required", List.of("body")));
            assertThat(template(manual, "addPet")).containsEntry("body_field", "body").containsEntry("content_type",
                    "application/json");
        }

        @Test
        void swagger2BodyDefaultsToJsonWithoutConsumes() {
            UtcpManual manual = convert("""
                    swagger: '2.0'
                    host: api.example.com
                    paths:
                      /pets:
                        post:
                          operationId: addPet
                          consumes: []
                          parameters: [{name: pet, in: body, schema: {type: object}}]
                    """);

            assertThat(template(manual, "addPet")).containsEntry("content_type", "application/json");
        }

        @Test
        void swagger2FormParametersBecomeTheBodyObject() {
            UtcpManual manual = convert("""
                    swagger: '2.0'
                    host: api.example.com
                    paths:
                      /pets/{id}:
                        post:
                          operationId: updatePetWithForm
                          consumes: [application/x-www-form-urlencoded]
                          parameters:
                            - {name: id, in: path, required: true, type: string}
                            - {name: name, in: formData, required: true, type: string}
                            - {name: status, in: formData, type: string}
                    """);

            assertThat(tool(manual, "updatePetWithForm").inputs().toMap()).isEqualTo(Map.of("type", "object",
                    "properties", Map.of("id", Map.of("type", "string"), "body", Map.of("type", "object",
                            "properties", Map.of("name", Map.of("type", "string"), "status", Map.of("type",
                                    "string")),
                            "required", List.of("name"))),
                    "required", List.of("id", "body")));
            assertThat(template(manual, "updatePetWithForm")).containsEntry("content_type",
                    "application/x-www-form-urlencoded");
        }

        @Test
        void swagger2FileUploadIsMultipart() {
            UtcpManual manual = convert("""
                    swagger: '2.0'
                    host: api.example.com
                    consumes: [application/x-www-form-urlencoded, multipart/form-data]
                    paths:
                      /upload:
                        post:
                          operationId: upload
                          parameters: [{name: file, in: formData, type: file}]
                    """);

            assertThat(template(manual, "upload")).containsEntry("content_type", "multipart/form-data");
            assertThat(tool(manual, "upload").inputs().required()).isEmpty();
        }

        @Test
        void swagger2FormIsUrlEncodedWithoutConsumes() {
            UtcpManual manual = convert("""
                    swagger: '2.0'
                    host: api.example.com
                    paths:
                      /login:
                        post:
                          operationId: login
                          parameters: [{name: user, in: formData, type: string}]
                    """);

            assertThat(template(manual, "login")).containsEntry("content_type", "application/x-www-form-urlencoded");
        }

        @Test
        void swagger2FormDeclaredOnlyAsMultipartIsMultipart() {
            UtcpManual manual = convert("""
                    swagger: '2.0'
                    host: api.example.com
                    consumes: [multipart/form-data]
                    paths:
                      /login:
                        post:
                          operationId: login
                          parameters: [{name: user, in: formData, type: string}]
                    """);

            assertThat(template(manual, "login")).containsEntry("content_type", "multipart/form-data");
        }

        @Test
        void swagger2FormWithoutFileThatAllowsBothFormEncodingsIsUrlEncoded() {
            UtcpManual manual = convert("""
                    swagger: '2.0'
                    host: api.example.com
                    consumes: [multipart/form-data, application/x-www-form-urlencoded]
                    paths:
                      /login:
                        post:
                          operationId: login
                          parameters: [{name: user, in: formData, type: string}]
                    """);

            assertThat(template(manual, "login")).containsEntry("content_type", "application/x-www-form-urlencoded");
        }

        @Test
        void swagger2FormWithAFileIsMultipartEvenWhenOnlyUrlEncodingIsDeclared() {
            UtcpManual manual = convert("""
                    swagger: '2.0'
                    host: api.example.com
                    consumes: [application/x-www-form-urlencoded]
                    paths:
                      /upload:
                        post:
                          operationId: upload
                          parameters: [{name: file, in: formData, type: file}]
                    """);

            assertThat(template(manual, "upload")).containsEntry("content_type", "multipart/form-data");
        }

        @Test
        void firstStructuredJsonMediaTypeIsChosenWithoutApplicationJson() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    paths:
                      /echo:
                        post:
                          operationId: echo
                          requestBody:
                            content:
                              application/merge-patch+json: {schema: {type: object}}
                              application/problem+json: {schema: {type: object}}
                    """);

            assertThat(template(manual, "echo")).containsEntry("content_type", "application/merge-patch+json");
        }

        @Test
        void bodyFieldThatCollidesWithAParameterIsRejected() {
            assertThatThrownBy(() -> convert("""
                    openapi: 3.0.3
                    paths:
                      /echo:
                        post:
                          operationId: echo
                          parameters:
                            - {name: body, in: query, schema: {type: string}}
                            - {name: request_body, in: query, schema: {type: string}}
                          requestBody: {content: {application/json: {schema: {type: object}}}}
                    """)).isInstanceOf(UtcpSerializerValidationException.class).hasMessageContaining(
                    "parameter 'request_body' both in query and in body");
        }
    }
}
