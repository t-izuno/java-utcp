package io.nncdevel.utcp.openapi;

import static io.nncdevel.utcp.openapi.Fixtures.REGISTRY;
import static io.nncdevel.utcp.openapi.Fixtures.convert;
import static io.nncdevel.utcp.openapi.Fixtures.template;
import static io.nncdevel.utcp.openapi.Fixtures.yaml;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.exception.UtcpSerializerValidationException;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ServerUrlTest {

    @Nested
    class OpenApi3 {

        @Test
        void serverVariablesAreReplacedWithTheirDefaults() {
            String url = template(convert("""
                    openapi: 3.0.3
                    servers:
                      - url: 'https://{region}.api.example.com:{port}/{version}'
                        variables:
                          region: {default: eu, enum: [eu, us]}
                          port: {default: '8443'}
                          version: {default: v2}
                      - url: 'https://other.example.com'
                    paths: {/pets: {get: {operationId: listPets}}}
                    """), "listPets").get("url").toString();

            assertThat(url).isEqualTo("https://eu.api.example.com:8443/v2/pets");
        }

        @Test
        void variableWithoutDefaultStaysAPlaceholder() {
            String url = template(convert("""
                    openapi: 3.0.3
                    servers:
                      - url: 'https://{tenant}.example.com'
                        variables: {tenant: {description: no default}}
                    paths: {/pets: {get: {operationId: listPets}}}
                    """), "listPets").get("url").toString();

            assertThat(url).isEqualTo("https://{tenant}.example.com/pets");
        }

        @Test
        void relativeServerIsResolvedAgainstTheSpecificationUrl() {
            String url = template(convert("""
                    openapi: 3.0.3
                    servers: [{url: /api/v1}]
                    paths: {/pets: {get: {operationId: listPets}}}
                    """, "https://example.com/docs/openapi.yaml"), "listPets").get("url").toString();

            assertThat(url).isEqualTo("https://example.com/api/v1/pets");
        }

        @Test
        void relativeServerWithTemplateIsResolvedAgainstTheSpecificationUrl() {
            String url = template(convert("""
                    openapi: 3.0.3
                    servers: [{url: '{base}/v1'}]
                    paths: {/pets: {get: {operationId: listPets}}}
                    """, "https://example.com/docs/openapi.yaml"), "listPets").get("url").toString();

            assertThat(url).isEqualTo("https://example.com/docs/{base}/v1/pets");
        }

        @Test
        void withoutServersTheSpecificationOriginIsUsed() {
            String url = template(convert("""
                    openapi: 3.0.3
                    paths: {/pets: {get: {operationId: listPets}}}
                    """, "http://127.0.0.1:8080/specs/openapi.json"), "listPets").get("url").toString();

            assertThat(url).isEqualTo("http://127.0.0.1:8080/pets");
        }

        @Test
        void withoutServersAndSpecificationUrlTheUrlIsThePath() {
            String url = template(convert("""
                    openapi: 3.0.3
                    servers: []
                    paths: {/pets: {get: {operationId: listPets}}}
                    """), "listPets").get("url").toString();

            assertThat(url).isEqualTo("/pets");
        }

        @Test
        void operationServersOverridePathServersWhichOverrideDocumentServers() {
            var manual = convert("""
                    openapi: 3.0.3
                    servers: [{url: 'https://root.example.com'}]
                    paths:
                      /a:
                        servers: [{url: 'https://path.example.com'}]
                        get: {operationId: pathLevel}
                        post: {operationId: operationLevel, servers: [{url: 'https://op.example.com'}]}
                      /b:
                        get: {operationId: rootLevel}
                    """);

            assertThat(template(manual, "pathLevel")).containsEntry("url", "https://path.example.com/a");
            assertThat(template(manual, "operationLevel")).containsEntry("url", "https://op.example.com/a");
            assertThat(template(manual, "rootLevel")).containsEntry("url", "https://root.example.com/b");
        }

        @Test
        void serverWithoutUrlMeansTheRoot() {
            String url = template(convert("""
                    openapi: 3.0.3
                    servers: [{description: no url}]
                    paths: {/pets: {get: {operationId: listPets}}}
                    """, "https://example.com/openapi.json"), "listPets").get("url").toString();

            assertThat(url).isEqualTo("https://example.com/pets");
        }

        @ParameterizedTest
        @ValueSource(strings = {"https://api.example.com", "HTTPS://api.example.com", "a+b.c-d://api.example.com"})
        void serverWithASchemeIsKeptAsItIs(String server) {
            String url = template(convert("""
                    openapi: 3.0.3
                    servers: [{url: '%s'}]
                    paths: {/pets: {get: {operationId: listPets}}}
                    """.formatted(server), "https://example.com/docs/openapi.yaml"), "listPets").get("url").toString();

            assertThat(url).isEqualTo(server + "/pets");
        }

        @ParameterizedTest
        @ValueSource(strings = {"\\n", "\\r", "\\N", "\\L", "\\P", "\\u0085", "\\u2028", "\\u2029"})
        void absoluteServerUrlWithALineTerminatorIsRejected(String yamlEscape) {
            assertThatThrownBy(() -> convert("""
                    openapi: 3.0.3
                    servers: [{url: "https://api.example.com/a%sb"}]
                    paths: {/pets: {get: {operationId: listPets}}}
                    """.formatted(yamlEscape), "https://example.com/openapi.json"))
                    .isInstanceOf(UtcpSerializerValidationException.class);
        }

        @Test
        void relativeServerMadeOfSchemeCharactersOnlyIsResolvedAgainstTheSpecificationUrl() {
            String url = template(convert("""
                    openapi: 3.0.3
                    servers: [{url: api}]
                    paths: {/pets: {get: {operationId: listPets}}}
                    """, "https://example.com/docs/openapi.yaml"), "listPets").get("url").toString();

            assertThat(url).isEqualTo("https://example.com/docs/api/pets");
        }

        @Test
        void emptyUrlResolvesToTheBaseUrl() {
            assertThat(ServerUrlConverter.resolveAgainst("https://example.com/docs/", "")).isEqualTo(
                    "https://example.com/docs/");
        }

        @Test
        void urlStaysUnchangedAgainstARelativeBaseUrl() {
            assertThat(ServerUrlConverter.resolveAgainst("/v1", "token")).isEqualTo("token");
        }

        @Test
        void invalidServerUrlIsRejected() {
            assertThatThrownBy(() -> convert("""
                    openapi: 3.0.3
                    servers: [{url: 'not a url'}]
                    paths: {/pets: {get: {operationId: listPets}}}
                    """, "https://example.com/openapi.json")).isInstanceOf(UtcpSerializerValidationException.class)
                    .hasMessageContaining("not a url");
        }
    }

    @Nested
    class Swagger2 {

        @Test
        void hostBasePathAndHttpsSchemeFormTheBaseUrl() {
            String url = template(convert("""
                    swagger: '2.0'
                    host: api.example.com:8443
                    basePath: /v2/
                    schemes: [http, https]
                    paths: {/pets: {get: {operationId: listPets}}}
                    """), "listPets").get("url").toString();

            assertThat(url).isEqualTo("https://api.example.com:8443/v2/pets");
        }

        @Test
        void firstSchemeIsUsedWithoutHttps() {
            String url = template(convert("""
                    swagger: '2.0'
                    host: localhost:8080
                    schemes: [http]
                    paths: {/pets: {get: {operationId: listPets}}}
                    """), "listPets").get("url").toString();

            assertThat(url).isEqualTo("http://localhost:8080/pets");
        }

        @Test
        void missingSchemeAndHostComeFromTheSpecificationUrl() {
            String url = template(convert("""
                    swagger: '2.0'
                    basePath: /api
                    paths: {/pets: {get: {operationId: listPets}}}
                    """, "http://127.0.0.1:9000/swagger.json"), "listPets").get("url").toString();

            assertThat(url).isEqualTo("http://127.0.0.1:9000/api/pets");
        }

        @Test
        void missingSchemeDefaultsToHttpsWithoutSpecificationUrl() {
            String url = template(convert("""
                    swagger: '2.0'
                    host: api.example.com
                    paths: {/pets: {get: {operationId: listPets}}}
                    """), "listPets").get("url").toString();

            assertThat(url).isEqualTo("https://api.example.com/pets");
        }

        @Test
        void missingHostWithoutSpecificationUrlLeavesARelativeUrl() {
            String url = template(convert("""
                    swagger: '2.0'
                    basePath: /api
                    paths: {/pets: {get: {operationId: listPets}}}
                    """), "listPets").get("url").toString();

            assertThat(url).isEqualTo("/api/pets");
        }

        @Test
        void specificationUrlWithoutHostIsIgnoredForTheHost() {
            String url = template(convert("""
                    swagger: '2.0'
                    paths: {/pets: {get: {operationId: listPets}}}
                    """, "file:/tmp/swagger.json"), "listPets").get("url").toString();

            assertThat(url).isEqualTo("file:/pets");
        }
    }

    @Nested
    class SpecificationUrl {

        @Test
        void relativeSpecificationUrlIsRejected() {
            var builder = OpenApiConverter.builder(yaml("openapi: 3.0.3\n"), REGISTRY);

            assertThatThrownBy(() -> builder.specUrl("docs/openapi.json")).isInstanceOf(
                    IllegalArgumentException.class);
        }

        @Test
        void specificationUrlCanBeCleared() {
            String url = template(OpenApiConverter.builder(yaml("""
                    openapi: 3.0.3
                    paths: {/pets: {get: {operationId: listPets}}}
                    """), REGISTRY).specUrl("https://example.com/openapi.json").specUrl(null).build().convert(),
                    "listPets").get("url").toString();

            assertThat(url).isEqualTo("/pets");
        }
    }
}
