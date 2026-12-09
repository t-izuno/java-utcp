package io.nncdevel.utcp.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.data.auth.ApiKeyAuth;
import io.nncdevel.utcp.data.auth.BasicAuth;
import io.nncdevel.utcp.data.auth.OAuth2Auth;
import io.nncdevel.utcp.exception.UtcpSerializerValidationException;
import io.nncdevel.utcp.registry.UtcpRegistry;
import io.nncdevel.utcp.testsupport.TestCallTemplate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class CallTemplateSerializationTest {

    private final UtcpRegistry registry = TestCallTemplate.registry("test");

    @Nested
    class CallTemplates {

        @Test
        void fullTemplateRoundTripsThroughMap() {
            Map<String, Object> map = Map.of("name", "weather", "call_template_type", "test", "url",
                    "https://example.com", "allowed_communication_protocols", List.of("test", "http"), "auth", Map.of(
                            "auth_type", "basic", "username", "u", "password", "p"));

            CallTemplate template = registry.callTemplateFromMap(map);

            assertThat(template).isEqualTo(new TestCallTemplate("weather", "test", new BasicAuth("u", "p"), List.of(
                    "test", "http"), "https://example.com"));
            assertThat(registry.callTemplateToMap(template)).isEqualTo(map);
        }

        @Test
        void nullFieldsAreOmittedOnOutput() {
            Map<String, Object> map = registry.callTemplateToMap(TestCallTemplate.of("m", "test", null));

            assertThat(map).containsOnlyKeys("name", "call_template_type").containsEntry("call_template_type", "test");
        }

        @Test
        void missingNameBecomesUuidHex() {
            CallTemplate template = registry.callTemplateFromMap(Map.of("call_template_type", "test"));

            assertThat(template.name()).matches("[0-9a-f]{32}");
        }

        @Test
        void invalidNestedAuthReportsItsLocation() {
            Map<String, Object> map = Map.of("call_template_type", "test", "auth", Map.of("auth_type", "api_key",
                    "api_key", "k", "location", "body"));

            assertThatThrownBy(() -> registry.callTemplateFromMap(map)).isInstanceOf(
                    UtcpSerializerValidationException.class).hasMessage(
                            "auth.location must be one of header, query, cookie but was 'body'");
        }
    }

    @Nested
    class Auths {

        @Test
        void apiKeyDefaultsToHeaderXApiKey() {
            ApiKeyAuth auth = (ApiKeyAuth) registry.authFromMap(Map.of("auth_type", "api_key", "api_key",
                    "${API_KEY}"));

            assertThat(auth).isEqualTo(new ApiKeyAuth("${API_KEY}", "X-Api-Key", ApiKeyAuth.Location.HEADER));
        }

        @ParameterizedTest
        @EnumSource(ApiKeyAuth.Location.class)
        void apiKeyRoundTripsEveryLocation(ApiKeyAuth.Location location) {
            ApiKeyAuth auth = new ApiKeyAuth("k", "appid", location);

            Map<String, Object> map = registry.authToMap(auth);

            assertThat(map).containsEntry("auth_type", "api_key").containsEntry("location", location.value());
            assertThat(registry.authFromMap(map)).isEqualTo(auth);
        }

        @Test
        void apiKeyLocationIsCaseInsensitive() {
            assertThat(registry.authFromMap(Map.of("auth_type", "api_key", "api_key", "k", "location", "Query")))
                    .extracting(a -> ((ApiKeyAuth) a).location()).isEqualTo(ApiKeyAuth.Location.QUERY);
        }

        @Test
        void basicRoundTrips() {
            BasicAuth auth = new BasicAuth("user", "secret");

            assertThat(registry.authToMap(auth)).isEqualTo(Map.of("auth_type", "basic", "username", "user",
                    "password", "secret"));
            assertThat(registry.authFromMap(registry.authToMap(auth))).isEqualTo(auth);
        }

        @Test
        void basicRequiresPassword() {
            assertThatThrownBy(() -> registry.authFromMap(Map.of("auth_type", "basic", "username", "u")))
                    .hasMessage("password is required");
        }

        @Test
        void oauth2RoundTripsAndOmitsMissingScope() {
            OAuth2Auth withScope = new OAuth2Auth("https://auth/token", "id", "secret", "read");
            OAuth2Auth withoutScope = new OAuth2Auth("https://auth/token", "id", "secret", null);

            assertThat(registry.authFromMap(registry.authToMap(withScope))).isEqualTo(withScope);
            assertThat(registry.authToMap(withoutScope)).doesNotContainKey("scope");
            assertThat(registry.authFromMap(registry.authToMap(withoutScope))).isEqualTo(withoutScope);
        }

        @Test
        void toStringHidesSecrets() {
            assertThat(new ApiKeyAuth("secret-key", "X-Api-Key", ApiKeyAuth.Location.HEADER).toString())
                    .doesNotContain("secret-key").contains("header");
            assertThat(new BasicAuth("user", "pw-secret").toString()).doesNotContain("pw-secret").contains("user");
            assertThat(new OAuth2Auth("https://t", "id", "client-secret", null).toString()).doesNotContain(
                    "client-secret");
        }

        @Test
        void requiredComponentsAreChecked() {
            assertThatThrownBy(() -> new ApiKeyAuth(null, "v", ApiKeyAuth.Location.HEADER)).isInstanceOf(
                    NullPointerException.class);
            assertThatThrownBy(() -> new BasicAuth("u", null)).isInstanceOf(NullPointerException.class);
            assertThatThrownBy(() -> new OAuth2Auth("t", null, "s", null)).isInstanceOf(NullPointerException.class);
        }
    }
}
