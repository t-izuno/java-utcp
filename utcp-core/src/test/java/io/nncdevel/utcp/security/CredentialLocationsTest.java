package io.nncdevel.utcp.security;

import static org.assertj.core.api.Assertions.assertThat;

import io.nncdevel.utcp.data.auth.ApiKeyAuth;
import io.nncdevel.utcp.data.auth.Auth;
import io.nncdevel.utcp.data.auth.BasicAuth;
import io.nncdevel.utcp.data.auth.OAuth2Auth;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class CredentialLocationsTest {

    @Test
    void ofAHeaderApiKeyReportsItsLowerCaseHeaderName() {
        CredentialLocations locations = CredentialLocations.of(new ApiKeyAuth("k", "X-MyApp",
                ApiKeyAuth.Location.HEADER));

        assertThat(locations).isEqualTo(new CredentialLocations(Set.of("x-myapp"), Set.of()));
    }

    @Test
    void ofAQueryApiKeyReportsItsParameterName() {
        CredentialLocations locations = CredentialLocations.of(new ApiKeyAuth("k", "appid",
                ApiKeyAuth.Location.QUERY));

        assertThat(locations).isEqualTo(new CredentialLocations(Set.of(), Set.of("appid")));
    }

    @ParameterizedTest
    @MethodSource("authenticationsWithoutExtraLocations")
    void ofAuthenticationInHeadersThatAreAlwaysRemovedReportsNone(@Nullable Auth auth) {
        assertThat(CredentialLocations.of(auth)).isEqualTo(CredentialLocations.NONE);
    }

    static Stream<@Nullable Auth> authenticationsWithoutExtraLocations() {
        return Stream.of(new ApiKeyAuth("k", "sid", ApiKeyAuth.Location.COOKIE), new BasicAuth("u", "p"),
                new OAuth2Auth("https://a/t", "c", "s", null), null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"X-MYAPP", "x-myapp", "X-MyApp"})
    void isCredentialHeaderIgnoresCase(String name) {
        assertThat(new CredentialLocations(Set.of("X-MyApp"), Set.of()).isCredentialHeader(name)).isTrue();
    }

    @Test
    void isCredentialHeaderOfAnotherHeaderIsFalse() {
        assertThat(new CredentialLocations(Set.of("X-MyApp"), Set.of()).isCredentialHeader("Accept")).isFalse();
    }

    @Test
    void constructorCopiesTheSetsSoLaterChangesDoNotLeakIn() {
        Set<String> headers = new HashSet<>(Set.of("A"));
        CredentialLocations locations = new CredentialLocations(headers, Set.of());

        headers.add("B");

        assertThat(locations.headerNames()).containsExactly("a");
    }
}
