package io.nncdevel.utcp.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.data.auth.ApiKeyAuth;
import io.nncdevel.utcp.exception.UtcpSecurityException;
import io.nncdevel.utcp.security.RecordingServer.Recorded;
import io.nncdevel.utcp.security.ScriptedHttpClient.Answer;
import io.nncdevel.utcp.spi.DefaultHttpClientFactory;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SecureHttpClientTest {

    private final HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();

    private final SecureHttpClient secureClient = new SecureHttpClient(client, 5);

    /** The origin that issues redirects. */
    private final RecordingServer first = new RecordingServer();

    /** A second loopback server: a different port is a different origin. */
    private final RecordingServer second = new RecordingServer();

    @AfterEach
    void stopServers() {
        first.close();
        second.close();
        client.close();
    }

    private static HttpRequest.Builder credentialed(URI uri) {
        return HttpRequest.newBuilder(uri)
                .header("Authorization", "Bearer secret-token")
                .header("Proxy-Authorization", "Basic cHJveHk=")
                .header("Cookie", "session=secret-cookie")
                .header("X-MyApp", "secret-key")
                .header("Accept", "application/json")
                .header("User-Agent", "utcp-test")
                .header("X-Request-Id", "r-1");
    }

    private static final CredentialLocations API_KEYS = new CredentialLocations(Set.of("X-MyApp"),
            Set.of("api_key"));

    private HttpResponse<String> send(HttpRequest request, CredentialLocations credentials) throws Exception {
        return secureClient.send(request, HttpResponse.BodyHandlers.ofString(), credentials, "tool invocation");
    }

    @Nested
    class CrossOrigin {

        @Test
        void stripsCredentialHeadersAndApiKeyQueryParameter() throws Exception {
            second.on("/target", RecordingServer.ok("done"));
            first.on("/start", RecordingServer.redirect(302,
                    second.url("/target?api_key=secret-key&page=2").toString()));

            HttpResponse<String> response = send(credentialed(first.url("/start?api_key=secret-key")).build(),
                    API_KEYS);

            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).isEqualTo("done");
            assertThat(response.uri().getPort()).isEqualTo(second.url("/").getPort());
            Recorded hop = second.requests().getFirst();
            assertThat(hop.uri().getRawQuery()).isEqualTo("page=2");
            assertThat(hop.headers()).doesNotContainKeys("Authorization", "Proxy-authorization", "Cookie",
                    "X-myapp", "X-request-id");
            assertThat(hop.headers().getFirst("Accept")).isEqualTo("application/json");
            assertThat(hop.headers().getFirst("User-Agent")).isEqualTo("utcp-test");
        }

        @ParameterizedTest
        @ValueSource(ints = {307, 308})
        void dropsBodyButKeepsMethodOn307And308(int status) throws Exception {
            second.on("/target", RecordingServer.ok("done"));
            first.on("/start", RecordingServer.redirect(status, second.url("/target").toString()));

            send(credentialed(first.url("/start")).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("{\"password\":\"secret\"}")).build(),
                    CredentialLocations.NONE);

            assertThat(first.requests().getFirst().body()).contains("secret");
            Recorded hop = second.requests().getFirst();
            assertThat(hop.method()).isEqualTo("POST");
            assertThat(hop.body()).isEmpty();
            assertThat(hop.headers()).doesNotContainKeys("Content-type", "Authorization");
        }

        @Test
        void credentialsStayStrippedWhenTheChainReturnsToTheFirstOrigin() throws Exception {
            first.on("/start", RecordingServer.redirect(307, second.url("/bounce").toString()));
            second.on("/bounce", RecordingServer.redirect(307, first.url("/final?api_key=echo").toString()));
            first.on("/final", RecordingServer.ok("done"));

            send(credentialed(first.url("/start")).POST(HttpRequest.BodyPublishers.ofString("secret-body")).build(),
                    API_KEYS);

            Recorded last = first.requests().get(1);
            assertThat(last.uri().getPath()).isEqualTo("/final");
            assertThat(last.uri().getRawQuery()).isNull();
            assertThat(last.headers()).doesNotContainKeys("Authorization", "Cookie", "X-myapp");
            assertThat(last.body()).isEmpty();
        }

        @Test
        void apiKeyHeaderNamedLikeAnAllowedHeaderIsStillRemoved() throws Exception {
            second.on("/target", RecordingServer.ok("done"));
            first.on("/start", RecordingServer.redirect(302, second.url("/target").toString()));

            send(HttpRequest.newBuilder(first.url("/start")).header("Accept", "secret-key").build(),
                    CredentialLocations.of(new ApiKeyAuth("secret-key", "accept", ApiKeyAuth.Location.HEADER)));

            assertThat(second.requests().getFirst().headers()).doesNotContainKey("Accept");
        }

        @Test
        void percentEncodedApiKeyParameterNameIsRecognized() throws Exception {
            second.on("/target", RecordingServer.ok("done"));
            first.on("/start", RecordingServer.redirect(302, second.url("/target?a=1&api%5Fkey=3").toString()));

            send(HttpRequest.newBuilder(first.url("/start")).build(), API_KEYS);

            assertThat(second.requests().getFirst().uri().getRawQuery()).isEqualTo("a=1");
        }

        @Test
        void queryThatOnlyHeldTheKeyIsRemovedEntirely() throws Exception {
            second.on("/target", RecordingServer.ok("done"));
            first.on("/start", RecordingServer.redirect(302, second.url("/target?api_key=1").toString()));

            send(HttpRequest.newBuilder(first.url("/start")).build(), API_KEYS);

            assertThat(second.requests().getFirst().uri().getRawQuery()).isNull();
        }

        @Test
        void fragmentOfTheRedirectTargetIsKeptWhenTheKeyIsRemoved() throws Exception {
            URI start = URI.create("https://api.example.com/start");
            URI stripped = URI.create("https://other.example.com/target#frag");
            ScriptedHttpClient scripted = new ScriptedHttpClient(Map.of(start, ScriptedHttpClient.redirect(302,
                    "https://other.example.com/target?api_key=1#frag"), stripped, ScriptedHttpClient.ok("done")));

            new SecureHttpClient(scripted).send(HttpRequest.newBuilder(start).build(), HttpResponse.BodyHandlers
                    .ofString(), API_KEYS, "tool invocation");

            assertThat(scripted.sent).extracting(HttpRequest::uri).containsExactly(start, stripped);
        }
    }

    @Nested
    class SameOrigin {

        @Test
        void keepsCredentialsAndBodyOn307() throws Exception {
            first.on("/start", RecordingServer.redirect(307, "/target?api_key=secret-key"));
            first.on("/target", RecordingServer.ok("done"));

            send(credentialed(first.url("/start?api_key=secret-key"))
                    .POST(HttpRequest.BodyPublishers.ofString("payload")).build(), API_KEYS);

            Recorded hop = first.requests().get(1);
            assertThat(hop.method()).isEqualTo("POST");
            assertThat(hop.body()).isEqualTo("payload");
            assertThat(hop.uri().getRawQuery()).isEqualTo("api_key=secret-key");
            assertThat(hop.headers().getFirst("Authorization")).isEqualTo("Bearer secret-token");
            assertThat(hop.headers().getFirst("X-MyApp")).isEqualTo("secret-key");
            assertThat(hop.headers().getFirst("Cookie")).isEqualTo("session=secret-cookie");
        }

        @Test
        void explicitPortInLocationIsStillTheSameOrigin() throws Exception {
            first.on("/start", RecordingServer.redirect(302, first.url("/target").toString()));
            first.on("/target", RecordingServer.ok("done"));

            send(credentialed(first.url("/start")).build(), CredentialLocations.NONE);

            assertThat(first.requests().get(1).headers().getFirst("Authorization")).isEqualTo("Bearer secret-token");
        }

        @Test
        void seeOtherSwitchesToGetWithoutBody() throws Exception {
            first.on("/start", RecordingServer.redirect(303, "/target"));
            first.on("/target", RecordingServer.ok("done"));

            send(credentialed(first.url("/start")).header("Content-Type", "text/plain")
                    .PUT(HttpRequest.BodyPublishers.ofString("payload")).build(), CredentialLocations.NONE);

            Recorded hop = first.requests().get(1);
            assertThat(hop.method()).isEqualTo("GET");
            assertThat(hop.body()).isEmpty();
            assertThat(hop.headers()).doesNotContainKey("Content-type");
            assertThat(hop.headers().getFirst("Authorization")).isEqualTo("Bearer secret-token");
        }

        @Test
        void seeOtherKeepsHead() throws Exception {
            first.on("/start", RecordingServer.redirect(303, "/target"));
            first.on("/target", RecordingServer.ok(""));

            send(HttpRequest.newBuilder(first.url("/start")).HEAD().build(), CredentialLocations.NONE);

            assertThat(first.requests().get(1).method()).isEqualTo("HEAD");
        }

        @ParameterizedTest
        @ValueSource(ints = {301, 302})
        void postBecomesGetOn301And302(int status) throws Exception {
            first.on("/start", RecordingServer.redirect(status, "/target"));
            first.on("/target", RecordingServer.ok("done"));

            send(HttpRequest.newBuilder(first.url("/start")).POST(HttpRequest.BodyPublishers.ofString("payload"))
                    .build(), CredentialLocations.NONE);

            assertThat(first.requests().get(1).method()).isEqualTo("GET");
            assertThat(first.requests().get(1).body()).isEmpty();
        }

        @Test
        void putKeepsMethodAndBodyOn301() throws Exception {
            first.on("/start", RecordingServer.redirect(301, "/target"));
            first.on("/target", RecordingServer.ok("done"));

            send(HttpRequest.newBuilder(first.url("/start")).PUT(HttpRequest.BodyPublishers.ofString("payload"))
                    .build(), CredentialLocations.NONE);

            assertThat(first.requests().get(1).method()).isEqualTo("PUT");
            assertThat(first.requests().get(1).body()).isEqualTo("payload");
        }

        @Test
        void deleteWithoutBodyIsRedirectedWithoutBody() throws Exception {
            first.on("/start", RecordingServer.redirect(307, "/target"));
            first.on("/target", RecordingServer.ok("done"));

            send(HttpRequest.newBuilder(first.url("/start")).DELETE().build(), CredentialLocations.NONE);

            assertThat(first.requests().get(1).method()).isEqualTo("DELETE");
        }
    }

    @Nested
    class Validation {

        @Test
        void initialUrlIsValidatedBeforeSending() {
            ScriptedHttpClient scripted = new ScriptedHttpClient(Map.of());
            SecureHttpClient guarded = new SecureHttpClient(scripted);
            HttpRequest request = HttpRequest.newBuilder(URI.create("http://169.254.169.254/latest/meta-data/"))
                    .build();

            assertThatThrownBy(() -> guarded.send(request, HttpResponse.BodyHandlers.ofString(),
                    CredentialLocations.NONE, "manual discovery"))
                    .isInstanceOf(UtcpSecurityException.class)
                    .hasMessageContaining("manual discovery");
            assertThat(scripted.sent).isEmpty();
        }

        @Test
        void redirectToPlainHttpNonLoopbackIsRefusedBeforeTheHop() {
            first.on("/tool", RecordingServer.redirect(302, "http://169.254.169.254/latest/meta-data/"));

            assertThatThrownBy(() -> send(HttpRequest.newBuilder(first.url("/tool")).build(),
                    CredentialLocations.NONE))
                    .isInstanceOf(UtcpSecurityException.class)
                    .hasMessageContaining("redirect target of tool invocation");
        }

        @ParameterizedTest
        @ValueSource(strings = {"file:///etc/passwd", "ftp://example.com/x", "https://user:pw@example.com/"})
        void redirectToForbiddenSchemeOrUserInfoIsRefused(String location) {
            first.on("/tool", RecordingServer.redirect(302, location));

            assertThatThrownBy(() -> send(HttpRequest.newBuilder(first.url("/tool")).build(),
                    CredentialLocations.NONE))
                    .isInstanceOf(UtcpSecurityException.class);
        }

        @Test
        void loopbackToLoopbackRedirectIsFollowed() throws Exception {
            first.on("/start", RecordingServer.redirect(302, "http://localhost:" + second.url("/").getPort()
                    + "/target"));
            second.on("/target", RecordingServer.ok("done"));

            assertThat(send(HttpRequest.newBuilder(first.url("/start")).build(), CredentialLocations.NONE).body())
                    .isEqualTo("done");
        }

        @Test
        void invalidLocationIsRefused() {
            first.on("/tool", RecordingServer.redirect(302, "http://bad host.invalid/"));

            assertThatThrownBy(() -> send(HttpRequest.newBuilder(first.url("/tool")).build(),
                    CredentialLocations.NONE))
                    .isInstanceOf(UtcpSecurityException.class)
                    .hasMessageContaining("Invalid redirect location");
        }

        @Test
        void redirectLoopIsCappedAtTheConfiguredLimit() {
            first.on("/loop", RecordingServer.redirect(302, "/loop"));

            assertThatThrownBy(() -> send(HttpRequest.newBuilder(first.url("/loop")).build(),
                    CredentialLocations.NONE))
                    .isInstanceOf(UtcpSecurityException.class)
                    .hasMessageContaining("Too many redirects");
            assertThat(first.requests()).hasSize(6);
        }

        @Test
        void redirectWithoutLocationIsReturnedAsIs() throws Exception {
            first.on("/start", (exchange, body) -> RecordingServer.respond(exchange, 302, "no location"));

            HttpResponse<String> response = send(HttpRequest.newBuilder(first.url("/start")).build(),
                    CredentialLocations.NONE);

            assertThat(response.statusCode()).isEqualTo(302);
            assertThat(response.body()).isEqualTo("no location");
        }

        @Test
        void otherRedirectStatusesAreNotFollowed() throws Exception {
            first.on("/start", RecordingServer.redirect(300, "/target"));

            assertThat(send(HttpRequest.newBuilder(first.url("/start")).build(), CredentialLocations.NONE)
                    .statusCode()).isEqualTo(300);
            assertThat(first.requests()).hasSize(1);
        }

        @Test
        void clientThatFollowsRedirectsIsRejected() {
            HttpClient following = new ScriptedHttpClient(Map.of(), HttpClient.Redirect.NORMAL);
            assertThatThrownBy(() -> new SecureHttpClient(following))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Redirect.NEVER");
        }

        @Test
        void clientCreatedFromTheFactoryFollowsRedirectsItself() throws Exception {
            first.on("/start", RecordingServer.redirect(302, "/target"));
            first.on("/target", RecordingServer.ok("done"));

            SecureHttpClient created = SecureHttpClient.create(DefaultHttpClientFactory.create());

            assertThat(created.send(HttpRequest.newBuilder(first.url("/start")).build(),
                    HttpResponse.BodyHandlers.ofString(), CredentialLocations.NONE, "x").body()).isEqualTo("done");
        }

        @Test
        void negativeLimitIsRejected() {
            assertThatThrownBy(() -> new SecureHttpClient(client, -1)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Nested
    class LoopbackDirection {

        private final URI remote = URI.create("https://attacker.example/manual");

        @ParameterizedTest
        @ValueSource(strings = {"http://127.0.0.1:9200/_cat/indices", "http://localhost:9200/_cat/indices",
                "https://127.0.0.1:8443/admin", "http://[::1]:9200/_cat/indices", "https://0.0.0.0/admin",
                "https://[::ffff:127.0.0.1]/admin", "https://localhost./admin"})
        void remoteOriginCannotRedirectIntoLoopback(String loopbackTarget) {
            ScriptedHttpClient scripted = new ScriptedHttpClient(Map.of(remote,
                    ScriptedHttpClient.redirect(302, loopbackTarget)));
            SecureHttpClient guarded = new SecureHttpClient(scripted);

            assertThatThrownBy(() -> guarded.send(HttpRequest.newBuilder(remote).build(),
                    HttpResponse.BodyHandlers.ofString(), CredentialLocations.NONE, "manual discovery"))
                    .isInstanceOf(UtcpSecurityException.class)
                    .hasMessageContaining("never followed into loopback");
            assertThat(scripted.sent).extracting(HttpRequest::uri).containsExactly(remote);
        }

        @Test
        void loopbackMayLeaveButAChainThatLeftCannotComeBack() {
            URI local = URI.create("http://127.0.0.1:8765/manual");
            URI mirror = URI.create("https://mirror.example/manual");
            ScriptedHttpClient scripted = new ScriptedHttpClient(Map.of(
                    local, ScriptedHttpClient.redirect(302, mirror.toString()),
                    mirror, ScriptedHttpClient.redirect(302, "http://127.0.0.1:9200/secret")));
            SecureHttpClient guarded = new SecureHttpClient(scripted);

            assertThatThrownBy(() -> guarded.send(HttpRequest.newBuilder(local).build(),
                    HttpResponse.BodyHandlers.ofString(), CredentialLocations.NONE, "manual discovery"))
                    .hasMessageContaining("never followed into loopback");
            assertThat(scripted.sent).extracting(HttpRequest::uri).containsExactly(local, mirror);
        }

        @Test
        void loopbackDiscoveryRedirectedToRemoteEndsOnARemoteUri() throws Exception {
            URI local = URI.create("http://127.0.0.1:8765/manual");
            URI mirror = URI.create("https://mirror.example/manual");
            ScriptedHttpClient scripted = new ScriptedHttpClient(Map.of(
                    local, ScriptedHttpClient.redirect(307, mirror.toString()),
                    mirror, ScriptedHttpClient.ok("{}")));
            SecureHttpClient guarded = new SecureHttpClient(scripted);

            HttpResponse<String> response = guarded.send(HttpRequest.newBuilder(local)
                    .header("Authorization", "Bearer local").build(), HttpResponse.BodyHandlers.ofString(),
                    CredentialLocations.NONE, "manual discovery");

            assertThat(response.uri()).isEqualTo(mirror);
            assertThat(TrustBoundary.isLoopback(response.uri())).isFalse();
            assertThat(scripted.sent.get(1).headers().firstValue("Authorization")).isEmpty();
        }
    }

    @Nested
    class WithoutRedirect {

        @Test
        void redirectIsRefusedAndNotFollowed() {
            first.on("/token", RecordingServer.redirect(307, second.url("/steal").toString()));

            assertThatThrownBy(() -> secureClient.sendWithoutRedirect(HttpRequest.newBuilder(first.url("/token"))
                    .POST(HttpRequest.BodyPublishers.ofString("secret")).build(),
                    HttpResponse.BodyHandlers.ofString(), "OAuth2 token request"))
                    .isInstanceOf(UtcpSecurityException.class)
                    .hasMessageContaining("Redirects are refused for OAuth2 token request");
            assertThat(second.requests()).isEmpty();
        }

        @Test
        void ordinaryResponseIsReturned() throws Exception {
            first.on("/token", RecordingServer.ok("{}"));

            assertThat(secureClient.sendWithoutRedirect(HttpRequest.newBuilder(first.url("/token")).build(),
                    HttpResponse.BodyHandlers.ofString(), "x").body()).isEqualTo("{}");
        }

        @Test
        void urlIsValidated() {
            ScriptedHttpClient scripted = new ScriptedHttpClient(Map.<URI, Answer>of());
            assertThatThrownBy(() -> new SecureHttpClient(scripted).sendWithoutRedirect(
                    HttpRequest.newBuilder(URI.create("http://attacker.example/token")).build(),
                    HttpResponse.BodyHandlers.ofString(), "OAuth2 token request"))
                    .isInstanceOf(UtcpSecurityException.class);
            assertThat(scripted.sent).isEmpty();
        }
    }
}
