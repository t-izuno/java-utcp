package io.nncdevel.utcp.openapi;

import static io.nncdevel.utcp.openapi.Fixtures.convert;
import static io.nncdevel.utcp.openapi.Fixtures.tool;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.data.UtcpManual;
import io.nncdevel.utcp.exception.UtcpSerializerValidationException;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RefResolutionTest {

    @Test
    void nestedReferencesAreInlined() {
        UtcpManual manual = convert("""
                openapi: 3.0.3
                paths:
                  /pets:
                    get:
                      operationId: listPets
                      responses:
                        '200':
                          description: ok
                          content:
                            application/json:
                              schema: {type: array, items: {$ref: '#/components/schemas/Pet'}}
                components:
                  schemas:
                    Pet:
                      type: object
                      properties:
                        owner: {$ref: '#/components/schemas/Owner'}
                    Owner:
                      type: object
                      properties: {name: {type: string}}
                """);

        assertThat(tool(manual, "listPets").outputs().toMap()).isEqualTo(Map.of("type", "array", "items", Map.of(
                "type", "object", "properties", Map.of("owner", Map.of("type", "object", "properties", Map.of("name",
                        Map.of("type", "string")))))));
    }

    @Test
    void referenceThatClosesACycleIsKept() {
        UtcpManual manual = convert("""
                openapi: 3.0.3
                paths:
                  /tree:
                    get:
                      operationId: tree
                      responses:
                        '200':
                          description: ok
                          content: {application/json: {schema: {$ref: '#/components/schemas/Node'}}}
                components:
                  schemas:
                    Node:
                      type: object
                      properties:
                        children: {type: array, items: {$ref: '#/components/schemas/Node'}}
                """);

        assertThat(tool(manual, "tree").outputs().toMap()).isEqualTo(Map.of("type", "object", "properties", Map.of(
                "children", Map.of("type", "array", "items", Map.of("$ref", "#/components/schemas/Node")))));
    }

    @Test
    void schemaReachedOnceInsideAndOnceOutsideACycleIsResolvedFromEachStart() {
        UtcpManual manual = convert(
                """
                        openapi: 3.0.3
                        paths:
                          /a:
                            get:
                              operationId: a
                              responses:
                                '200': {description: ok, content: {application/json: {schema: {$ref: '#/components/schemas/A'}}}}
                          /b:
                            get:
                              operationId: b
                              responses:
                                '200': {description: ok, content: {application/json: {schema: {$ref: '#/components/schemas/B'}}}}
                        components:
                          schemas:
                            A: {type: object, properties: {b: {$ref: '#/components/schemas/B'}}}
                            B: {type: object, properties: {a: {$ref: '#/components/schemas/A'}}}
                        """);

        assertThat(tool(manual, "a").outputs().toMap()).isEqualTo(Map.of("type", "object", "properties", Map.of("b",
                Map.of("type", "object", "properties", Map.of("a", Map.of("$ref", "#/components/schemas/A"))))));
        assertThat(tool(manual, "b").outputs().toMap()).isEqualTo(Map.of("type", "object", "properties", Map.of("a",
                Map.of("type", "object", "properties", Map.of("b", Map.of("$ref", "#/components/schemas/B"))))));
    }

    @Test
    void sameSchemaReferencedTwiceIsInlinedBothTimes() {
        UtcpManual manual = convert("""
                openapi: 3.0.3
                paths:
                  /move:
                    get:
                      operationId: move
                      responses:
                        '200':
                          description: ok
                          content:
                            application/json:
                              schema:
                                type: object
                                properties:
                                  from: {$ref: '#/components/schemas/Point'}
                                  to: {$ref: '#/components/schemas/Point'}
                components:
                  schemas:
                    Point: {type: object, properties: {x: {type: number}}}
                """);

        Map<String, Object> point = Map.of("type", "object", "properties", Map.of("x", Map.of("type", "number")));
        assertThat(tool(manual, "move").outputs().toMap()).isEqualTo(Map.of("type", "object", "properties", Map.of(
                "from", point, "to", point)));
    }

    @Test
    void escapedPointerTokensAreDecoded() {
        UtcpManual manual = convert("""
                openapi: 3.0.3
                paths:
                  /a:
                    get:
                      operationId: a
                      responses:
                        '200':
                          description: ok
                          content: {application/json: {schema: {$ref: '#/components/schemas/a~1b~0c%20d'}}}
                components:
                  schemas:
                    a/b~c d: {type: string}
                """);

        assertThat(tool(manual, "a").outputs().toMap()).isEqualTo(Map.of("type", "string"));
    }

    @Test
    void pointerIntoAnArrayIsResolved() {
        UtcpManual manual = convert("""
                openapi: 3.0.3
                paths:
                  /a:
                    get:
                      operationId: a
                      parameters:
                        - {name: first, in: query, schema: {type: string}}
                  /b:
                    get:
                      operationId: b
                      parameters: [{$ref: '#/paths/~1a/get/parameters/0'}]
                """);

        assertThat(tool(manual, "b").inputs().properties()).containsOnlyKeys("first");
    }

    @Test
    void siblingKeywordsRefineTheReferencedSchema() {
        UtcpManual manual = convert("""
                openapi: 3.1.0
                paths:
                  /a:
                    get:
                      operationId: a
                      responses:
                        '200':
                          description: ok
                          content:
                            application/json:
                              schema: {$ref: '#/components/schemas/Id', description: The new id}
                components:
                  schemas:
                    Id: {type: string, description: An id}
                """);

        assertThat(tool(manual, "a").outputs().toMap()).isEqualTo(Map.of("type", "string", "description",
                "The new id"));
    }

    @Test
    void referenceToAnotherDocumentIsKept() {
        UtcpManual manual = convert("""
                openapi: 3.0.3
                paths:
                  /a:
                    get:
                      operationId: a
                      responses:
                        '200':
                          description: ok
                          content: {application/json: {schema: {$ref: 'common.yaml#/Pet'}}}
                """);

        assertThat(tool(manual, "a").outputs().toMap()).isEqualTo(Map.of("$ref", "common.yaml#/Pet"));
    }

    @Test
    void propertyNamedRefIsNotTakenForAReference() {
        UtcpManual manual = convert("""
                openapi: 3.0.3
                paths:
                  /a:
                    get:
                      operationId: a
                      parameters:
                        - {name: q, in: query, schema: {type: object, properties: {$ref: {type: string}}}}
                """);

        assertThat(tool(manual, "a").inputs().properties().get("q").toMap()).isEqualTo(Map.of("type", "object",
                "properties", Map.of("$ref", Map.of("type", "string"))));
    }

    @Test
    void referenceToTheWholeDocumentAndNullElementsAreAccepted() {
        UtcpManual manual = convert("""
                openapi: 3.0.3
                info: {title: Self, version: '1'}
                paths:
                  /a:
                    get:
                      operationId: a
                      tags: [one, null]
                      x-self: {$ref: '#'}
                """);

        assertThat(tool(manual, "a").tags()).containsExactly("one");
    }

    @Test
    void unresolvableReferenceIsRejected() {
        assertThatThrownBy(() -> convert("""
                openapi: 3.0.3
                paths:
                  /a:
                    get:
                      operationId: a
                      parameters: [{$ref: '#/components/parameters/Missing'}]
                """)).isInstanceOf(UtcpSerializerValidationException.class).hasMessageContaining(
                "#/components/parameters/Missing");
    }

    @Test
    void referenceIntoAScalarIsRejected() {
        assertThatThrownBy(() -> convert("""
                openapi: 3.0.3
                info: {title: T, version: '1'}
                paths:
                  /a:
                    get:
                      operationId: a
                      parameters: [{$ref: '#/info/title/x'}]
                """)).isInstanceOf(UtcpSerializerValidationException.class).hasMessageContaining("#/info/title/x");
    }

    @Test
    void fragmentThatIsNotAPointerIsRejected() {
        assertThatThrownBy(() -> convert("""
                openapi: 3.0.3
                paths:
                  /a:
                    get:
                      operationId: a
                      parameters: [{$ref: '#anchor'}]
                """)).isInstanceOf(UtcpSerializerValidationException.class).hasMessageContaining("#anchor");
    }

    @Test
    void outOfRangeArrayIndexIsRejected() {
        assertThatThrownBy(() -> convert("""
                openapi: 3.0.3
                paths:
                  /a:
                    get:
                      operationId: a
                      tags: [x]
                      parameters: [{$ref: '#/paths/~1a/get/tags/3'}]
                """)).isInstanceOf(UtcpSerializerValidationException.class).hasMessageContaining("tags/3");
    }
}
