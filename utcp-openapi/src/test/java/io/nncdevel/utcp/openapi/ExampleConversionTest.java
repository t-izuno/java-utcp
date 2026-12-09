package io.nncdevel.utcp.openapi;

import static io.nncdevel.utcp.openapi.Fixtures.convert;
import static io.nncdevel.utcp.openapi.Fixtures.tool;
import static org.assertj.core.api.Assertions.assertThat;

import io.nncdevel.utcp.data.UtcpManual;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ExampleConversionTest {

    @Test
    void parameterAndSchemaExamplesBecomeTheExamplesOfTheProperty() {
        UtcpManual manual = convert("""
                openapi: 3.0.3
                paths:
                  /weather:
                    get:
                      operationId: weather
                      parameters:
                        - name: q
                          in: query
                          example: London
                          schema: {type: string, example: Paris}
                """);

        assertThat(tool(manual, "weather").inputs().properties().get("q").toMap()).isEqualTo(Map.of("type", "string",
                "examples", List.of("London", "Paris")));
    }

    @Test
    void namedExampleObjectsContributeTheirInlineValue() {
        UtcpManual manual = convert("""
                openapi: 3.0.3
                paths:
                  /weather:
                    get:
                      operationId: weather
                      parameters:
                        - name: units
                          in: query
                          schema: {type: string}
                          examples:
                            metric: {summary: Celsius, value: metric}
                            shared: {$ref: '#/components/examples/Imperial'}
                            remote: {externalValue: 'https://example.com/units.txt'}
                components:
                  examples:
                    Imperial: {value: imperial}
                """);

        assertThat(tool(manual, "weather").inputs().properties().get("units").toMap()).isEqualTo(Map.of("type",
                "string", "examples", List.of("metric", "imperial")));
    }

    @Test
    void schemaExamplesListIsKeptAndMergedWithoutDuplicates() {
        UtcpManual manual = convert("""
                openapi: 3.1.0
                paths:
                  /items:
                    get:
                      operationId: items
                      parameters:
                        - name: limit
                          in: query
                          example: 10
                          schema: {type: integer, examples: [10, 20]}
                """);

        assertThat(tool(manual, "items").inputs().properties().get("limit").toMap()).isEqualTo(Map.of("type",
                "integer", "examples", List.of(10, 20)));
    }

    @Test
    void duplicatesAreDetectedByTypeAndIgnoreKeyOrder() {
        UtcpManual manual = convert("""
                openapi: 3.0.3
                paths:
                  /items:
                    post:
                      operationId: addItem
                      requestBody:
                        content:
                          application/json:
                            example: {a: 1, b: 2}
                            examples:
                              same: {value: {b: 2, a: 1}}
                              number: {value: 1}
                              decimal: {value: 1.0}
                              flag: {value: true}
                            schema: {type: object}
                """);

        assertThat(tool(manual, "addItem").inputs().properties().get("body").get("examples")).isEqualTo(List.of(Map
                .of("a", 1, "b", 2), 1, 1.0, true));
    }

    @Test
    void mediaTypeAndSchemaExamplesOfTheRequestBodyAreMerged() {
        UtcpManual manual = convert("""
                openapi: 3.0.3
                paths:
                  /pets:
                    post:
                      operationId: createPet
                      requestBody:
                        content:
                          application/json:
                            example: {name: Rex}
                            schema:
                              type: object
                              example: {name: Tom}
                """);

        assertThat(tool(manual, "createPet").inputs().properties().get("body").toMap()).isEqualTo(Map.of("type",
                "object", "examples", List.of(Map.of("name", "Rex"), Map.of("name", "Tom"))));
    }

    @Test
    void contentParameterTakesExamplesFromItsMediaType() {
        UtcpManual manual = convert("""
                openapi: 3.0.3
                paths:
                  /search:
                    get:
                      operationId: search
                      parameters:
                        - name: filter
                          in: query
                          content:
                            application/json:
                              example: {tag: dog}
                              schema: {type: object}
                """);

        assertThat(tool(manual, "search").inputs().properties().get("filter").toMap()).isEqualTo(Map.of("type",
                "object", "examples", List.of(Map.of("tag", "dog"))));
    }

    @Test
    void swagger2BodySchemaExampleBecomesExamples() {
        UtcpManual manual = convert("""
                swagger: '2.0'
                host: api.example.com
                paths:
                  /pets:
                    post:
                      operationId: addPet
                      parameters:
                        - {name: pet, in: body, schema: {type: object, example: {name: Rex}}}
                """);

        assertThat(tool(manual, "addPet").inputs().properties().get("body").toMap()).isEqualTo(Map.of("type",
                "object", "examples", List.of(Map.of("name", "Rex"))));
    }

    @Test
    void swagger2ParameterExampleBecomesExamples() {
        UtcpManual manual = convert("""
                swagger: '2.0'
                host: api.example.com
                paths:
                  /pets:
                    get:
                      operationId: findPets
                      parameters:
                        - {name: status, in: query, type: string, example: sold}
                """);

        assertThat(tool(manual, "findPets").inputs().properties().get("status").toMap()).isEqualTo(Map.of("type",
                "string", "examples", List.of("sold")));
    }

    @Test
    void propertyWithoutExamplesGetsNoExamplesKeyword() {
        UtcpManual manual = convert("""
                openapi: 3.0.3
                paths:
                  /items:
                    get:
                      operationId: items
                      parameters:
                        - {name: page, in: query, schema: {type: integer}, examples: {remote: {externalValue: 'x'}}}
                """);

        assertThat(tool(manual, "items").inputs().properties().get("page").toMap()).isEqualTo(Map.of("type",
                "integer"));
    }
}
