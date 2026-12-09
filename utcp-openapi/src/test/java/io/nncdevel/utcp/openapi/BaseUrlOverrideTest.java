package io.nncdevel.utcp.openapi;

import static io.nncdevel.utcp.openapi.Fixtures.REGISTRY;
import static io.nncdevel.utcp.openapi.Fixtures.template;
import static io.nncdevel.utcp.openapi.Fixtures.tool;
import static io.nncdevel.utcp.openapi.Fixtures.yaml;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.data.UtcpManual;
import io.nncdevel.utcp.data.auth.OAuth2Auth;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class BaseUrlOverrideTest {

    private static UtcpManual convert(String document, @Nullable String baseUrl) {
        return OpenApiConverter.builder(yaml(document), REGISTRY).baseUrl(baseUrl).build().convert();
    }

    private static String url(UtcpManual manual, String toolName) {
        return template(manual, toolName).get("url").toString();
    }

    @Test
    void replacesAbsoluteServersAtEveryLevel() {
        UtcpManual manual = convert("""
                openapi: 3.0.3
                servers: [{url: 'https://doc.example.com'}]
                paths:
                  /pets:
                    servers: [{url: 'https://path.example.com'}]
                    get: {operationId: listPets, servers: [{url: 'https://op.example.com'}]}
                    post: {operationId: addPet}
                  /owners:
                    get: {operationId: listOwners}
                """, "https://override.example.com/v2");

        assertThat(url(manual, "listPets")).isEqualTo("https://override.example.com/v2/pets");
        assertThat(url(manual, "addPet")).isEqualTo("https://override.example.com/v2/pets");
        assertThat(url(manual, "listOwners")).isEqualTo("https://override.example.com/v2/owners");
    }

    @Test
    void replacesTheHostAndBasePathOfOpenApi2() {
        UtcpManual manual = convert("""
                swagger: '2.0'
                host: api.example.com
                basePath: /v1
                schemes: [https]
                paths: {/pets: {get: {operationId: listPets}}}
                """, "http://127.0.0.1:8080");

        assertThat(url(manual, "listPets")).isEqualTo("http://127.0.0.1:8080/pets");
    }

    @Test
    void removesTrailingSlashes() {
        UtcpManual manual = convert("""
                openapi: 3.0.3
                paths: {/pets: {get: {operationId: listPets}}}
                """, "https://override.example.com/api//");

        assertThat(url(manual, "listPets")).isEqualTo("https://override.example.com/api/pets");
    }

    @Test
    void doesNotEvaluateTheReplacedServers() {
        UtcpManual manual = convert("""
                openapi: 3.0.3
                servers: [{url: 'not a url'}]
                paths: {/pets: {get: {operationId: listPets}}}
                """, "https://override.example.com");

        assertThat(url(manual, "listPets")).isEqualTo("https://override.example.com/pets");
    }

    @Test
    void resolvesRelativeTokenUrlsAgainstTheOverride() {
        UtcpManual manual = convert("""
                openapi: 3.0.3
                servers: [{url: 'https://doc.example.com'}]
                components:
                  securitySchemes:
                    oauth:
                      type: oauth2
                      flows: {clientCredentials: {tokenUrl: /oauth/token, scopes: {}}}
                security: [{oauth: []}]
                paths: {/items: {get: {operationId: listItems}}}
                """, "https://override.example.com/api");

        assertThat(tool(manual, "listItems").toolCallTemplate().auth()).isEqualTo(new OAuth2Auth(
                "https://override.example.com/oauth/token", "${CLIENT_ID}", "${CLIENT_SECRET}", null));
    }

    @Test
    void nullKeepsTheDocumentServers() {
        UtcpManual manual = convert("""
                openapi: 3.0.3
                servers: [{url: 'https://doc.example.com'}]
                paths: {/pets: {get: {operationId: listPets}}}
                """, null);

        assertThat(url(manual, "listPets")).isEqualTo("https://doc.example.com/pets");
    }

    @Test
    void rejectsUrlsThatAreNotAbsolute() {
        OpenApiConverter.Builder builder = OpenApiConverter.builder(yaml("openapi: 3.0.3"), REGISTRY);

        assertThatThrownBy(() -> builder.baseUrl("/api")).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("/api");
        assertThatThrownBy(() -> builder.baseUrl("mailto:someone@example.com")).isInstanceOf(
                IllegalArgumentException.class);
        assertThatThrownBy(() -> builder.baseUrl("not a url")).isInstanceOf(IllegalArgumentException.class);
    }
}
