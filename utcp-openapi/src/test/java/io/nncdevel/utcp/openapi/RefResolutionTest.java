package io.nncdevel.utcp.openapi;

import static io.nncdevel.utcp.openapi.Fixtures.convert;
import static io.nncdevel.utcp.openapi.Fixtures.tool;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.data.UtcpManual;
import io.nncdevel.utcp.exception.UtcpSerializerValidationException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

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
    void nullValuesOfObjectsAreDropped() {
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
                            application/json:
                              schema: {type: string, default: null}
                """);

        assertThat(tool(manual, "a").outputs().toMap()).isEqualTo(Map.of("type", "string"));
    }

    @Test
    void siblingKeywordsOfAReferenceToAnArrayAreIgnored() {
        UtcpManual manual = convert("""
                openapi: 3.1.0
                x-tags: [one, two]
                paths:
                  /a:
                    get:
                      operationId: a
                      tags: {$ref: '#/x-tags', description: ignored}
                """);

        assertThat(tool(manual, "a").tags()).containsExactly("one", "two");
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

    @ParameterizedTest
    @ValueSource(strings = {"", "00", "01", "-0", "+0", " 0", "0x0", "\u0660", "1234567890", "99999999999"})
    void tokenThatIsNotAnArrayIndexIsRejectedForAnArray(String token) {
        assertThatThrownBy(() -> convert("""
                openapi: 3.0.3
                paths:
                  /a:
                    get:
                      operationId: a
                      tags: [x]
                      parameters: [{$ref: '#/paths/~1a/get/tags/%s'}]
                """.formatted(token))).isInstanceOf(UtcpSerializerValidationException.class)
                .hasMessageContaining("tags/" + token);
    }

    @Test
    void emptyPointerTokenNamesTheEmptyKey() {
        UtcpManual manual = convert("""
                openapi: 3.0.3
                paths:
                  /a:
                    get:
                      operationId: a
                      responses:
                        '200': {description: ok, content: {application/json: {schema: {$ref: '#/x-defs/'}}}}
                x-defs:
                  '': {type: string}
                """);

        assertThat(tool(manual, "a").outputs().toMap()).isEqualTo(Map.of("type", "string"));
    }

    @Test
    void referencesThatFanOutBeyondTheExpansionLimitAreRejected() {
        assertThatThrownBy(() -> convert("""
                openapi: 3.0.3
                paths:
                  /a:
                    get:
                      operationId: a
                      responses:
                        '200': {description: ok, content: {application/json: {schema: {$ref: '#/x/S0'}}}}
                x:
                  S0: {type: object, properties: {a: {$ref: '#/x/S1'}, b: {$ref: '#/x/S1'}}}
                  S1: {type: object, properties: {a: {$ref: '#/x/S2'}, b: {$ref: '#/x/S2'}}}
                  S2: {type: object, properties: {a: {$ref: '#/x/S3'}, b: {$ref: '#/x/S3'}}}
                  S3: {type: object, properties: {a: {$ref: '#/x/S4'}, b: {$ref: '#/x/S4'}}}
                  S4: {type: object, properties: {a: {$ref: '#/x/S5'}, b: {$ref: '#/x/S5'}}}
                  S5: {type: object, properties: {a: {$ref: '#/x/S6'}, b: {$ref: '#/x/S6'}}}
                  S6: {type: object, properties: {a: {$ref: '#/x/S7'}, b: {$ref: '#/x/S7'}}}
                  S7: {type: object, properties: {a: {$ref: '#/x/S8'}, b: {$ref: '#/x/S8'}}}
                  S8: {type: object, properties: {a: {$ref: '#/x/S9'}, b: {$ref: '#/x/S9'}}}
                  S9: {type: object, properties: {a: {$ref: '#/x/S10'}, b: {$ref: '#/x/S10'}}}
                  S10: {type: object, properties: {a: {$ref: '#/x/S11'}, b: {$ref: '#/x/S11'}}}
                  S11: {type: object, properties: {a: {$ref: '#/x/S12'}, b: {$ref: '#/x/S12'}}}
                  S12: {type: object, properties: {a: {$ref: '#/x/S13'}, b: {$ref: '#/x/S13'}}}
                  S13: {type: object, properties: {a: {$ref: '#/x/S14'}, b: {$ref: '#/x/S14'}}}
                  S14: {type: object, properties: {a: {$ref: '#/x/S15'}, b: {$ref: '#/x/S15'}}}
                  S15: {type: object, properties: {a: {$ref: '#/x/S16'}, b: {$ref: '#/x/S16'}}}
                  S16: {type: object, properties: {a: {$ref: '#/x/S17'}, b: {$ref: '#/x/S17'}}}
                  S17: {type: object, properties: {a: {$ref: '#/x/S18'}, b: {$ref: '#/x/S18'}}}
                  S18: {type: object, properties: {a: {$ref: '#/x/S19'}, b: {$ref: '#/x/S19'}}}
                  S19: {type: object, properties: {a: {$ref: '#/x/S20'}, b: {$ref: '#/x/S20'}}}
                  S20: {type: string}
                """)).isInstanceOf(UtcpSerializerValidationException.class).hasMessageContaining(
                "expands to more than 1000000 nodes");
    }
    @Test
    void referenceChainAtTheDepthLimitIsInlined() {
        UtcpManual manual = OpenApiConverter.builder(documentWithReferenceChain(64, false), Fixtures.REGISTRY).build()
                .convert();

        assertThat(tool(manual, "op0").outputs().toMap().toString()).doesNotContain("$ref");
    }

    @Test
    void referenceChainOneBeyondTheDepthLimitIsRejected() {
        assertThatThrownBy(() -> OpenApiConverter.builder(documentWithReferenceChain(65, false), Fixtures.REGISTRY)
                .build()
                .convert())
                .isInstanceOf(UtcpSerializerValidationException.class)
                .hasMessage("The OpenAPI references nest more than 64 deep at '#/x/S64'");
    }

    @Test
    void referenceChainOneBeyondTheDepthLimitIsRejectedWhenItsTailsWereResolvedFirst() {
        assertThatThrownBy(() -> OpenApiConverter.builder(documentWithReferenceChain(65, true), Fixtures.REGISTRY)
                .build()
                .convert())
                .isInstanceOf(UtcpSerializerValidationException.class)
                .hasMessage("The OpenAPI references nest more than 64 deep at '#/x/S0'");
    }

    /**
     * Returns a document whose schemas {@code S0} to {@code S<length-1>} each refer to the next through the property
     * {@code next}; the last refers to {@code {type: string}}, so a response referring to {@code S0} starts a chain of
     * {@code length} references. Each schema {@code Si} is the response of operation {@code op<i>}.
     *
     * @param length the number of references in the chain
     * @param tailFirst whether the operations are listed from {@code op<length-1>} down to {@code op0}, so that every
     *     schema's target is already resolved when the schema is reached
     */
    private static Map<String, Object> documentWithReferenceChain(int length, boolean tailFirst) {
        Map<String, Object> schemas = new LinkedHashMap<>();
        Map<String, Object> paths = new LinkedHashMap<>();
        for (int i = 0; i < length; i++) {
            Object next = Map.of("$ref", "#/x/S" + (i + 1));
            schemas.put("S" + i, Map.of("type", "object", "properties", Map.of("next", i == length - 1
                    ? Map.of(
                            "type", "string")
                    : next)));
        }
        for (int n = 0; n < length; n++) {
            int i = tailFirst ? length - 1 - n : n;
            paths.put("/p" + i, Map.of("get", Map.of("operationId", "op" + i, "responses", Map.of("200", Map.of(
                    "description", "ok", "content", Map.of("application/json", Map.of("schema", Map.of("$ref",
                            "#/x/S" + i))))))));
        }
        return Map.of("openapi", "3.0.3", "paths", paths, "x", schemas);
    }
}
