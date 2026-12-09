package io.nncdevel.utcp.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.exception.UtcpSecurityException;
import io.nncdevel.utcp.security.TrustBoundary.Transport;
import java.net.URI;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class RedirectRulesTest {

    private static final CredentialLocations API_KEYS = new CredentialLocations(Set.of("X-MyApp"), Set.of(
            "api_key"));

    @ParameterizedTest
    @ValueSource(ints = {301, 302, 303, 307, 308})
    void isRedirectStatusAcceptsTheStatusesWithALocationToFollow(int status) {
        assertThat(RedirectRules.isRedirectStatus(status)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(ints = {200, 300, 304, 305, 306, 309, 400})
    void isRedirectStatusRejectsOtherStatuses(int status) {
        assertThat(RedirectRules.isRedirectStatus(status)).isFalse();
    }

    @Test
    void resolveLocationResolvesARelativeLocationAndIgnoresSurroundingWhitespace() {
        URI target = RedirectRules.resolveLocation(URI.create("https://a.example/x/y"), " ../z?q=1 ", "test");

        assertThat(target).isEqualTo(URI.create("https://a.example/z?q=1"));
    }

    @Test
    void resolveLocationOfAnUnparsableLocationIsASecurityErrorWithoutTheLocation() {
        assertThatThrownBy(() -> RedirectRules.resolveLocation(URI.create("https://a.example/"), "https://b c/secret",
                "tool invocation")).isInstanceOf(UtcpSecurityException.class).hasMessageContaining("tool invocation")
                .hasMessageNotContaining("secret");
    }

    @ParameterizedTest
    @CsvSource({"https://a.example/,https://b.example/x", "http://127.0.0.1/,http://localhost:81/",
            "http://127.0.0.1/,https://b.example/"})
    void requireAllowedTargetReturnsAnAllowedTarget(String current, String target) {
        assertThat(RedirectRules.requireAllowedTarget(URI.create(current), URI.create(target), Transport.HTTP, "t"))
                .isEqualTo(URI.create(target));
    }

    @Test
    void requireAllowedTargetRejectsATargetOutsideTheDestinationRule() {
        assertThatThrownBy(() -> RedirectRules.requireAllowedTarget(URI.create("https://a.example/"), URI.create(
                "http://b.example/"), Transport.HTTP, "tool invocation")).isInstanceOf(UtcpSecurityException.class)
                .hasMessageContaining("redirect target of tool invocation");
    }

    @Test
    void requireAllowedTargetRejectsARedirectFromARemoteOriginIntoLoopbackShowingOnlyOrigins() {
        assertThatThrownBy(() -> RedirectRules.requireAllowedTarget(URI.create("https://a.example/from-path"), URI
                .create("https://127.0.0.1:9200/secret-path"), Transport.HTTP, "t")).isInstanceOf(
                        UtcpSecurityException.class)
                .hasMessageContaining("https://a.example").hasMessageContaining(
                        "https://127.0.0.1:9200")
                .hasMessageNotContaining("path");
    }

    @Test
    void requireAllowedTargetAppliesTheWebSocketRuleForWebSocketTransport() {
        assertThatThrownBy(() -> RedirectRules.requireAllowedTarget(URI.create("wss://a.example/"), URI.create(
                "https://b.example/"), Transport.WEBSOCKET, "t")).isInstanceOf(UtcpSecurityException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Accept", "accept-language", "User-Agent", "Cache-Control", "PRAGMA"})
    void isKeptAcrossOriginsAcceptsTheAllowlistedHeaders(String name) {
        assertThat(RedirectRules.isKeptAcrossOrigins(name, CredentialLocations.NONE)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Authorization", "Proxy-Authorization", "Cookie", "X-MyApp", "X-Request-Id",
            "Content-Type"})
    void isKeptAcrossOriginsRejectsEveryOtherHeader(String name) {
        assertThat(RedirectRules.isKeptAcrossOrigins(name, CredentialLocations.NONE)).isFalse();
    }

    @Test
    void isKeptAcrossOriginsRejectsAnAllowlistedHeaderThatCarriesAnApiKey() {
        CredentialLocations keyInAccept = new CredentialLocations(Set.of("Accept"), Set.of());

        assertThat(RedirectRules.isKeptAcrossOrigins("ACCEPT", keyInAccept)).isFalse();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"https://b.example/t?api_key=1&x=2|https://b.example/t?x=2",
            "https://b.example/t?x=2&api_key=1&y=3|https://b.example/t?x=2&y=3",
            "https://b.example/t?api%5Fkey=1&x=%20|https://b.example/t?x=%20",
            "https://b.example/t?api_key=1|https://b.example/t",
            "https://b.example/t?api_key=1#frag|https://b.example/t#frag",
            "https://b.example?api_key=1|https://b.example",
            "https://b.example/t?api_key|https://b.example/t", "https://b.example/t?x=1|https://b.example/t?x=1",
            "https://b.example/t|https://b.example/t"})
    void withoutCredentialQueryRemovesOnlyTheNamedParameters(String uri, String expected) {
        assertThat(RedirectRules.withoutCredentialQuery(URI.create(uri), API_KEYS)).isEqualTo(URI.create(expected));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/t?api_key=1", "mailto:a@b.example?api_key=1"})
    void withoutCredentialQueryRejectsAUrlWithoutSchemeOrAuthority(String uri) {
        assertThatThrownBy(() -> RedirectRules.withoutCredentialQuery(URI.create(uri), API_KEYS))
                .isInstanceOf(IllegalArgumentException.class).hasMessageStartingWith("Not an absolute URL");
    }

    @Test
    void withoutCredentialQueryWithoutNamesReturnsTheSameUrl() {
        URI uri = URI.create("https://b.example/t?api_key=1");

        assertThat(RedirectRules.withoutCredentialQuery(uri, CredentialLocations.NONE)).isSameAs(uri);
    }

    @ParameterizedTest
    @CsvSource({"303,GET,true", "303,POST,true", "303,HEAD,false", "301,POST,true", "302,POST,true",
            "301,PUT,false", "302,GET,false", "307,POST,false", "308,POST,false"})
    void switchesToGetFollowsTheMethodRewriteRules(int status, String method, boolean expected) {
        assertThat(RedirectRules.switchesToGet(status, method)).isEqualTo(expected);
    }
}
