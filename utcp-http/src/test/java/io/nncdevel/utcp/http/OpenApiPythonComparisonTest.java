package io.nncdevel.utcp.http;

import static io.nncdevel.utcp.http.TestResources.jsonObject;
import static io.nncdevel.utcp.http.TestResources.object;
import static io.nncdevel.utcp.http.TestResources.objects;
import static io.nncdevel.utcp.http.TestResources.withComparableNumbers;
import static org.assertj.core.api.Assertions.assertThat;

import io.nncdevel.utcp.openapi.OpenApiConverter;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Compares the OpenAPI conversion with the results of the Python SDK (utcp-http 1.1.15) for the documents in
 * {@code openapi-python-sdk/}. The comparison runs here rather than in utcp-openapi because the written call templates
 * depend on the defaults of the real {@code http} call template serializer, and utcp-openapi cannot depend on this
 * module. The generation of the Python results is recorded in {@code openapi-python-sdk/README.md}.
 */
class OpenApiPythonComparisonTest {

    private static final UtcpRegistry REGISTRY = TestSupport.registry();
    private static final String OPENAPI_3 = "openapi3_store.json";
    private static final String SWAGGER_2 = "swagger2_store.json";

    /** Fields that carry the authentication variables, whose names differ by design (asserted separately). */
    private static final Set<String> AUTH_VARIABLE_FIELDS = Set.of("api_key", "username", "password", "client_id",
            "client_secret");

    private static Map<String, Object> javaManual(String document) {
        Map<String, Object> openApi = jsonObject(REGISTRY.jsonCodec(), "openapi-python-sdk/" + document);
        return REGISTRY.manualToMap(OpenApiConverter.builder(openApi, REGISTRY).build().convert());
    }

    private static Map<String, Object> pythonManual(String document) {
        return jsonObject(REGISTRY.jsonCodec(), "openapi-python-sdk/expected/" + document);
    }

    private static Map<String, Object> tool(Map<String, Object> manual, String name) {
        return objects(manual.get("tools")).stream().filter(t -> name.equals(t.get("name"))).findFirst().orElseThrow();
    }

    private static Map<String, Object> javaTool(String document, String name) {
        return tool(javaManual(document), name);
    }

    private static Map<String, Object> pythonTool(String document, String name) {
        return tool(pythonManual(document), name);
    }

    private static List<Object> toolNames(Map<String, Object> manual) {
        return objects(manual.get("tools")).stream().map(t -> t.get("name")).toList();
    }

    private static Map<String, Object> template(Map<String, Object> tool) {
        return object(tool.get("tool_call_template"));
    }

    private static Map<String, Object> auth(Map<String, Object> tool) {
        return object(template(tool).get("auth"));
    }

    private static Map<String, Object> property(Map<String, Object> schema, String name) {
        return object(object(schema.get("properties")).get(name));
    }

    /** The authentication without the variable names and the OAuth2 scope, which differ by design. */
    private static Map<String, Object> authWithoutDesignedDifferences(Map<String, Object> tool) {
        Map<String, Object> copy = new LinkedHashMap<>(auth(tool));
        copy.keySet().removeAll(AUTH_VARIABLE_FIELDS);
        copy.remove("scope");
        return copy;
    }

    /** The request mapping fields of the call template, without the URL and the authentication. */
    private static Map<String, Object> requestMapping(Map<String, Object> tool) {
        Map<String, Object> copy = new LinkedHashMap<>(template(tool));
        copy.keySet().retainAll(Set.of("call_template_type", "name", "http_method", "content_type", "body_field",
                "header_fields"));
        return copy;
    }

    /**
     * The input schema of the Python SDK in the shape Java writes. The Python SDK omits the top-level
     * {@code "type": "object"}, writes {@code "description": ""} for parameters without a description and
     * {@code "description": "Request body"} for the body, and keeps cookie parameters; each difference has a test of
     * its own.
     */
    private static @Nullable Object pythonInputsInJavaShape(Map<String, Object> pythonTool) {
        Map<String, Object> inputs = new LinkedHashMap<>();
        inputs.put("type", "object");
        inputs.putAll(object(pythonTool.get("inputs")));
        Map<String, Object> properties = new LinkedHashMap<>();
        object(inputs.get("properties")).forEach((name, schema) -> {
            Map<String, Object> copy = new LinkedHashMap<>(object(schema));
            copy.remove("description", "");
            copy.remove("description", "Request body");
            properties.put(name, copy);
        });
        properties.remove("session");
        inputs.put("properties", properties);
        return withComparableNumbers(inputs);
    }

    static Stream<Arguments> toolsConvertedByBoth() {
        return Stream.of(Arguments.of(OPENAPI_3, "getPet"), Arguments.of(OPENAPI_3, "deletePet"), Arguments.of(
                OPENAPI_3, "createPet"), Arguments.of(OPENAPI_3, "listPets"),
                Arguments.of(OPENAPI_3,
                        "replaceOwnerPets"),
                Arguments.of(SWAGGER_2, "getOrder"), Arguments.of(SWAGGER_2,
                        "createOrder"),
                Arguments.of(SWAGGER_2, "reindex"));
    }

    static Stream<Arguments> openApi3ToolsConvertedByBoth() {
        return toolsConvertedByBoth().filter(a -> OPENAPI_3.equals(a.get()[0]));
    }

    /** Tools whose schemas contain no array of {@code $ref} items (see the test on nested references). */
    static Stream<Arguments> toolsWithoutNestedReferences() {
        return toolsConvertedByBoth().filter(a -> !Set.of("listPets", "replaceOwnerPets").contains(a.get()[1]));
    }

    @Test
    void openApi3ToolsAreThoseOfThePythonSdkPlusTheOperationWithoutOperationId() {
        assertThat(toolNames(javaManual(OPENAPI_3))).containsExactly("getPet", "deletePet", "createPet", "listPets",
                "replaceOwnerPets", "get_health");
        assertThat(toolNames(pythonManual(OPENAPI_3))).containsExactly("getPet", "deletePet", "createPet", "listPets",
                "replaceOwnerPets");
    }

    @Test
    void swagger2ToolsMatchThePythonSdk() {
        assertThat(toolNames(javaManual(SWAGGER_2))).containsExactly("getOrder", "createOrder", "reindex");
        assertThat(toolNames(pythonManual(SWAGGER_2))).containsExactly("getOrder", "createOrder", "reindex");
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("toolsConvertedByBoth")
    void descriptionAndTagsMatchThePythonSdk(String document, String name) {
        Map<String, Object> java = javaTool(document, name);
        Map<String, Object> python = pythonTool(document, name);

        assertThat(java.get("description")).isEqualTo(python.get("description"));
        assertThat(java.get("tags")).isEqualTo(python.get("tags"));
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("toolsConvertedByBoth")
    void requestMappingMatchesThePythonSdk(String document, String name) {
        assertThat(requestMapping(javaTool(document, name))).isEqualTo(requestMapping(pythonTool(document, name)));
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("openApi3ToolsConvertedByBoth")
    void openApi3UrlMatchesThePythonSdk(String document, String name) {
        assertThat(template(javaTool(document, name)).get("url")).isEqualTo(template(pythonTool(document, name)).get(
                "url"));
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("toolsConvertedByBoth")
    void authTypeAndPlacementMatchThePythonSdk(String document, String name) {
        assertThat(authWithoutDesignedDifferences(javaTool(document, name))).isEqualTo(authWithoutDesignedDifferences(
                pythonTool(document, name)));
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("toolsWithoutNestedReferences")
    void outputSchemaMatchesThePythonSdk(String document, String name) {
        assertThat(withComparableNumbers(javaTool(document, name).get("outputs"))).isEqualTo(withComparableNumbers(
                pythonTool(document, name).get("outputs")));
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("toolsWithoutNestedReferences")
    void inputSchemaMatchesThePythonSdkOutsideTheListedDifferences(String document, String name) {
        assertThat(withComparableNumbers(javaTool(document, name).get("inputs"))).isEqualTo(pythonInputsInJavaShape(
                pythonTool(document, name)));
    }

    @Test
    void inputSchemaDeclaresTheObjectTypeAndAddsNoDescriptionsUnlikeThePythonSdk() {
        Map<String, Object> java = object(javaTool(OPENAPI_3, "getPet").get("inputs"));
        Map<String, Object> python = object(pythonTool(OPENAPI_3, "getPet").get("inputs"));

        assertThat(java).containsEntry("type", "object");
        assertThat(property(java, "fields")).doesNotContainKey("description");
        assertThat(python).doesNotContainKey("type");
        assertThat(property(python, "fields")).containsEntry("description", "");
        assertThat(property(object(javaTool(OPENAPI_3, "createPet").get("inputs")), "body")).doesNotContainKey(
                "description");
        assertThat(property(object(pythonTool(OPENAPI_3, "createPet").get("inputs")), "body")).containsEntry(
                "description", "Request body");
    }

    @Test
    void cookieParameterIsNotAToolInputWhereasThePythonSdkAddsIt() {
        // docs/design.md: cookie parameters are left out because the http call template cannot send them as cookies.
        assertThat(object(javaTool(OPENAPI_3, "getPet").get("inputs")).get("properties")).asInstanceOf(
                InstanceOfAssertFactories.MAP).doesNotContainKey("session");
        assertThat(object(pythonTool(OPENAPI_3, "getPet").get("inputs")).get("properties")).asInstanceOf(
                InstanceOfAssertFactories.MAP).containsKey("session");
    }

    @Test
    void authVariablesAreNamedPerSchemeKindWhereasThePythonSdkNumbersThem() {
        // docs/design.md: variable names are fixed per kind; the scheme name is appended only when several schemes of
        // the same kind exist (three apiKey schemes in the OpenAPI 3 document, one in the Swagger 2 document).
        assertThat(auth(javaTool(OPENAPI_3, "getPet"))).containsEntry("api_key", "${API_KEY_HEADER}");
        assertThat(auth(pythonTool(OPENAPI_3, "getPet"))).containsEntry("api_key", "${API_KEY_0}");
        assertThat(auth(javaTool(OPENAPI_3, "deletePet"))).containsEntry("username", "${USERNAME}").containsEntry(
                "password", "${PASSWORD}");
        assertThat(auth(pythonTool(OPENAPI_3, "deletePet"))).containsEntry("username", "${USERNAME_1}").containsEntry(
                "password", "${PASSWORD_1}");
        assertThat(auth(javaTool(SWAGGER_2, "getOrder"))).containsEntry("api_key", "${API_KEY}");
        assertThat(auth(pythonTool(SWAGGER_2, "getOrder"))).containsEntry("api_key", "${API_KEY_0}");
    }

    @Test
    void oauth2ScopeHoldsOnlyTheScopesTheOperationRequiresWhereasThePythonSdkRequestsAll() {
        // docs/design.md: the OAuth2 scope is the one the operation's security requirement asks for.
        assertThat(auth(javaTool(OPENAPI_3, "createPet"))).containsEntry("scope", "pets:write");
        assertThat(auth(pythonTool(OPENAPI_3, "createPet"))).containsEntry("scope", "pets:read pets:write");
        assertThat(auth(javaTool(SWAGGER_2, "createOrder"))).containsEntry("scope", "orders:write");
        assertThat(auth(pythonTool(SWAGGER_2, "createOrder"))).containsEntry("scope", "orders:read orders:write");
    }

    @Test
    void manualVersionIsTheDocumentVersionWhereasThePythonSdkWritesTheDefault() {
        assertThat(javaManual(OPENAPI_3)).containsEntry("manual_version", "2.1.0");
        assertThat(pythonManual(OPENAPI_3)).containsEntry("manual_version", "1.0.0");
        assertThat(javaManual(SWAGGER_2)).containsEntry("manual_version", "1.4");
        assertThat(pythonManual(SWAGGER_2)).containsEntry("manual_version", "1.0.0");
    }

    @Test
    void swagger2UrlIsBuiltFromSchemeHostAndBasePathWhereasThePythonSdkWritesARelativeUrl() {
        assertThat(template(javaTool(SWAGGER_2, "getOrder"))).containsEntry("url",
                "https://orders.example.com/api/orders/{orderId}");
        assertThat(template(pythonTool(SWAGGER_2, "getOrder"))).containsEntry("url", "/orders/{orderId}");
    }

    @Test
    void referencesInArrayItemsAreResolvedWhereasThePythonSdkKeepsThem() {
        Map<String, Object> pet = Map.of("type", "object", "required", List.of("id", "name"), "properties", Map.of(
                "id", Map.of("type", "integer", "format", "int64"), "name", Map.of("type", "string"), "tag", Map.of(
                        "type", "string")));

        assertThat(object(javaTool(OPENAPI_3, "listPets").get("outputs"))).containsEntry("items", pet);
        assertThat(object(pythonTool(OPENAPI_3, "listPets").get("outputs"))).containsEntry("items", Map.of("$ref",
                "#/components/schemas/Pet"));
        assertThat(property(object(pythonTool(OPENAPI_3, "replaceOwnerPets").get("inputs")), "body")).containsEntry(
                "items", Map.of("$ref", "#/components/schemas/NewPet"));
        assertThat(property(object(javaTool(OPENAPI_3, "replaceOwnerPets").get("inputs")), "body").get("items"))
                .isEqualTo(Map.of("type", "object", "required", List.of("name"), "properties", Map.of("name", Map.of(
                        "type", "string"), "tag", Map.of("type", "string"))));
    }
}
