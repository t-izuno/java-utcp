package io.nncdevel.utcp.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.data.auth.ApiKeyAuth;
import io.nncdevel.utcp.data.auth.BasicAuth;
import io.nncdevel.utcp.data.auth.OAuth2Auth;
import io.nncdevel.utcp.exception.UtcpSecurityException;
import java.net.URI;
import java.util.Set;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class SmallHelpersTest {

    @Nested
    class Origins {

        @ParameterizedTest
        @CsvSource({"http://x/,http://x:80/", "http://x:80/,http://x/", "https://api.example.com/,"
                + "https://api.example.com:443/", "https://api.example.com:443/x,https://api.example.com/y",
                "HTTPS://Example.COM/,https://example.com/", "ws://x/,ws://x:80/", "wss://x/,wss://x:443/"})
        void sameOrigin(String a, String b) {
            assertThat(Origin.isSameOrigin(URI.create(a), URI.create(b))).isTrue();
        }

        @ParameterizedTest
        @CsvSource({"https://x/,https://x:8443/", "http://x/,https://x/", "https://x/,https://y/",
                "https://x:443/,http://x:80/", "https://x/,https://x:99999/", "https://x:65536/,https://x/",
                "https://x/,https://x:abc/", "https://x/,relative", "ftp://x/,ftp://x/", "https://x/,mailto:a@x"})
        void distinctOrMalformedOrigins(String a, String b) {
            assertThat(Origin.isSameOrigin(URI.create(a), URI.create(b))).isFalse();
        }

        @Test
        void originComponents() {
            assertThat(Origin.of(URI.create("HTTPS://Example.com/x"))).contains(new Origin("https", "example.com",
                    443));
            assertThat(Origin.of(URI.create("ftp://x:21/"))).contains(new Origin("ftp", "x", 21));
        }
    }

    @Nested
    class Headers {

        @Test
        void acceptsOrdinaryHeaders() {
            assertThatCode(() -> HeaderValidator.requireValid("X-Api-Key", "abc def\tghi")).doesNotThrowAnyException();
            assertThatCode(() -> HeaderValidator.requireValid("x!#$%&'*+-.^_`|~9", "")).doesNotThrowAnyException();
        }

        @ParameterizedTest
        @ValueSource(strings = {"X-Api-Key\r\nX-Injected: yes", "X-Foo\nX-Other: bar", "X-Foo\rX-Other: bar"})
        void rejectsCrLfInNames(String name) {
            assertThatThrownBy(() -> HeaderValidator.requireValid(name, "v"))
                    .isInstanceOf(UtcpSecurityException.class)
                    .hasMessageContaining("CR/LF");
        }

        @ParameterizedTest
        @ValueSource(strings = {"", "X Foo", "X:Foo", "X(Foo)", "Ä"})
        void rejectsNamesOutsideTheTokenSet(String name) {
            assertThatThrownBy(() -> HeaderValidator.requireValidName(name)).isInstanceOf(UtcpSecurityException.class);
        }

        @ParameterizedTest
        @ValueSource(strings = {"secret\r\nX-Injected: yes", "a\nb", "a\rb"})
        void rejectsCrLfInValues(String value) {
            assertThatThrownBy(() -> HeaderValidator.requireValid("X-Api-Key", value))
                    .isInstanceOf(UtcpSecurityException.class)
                    .hasMessageContaining("CR/LF")
                    .hasMessageContaining("X-Api-Key")
                    .hasMessageNotContaining("secret");
        }

        @Test
        void rejectsNulInValuesAndMasksControlCharactersOfTheName() {
            assertThatThrownBy(() -> HeaderValidator.requireValidValue("X\u0001\u007f", "a\0b"))
                    .isInstanceOf(UtcpSecurityException.class)
                    .hasMessageContaining("NUL")
                    .hasMessageContaining("X??");
        }
    }

    @Nested
    class Credentials {

        @Test
        void headerApiKey() {
            CredentialLocations locations = CredentialLocations.of(new ApiKeyAuth("k", "X-MyApp",
                    ApiKeyAuth.Location.HEADER));
            assertThat(locations.headerNames()).containsExactly("x-myapp");
            assertThat(locations.queryParameterNames()).isEmpty();
            assertThat(locations.isCredentialHeader("X-MYAPP")).isTrue();
            assertThat(locations.isCredentialHeader("Accept")).isFalse();
        }

        @Test
        void queryApiKey() {
            CredentialLocations locations = CredentialLocations.of(new ApiKeyAuth("k", "appid",
                    ApiKeyAuth.Location.QUERY));
            assertThat(locations.headerNames()).isEmpty();
            assertThat(locations.queryParameterNames()).containsExactly("appid");
        }

        @Test
        void authWithoutExtraLocations() {
            assertThat(CredentialLocations.of(new ApiKeyAuth("k", "sid", ApiKeyAuth.Location.COOKIE)))
                    .isEqualTo(CredentialLocations.NONE);
            assertThat(CredentialLocations.of(new BasicAuth("u", "p"))).isEqualTo(CredentialLocations.NONE);
            assertThat(CredentialLocations.of(new OAuth2Auth("https://a/t", "c", "s", null)))
                    .isEqualTo(CredentialLocations.NONE);
            assertThat(CredentialLocations.of(null)).isEqualTo(CredentialLocations.NONE);
        }

        @Test
        void setsAreCopied() {
            Set<String> headers = new java.util.HashSet<>(Set.of("A"));
            CredentialLocations locations = new CredentialLocations(headers, Set.of());
            headers.add("B");
            assertThat(locations.headerNames()).containsExactly("a");
        }
    }

    @Test
    void securityExceptionCarriesItsMessage() {
        assertThat(new UtcpSecurityException("refused")).hasMessage("refused");
    }
}
