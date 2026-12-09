package io.nncdevel.utcp.openapi;

import static io.nncdevel.utcp.openapi.Fixtures.REGISTRY;
import static io.nncdevel.utcp.openapi.Fixtures.convert;
import static io.nncdevel.utcp.openapi.Fixtures.template;
import static io.nncdevel.utcp.openapi.Fixtures.tool;
import static io.nncdevel.utcp.openapi.Fixtures.yaml;
import static org.assertj.core.api.Assertions.assertThat;

import io.nncdevel.utcp.data.UtcpManual;
import io.nncdevel.utcp.data.auth.ApiKeyAuth;
import io.nncdevel.utcp.data.auth.Auth;
import io.nncdevel.utcp.data.auth.BasicAuth;
import io.nncdevel.utcp.data.auth.OAuth2Auth;
import java.util.Map;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SecuritySchemeTest {

    private static Object auth(UtcpManual manual, String toolName) {
        return template(manual, toolName).get("auth");
    }

    private static UtcpManual convertWithAuthTools(String yamlText, Auth authTools) {
        return OpenApiConverter.builder(yaml(yamlText), REGISTRY).authTools(authTools).build().convert();
    }

    @Nested
    class Schemes {

        @ParameterizedTest
        @ValueSource(strings = {"header", "query", "cookie"})
        void apiKeyBecomesApiKeyAuthWithAVariable(String location) {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    components:
                      securitySchemes:
                        key: {type: apiKey, in: %s, name: appid}
                    security: [{key: []}]
                    paths: {/weather: {get: {operationId: weather}}}
                    """.formatted(location));

            assertThat(auth(manual, "weather")).isEqualTo(Map.of("auth_type", "api_key", "api_key", "${API_KEY}",
                    "var_name", "appid", "location", location));
        }

        @Test
        void httpBasicBecomesBasicAuthWithVariables() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    components:
                      securitySchemes:
                        basicAuth: {type: http, scheme: Basic}
                    security: [{basicAuth: []}]
                    paths: {/me: {get: {operationId: me}}}
                    """);

            assertThat(auth(manual, "me")).isEqualTo(Map.of("auth_type", "basic", "username", "${USERNAME}",
                    "password", "${PASSWORD}"));
        }

        @Test
        void swagger2BasicBecomesBasicAuth() {
            UtcpManual manual = convert("""
                    swagger: '2.0'
                    host: api.example.com
                    securityDefinitions:
                      basicAuth: {type: basic}
                    security: [{basicAuth: []}]
                    paths: {/me: {get: {operationId: me}}}
                    """);

            assertThat(auth(manual, "me")).isEqualTo(Map.of("auth_type", "basic", "username", "${USERNAME}",
                    "password", "${PASSWORD}"));
        }

        @Test
        void httpBearerBecomesAnAuthorizationHeader() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    components:
                      securitySchemes:
                        bearerAuth: {type: http, scheme: bearer, bearerFormat: JWT}
                    security: [{bearerAuth: []}]
                    paths: {/me: {get: {operationId: me}}}
                    """);

            assertThat(auth(manual, "me")).isEqualTo(Map.of("auth_type", "api_key", "api_key", "Bearer ${API_KEY}",
                    "var_name", "Authorization", "location", "header"));
        }

        @Test
        void oauth2ClientCredentialsBecomesOAuth2WithTheRequiredScopes() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    servers: [{url: 'https://api.example.com/v1'}]
                    components:
                      securitySchemes:
                        oauth:
                          type: oauth2
                          flows:
                            authorizationCode:
                              authorizationUrl: 'https://auth.example.com/authorize'
                              tokenUrl: 'https://auth.example.com/code-token'
                              scopes: {}
                            clientCredentials:
                              tokenUrl: 'https://auth.example.com/token'
                              scopes: {read: Read, write: Write, admin: Admin}
                    paths:
                      /items:
                        get: {operationId: listItems, security: [{oauth: [read, write]}]}
                        delete: {operationId: purge, security: [{oauth: []}]}
                    """);

            assertThat(auth(manual, "listItems")).isEqualTo(Map.of("auth_type", "oauth2", "token_url",
                    "https://auth.example.com/token", "client_id", "${CLIENT_ID}", "client_secret", "${CLIENT_SECRET}",
                    "scope", "read write"));
            assertThat(auth(manual, "purge")).isEqualTo(Map.of("auth_type", "oauth2", "token_url",
                    "https://auth.example.com/token", "client_id", "${CLIENT_ID}", "client_secret",
                    "${CLIENT_SECRET}"));
        }

        @Test
        void relativeTokenUrlIsResolvedAgainstTheServerUrl() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    servers: [{url: /api/v1}]
                    components:
                      securitySchemes:
                        oauth:
                          type: oauth2
                          flows: {clientCredentials: {tokenUrl: /oauth/token, scopes: {}}}
                    security: [{oauth: []}]
                    paths: {/items: {get: {operationId: listItems}}}
                    """, "https://example.com/openapi.json");

            assertThat(tool(manual, "listItems").toolCallTemplate().auth()).isEqualTo(new OAuth2Auth(
                    "https://example.com/oauth/token", "${CLIENT_ID}", "${CLIENT_SECRET}", null));
        }

        @Test
        void swagger2ApplicationFlowBecomesOAuth2() {
            UtcpManual manual = convert("""
                    swagger: '2.0'
                    host: api.example.com
                    securityDefinitions:
                      oauth: {type: oauth2, flow: application, tokenUrl: 'https://auth.example.com/token', scopes: {}}
                    security: [{oauth: [read]}]
                    paths: {/items: {get: {operationId: listItems}}}
                    """);

            assertThat(tool(manual, "listItems").toolCallTemplate().auth()).isEqualTo(new OAuth2Auth(
                    "https://auth.example.com/token", "${CLIENT_ID}", "${CLIENT_SECRET}", "read"));
        }

        @Test
        void referencedSecuritySchemeIsResolved() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    components:
                      securitySchemes:
                        key: {$ref: '#/x-shared/apiKey'}
                    x-shared:
                      apiKey: {type: apiKey, in: header, name: X-Key}
                    security: [{key: []}]
                    paths: {/a: {get: {operationId: a}}}
                    """);

            assertThat(tool(manual, "a").toolCallTemplate().auth()).isEqualTo(new ApiKeyAuth("${API_KEY}", "X-Key",
                    ApiKeyAuth.Location.HEADER));
        }

        @Test
        void schemesThatNeedUserInteractionOrAreUnknownProduceNoAuth() {
            UtcpManual manual = convert(
                    """
                            openapi: 3.0.3
                            components:
                              securitySchemes:
                                code:
                                  type: oauth2
                                  flows: {authorizationCode: {authorizationUrl: 'https://a/x', tokenUrl: 'https://a/t', scopes: {}}}
                                legacy: {type: oauth2, flow: accessCode, tokenUrl: 'https://a/t', scopes: {}}
                                digest: {type: http, scheme: digest}
                                oidc: {type: openIdConnect, openIdConnectUrl: 'https://a/.well-known/openid-configuration'}
                                mutual: {type: mutualTLS}
                                odd: {type: apiKey, in: body, name: k}
                                untyped: {name: k}
                            paths:
                              /a: {get: {operationId: a, security: [{code: []}]}}
                              /b: {get: {operationId: b, security: [{legacy: []}]}}
                              /c: {get: {operationId: c, security: [{digest: []}]}}
                              /d: {get: {operationId: d, security: [{oidc: []}]}}
                              /e: {get: {operationId: e, security: [{mutual: []}]}}
                              /f: {get: {operationId: f, security: [{odd: []}]}}
                              /g: {get: {operationId: g, security: [{untyped: []}]}}
                            """);

            assertThat(manual.tools()).allSatisfy(t -> assertThat(t.toolCallTemplate().auth()).isNull());
        }

        @Test
        void apiKeyWithoutLocationAndNameUsesTheDefaults() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    components:
                      securitySchemes:
                        key: {type: apiKey}
                    security: [{key: []}]
                    paths: {/a: {get: {operationId: a}}}
                    """);

            assertThat(tool(manual, "a").toolCallTemplate().auth()).isEqualTo(new ApiKeyAuth("${API_KEY}",
                    ApiKeyAuth.DEFAULT_VAR_NAME, ApiKeyAuth.Location.HEADER));
        }
    }

    @Nested
    class Requirements {

        @Test
        void documentSecurityAppliesToOperationsWithoutTheirOwn() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    components:
                      securitySchemes:
                        key: {type: apiKey, in: query, name: appid}
                        basicAuth: {type: http, scheme: basic}
                    security: [{key: []}]
                    paths:
                      /a: {get: {operationId: inherits}}
                      /b: {get: {operationId: overrides, security: [{basicAuth: []}]}}
                      /c: {get: {operationId: removes, security: []}}
                    """);

            assertThat(tool(manual, "inherits").toolCallTemplate().auth()).isInstanceOf(ApiKeyAuth.class);
            assertThat(tool(manual, "overrides").toolCallTemplate().auth()).isInstanceOf(BasicAuth.class);
            assertThat(template(manual, "removes")).doesNotContainKey("auth");
        }

        @Test
        void operationWithoutAnySecurityHasNoAuth() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    components:
                      securitySchemes:
                        key: {type: apiKey, in: query, name: appid}
                    paths: {/a: {get: {operationId: a}}}
                    """);

            assertThat(template(manual, "a")).doesNotContainKey("auth");
        }

        @Test
        void firstAlternativeWithOneSupportedSchemeIsUsed() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    components:
                      securitySchemes:
                        key: {type: apiKey, in: header, name: X-Key}
                        tenant: {type: apiKey, in: header, name: X-Tenant}
                        digest: {type: http, scheme: digest}
                        basicAuth: {type: http, scheme: basic}
                    paths:
                      /a:
                        get:
                          operationId: a
                          security: [{key: [], tenant: []}, {}, {undefined: []}, {digest: []}, {basicAuth: []}]
                    """);

            assertThat(tool(manual, "a").toolCallTemplate().auth()).isInstanceOf(BasicAuth.class);
        }

        @Test
        void everyOperationUsesTheSameVariablesForAScheme() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    components:
                      securitySchemes:
                        key: {type: apiKey, in: query, name: appid}
                    security: [{key: []}]
                    paths:
                      /weather: {get: {operationId: weather}}
                      /forecast: {get: {operationId: forecast}}
                    """);

            assertThat(auth(manual, "weather")).isEqualTo(auth(manual, "forecast"));
        }

        @Test
        void schemesOfTheSameKindGetDistinctVariables() {
            UtcpManual manual = convert("""
                    openapi: 3.0.3
                    components:
                      securitySchemes:
                        read-key: {type: apiKey, in: header, name: X-Read}
                        write_token: {type: http, scheme: bearer}
                        basicAuth: {type: http, scheme: basic}
                    paths:
                      /a: {get: {operationId: read, security: [{read-key: []}]}}
                      /b: {post: {operationId: write, security: [{write_token: []}]}}
                      /c: {get: {operationId: login, security: [{basicAuth: []}]}}
                    """);

            assertThat(tool(manual, "read").toolCallTemplate().auth()).isEqualTo(new ApiKeyAuth(
                    "${API_KEY_READ_KEY}", "X-Read", ApiKeyAuth.Location.HEADER));
            assertThat(tool(manual, "write").toolCallTemplate().auth()).isEqualTo(new ApiKeyAuth(
                    "Bearer ${API_KEY_WRITE_TOKEN}", "Authorization", ApiKeyAuth.Location.HEADER));
            assertThat(tool(manual, "login").toolCallTemplate().auth()).isEqualTo(new BasicAuth("${USERNAME}",
                    "${PASSWORD}"));
        }
    }

    @Nested
    class AuthTools {

        private static final String HEADER_KEY_SPEC = """
                swagger: '2.0'
                host: api.example.com
                securityDefinitions:
                  key: {type: apiKey, in: header, name: Authorization}
                paths:
                  /protected: {get: {operationId: protectedOp, security: [{key: []}]}}
                  /public: {get: {operationId: publicOp}}
                """;

        @Test
        void matchingAuthToolsReplaceTheGeneratedVariables() {
            ApiKeyAuth supplied = new ApiKeyAuth("Bearer ${TOKEN}", "authorization", ApiKeyAuth.Location.HEADER);

            UtcpManual manual = convertWithAuthTools(HEADER_KEY_SPEC, supplied);

            assertThat(tool(manual, "protectedOp").toolCallTemplate().auth()).isEqualTo(supplied);
        }

        @Test
        void authToolsAreNotAddedToPublicOperations() {
            UtcpManual manual = convertWithAuthTools(HEADER_KEY_SPEC, new ApiKeyAuth("${TOKEN}", "Authorization",
                    ApiKeyAuth.Location.HEADER));

            assertThat(tool(manual, "publicOp").toolCallTemplate().auth()).isNull();
        }

        @Test
        void authToolsInAnotherLocationAreNotUsed() {
            UtcpManual manual = convertWithAuthTools(HEADER_KEY_SPEC, new ApiKeyAuth("${TOKEN}", "Authorization",
                    ApiKeyAuth.Location.QUERY));

            assertThat(tool(manual, "protectedOp").toolCallTemplate().auth()).isEqualTo(new ApiKeyAuth(
                    "${API_KEY}", "Authorization", ApiKeyAuth.Location.HEADER));
        }

        @Test
        void authToolsWithAnotherHeaderNameAreNotUsed() {
            UtcpManual manual = convertWithAuthTools(HEADER_KEY_SPEC, new ApiKeyAuth("${TOKEN}", "X-Api-Key",
                    ApiKeyAuth.Location.HEADER));

            assertThat(tool(manual, "protectedOp").toolCallTemplate().auth()).isEqualTo(new ApiKeyAuth(
                    "${API_KEY}", "Authorization", ApiKeyAuth.Location.HEADER));
        }

        @Test
        void queryKeyNamesAreCaseSensitive() {
            UtcpManual manual = convertWithAuthTools("""
                    openapi: 3.0.3
                    components: {securitySchemes: {key: {type: apiKey, in: query, name: appid}}}
                    security: [{key: []}]
                    paths: {/a: {get: {operationId: a}}}
                    """, new ApiKeyAuth("${KEY}", "AppId", ApiKeyAuth.Location.QUERY));

            assertThat(tool(manual, "a").toolCallTemplate().auth()).isEqualTo(new ApiKeyAuth("${API_KEY}", "appid",
                    ApiKeyAuth.Location.QUERY));
        }

        @Test
        void authToolsOfAnotherTypeAreNotUsed() {
            UtcpManual manual = convertWithAuthTools(HEADER_KEY_SPEC, new BasicAuth("${USER}", "${PASS}"));

            assertThat(tool(manual, "protectedOp").toolCallTemplate().auth()).isInstanceOf(ApiKeyAuth.class);
        }

        @Test
        void authToolsOfTheSameNonApiKeyTypeAreUsed() {
            BasicAuth supplied = new BasicAuth("${USER}", "${PASS}");

            UtcpManual manual = convertWithAuthTools("""
                    openapi: 3.0.3
                    components: {securitySchemes: {basicAuth: {type: http, scheme: basic}}}
                    security: [{basicAuth: []}]
                    paths: {/a: {get: {operationId: a}}}
                    """, supplied);

            assertThat(tool(manual, "a").toolCallTemplate().auth()).isEqualTo(supplied);
        }
    }

    @Nested
    class AuthToolsOnAnotherHost {

        @Test
        void authToolsAppliesToOperationServedByAnotherHostThanTheSpecificationUrl() {
            ApiKeyAuth supplied = new ApiKeyAuth("secret-key", "X-Key", ApiKeyAuth.Location.HEADER);

            UtcpManual manual = OpenApiConverter.builder(yaml("""
                    openapi: 3.0.3
                    servers: [{url: 'https://api.example.com/v1'}]
                    components: {securitySchemes: {key: {type: apiKey, in: header, name: X-Key}}}
                    security: [{key: []}]
                    paths: {/admin: {get: {operationId: admin}}}
                    """), REGISTRY).specUrl("https://specs.example.com/openapi.json").authTools(supplied).build()
                    .convert();

            assertThat(tool(manual, "admin").toolCallTemplate().auth()).isEqualTo(supplied);
        }
    }
}
