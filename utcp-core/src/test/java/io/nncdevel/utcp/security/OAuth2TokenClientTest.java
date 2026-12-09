package io.nncdevel.utcp.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.data.auth.OAuth2Auth;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.exception.UtcpSecurityException;
import io.nncdevel.utcp.json.JacksonJsonCodec;
import io.nncdevel.utcp.security.RecordingServer.Recorded;
import java.io.IOException;
import java.io.OutputStream;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class OAuth2TokenClientTest {

    private final HttpClient httpClient = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();

    private final RecordingServer server = new RecordingServer();

    private final RecordingServer other = new RecordingServer();

    private final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));

    private final OAuth2TokenClient tokens = new OAuth2TokenClient(new SecureHttpClient(httpClient),
            JacksonJsonCodec.create(), clock, Duration.ofSeconds(5));

    @AfterEach
    void stop() {
        server.close();
        other.close();
        httpClient.close();
    }

    private OAuth2Auth auth(String secret, String scope) {
        return new OAuth2Auth(server.url("/token").toString(), "client id", secret, scope);
    }

    /** Answers {@code token-<n>} with the given extra JSON members, counting requests. */
    private static RecordingServer.Handler issuing(AtomicInteger counter, String extraMembers) {
        return (exchange, body) -> {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            RecordingServer.respond(exchange, 200, "{\"access_token\":\"token-" + counter.incrementAndGet()
                    + "\",\"token_type\":\"Bearer\"" + extraMembers + "}");
        };
    }

    /** Answers {@code 401} to Basic authentication and issues a token to credentials in the body. */
    private static RecordingServer.Handler rejectingBasicAndIssuingForBodyCredentials(AtomicInteger counter) {
        RecordingServer.Handler issue = issuing(counter, "");
        return (exchange, body) -> {
            if (exchange.getRequestHeaders().containsKey("Authorization")) {
                RecordingServer.respond(exchange, 401, "{\"error\":\"invalid_client\"}");
                return;
            }
            issue.handle(exchange, body);
        };
    }

    /** Reports each arriving request on {@code arrived} and issues a token once {@code release} opens. */
    private static RecordingServer.Handler issuingAfterRelease(AtomicInteger counter, CountDownLatch arrived,
            CountDownLatch release) {
        RecordingServer.Handler issue = issuing(counter, "");
        return (exchange, body) -> {
            arrived.countDown();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            issue.handle(exchange, body);
        };
    }

    /**
     * Reports the first request on {@code arrived} and fails it with status 500 once {@code release} opens; issues
     * tokens to the later requests.
     */
    private static RecordingServer.Handler failingFirstAfterRelease(AtomicInteger counter, CountDownLatch arrived,
            CountDownLatch release) {
        AtomicBoolean first = new AtomicBoolean(true);
        RecordingServer.Handler issue = issuing(counter, "");
        return (exchange, body) -> {
            if (!first.getAndSet(false)) {
                issue.handle(exchange, body);
                return;
            }
            arrived.countDown();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            RecordingServer.respond(exchange, 500, "{}");
        };
    }

    /** Waits until a thread parks, which a caller of {@link OAuth2TokenClient#accessToken} does on a busy slot. */
    private static void awaitParked(Thread thread) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (thread.getState() != Thread.State.WAITING && System.nanoTime() < deadline) {
            Thread.sleep(1);
        }
        assertThat(thread.getState()).isEqualTo(Thread.State.WAITING);
    }

    /** Answers with {@code status} and a body of exactly {@code size} bytes: the JSON text padded with spaces. */
    private static RecordingServer.Handler answeringWithBodyOfSize(int status, String json, int size) {
        return (exchange, body) -> RecordingServer.respond(exchange, status, json + " ".repeat(size - json.length()));
    }

    /** Streams spaces until the client abandons the response, then opens {@code abandoned}. */
    private static RecordingServer.Handler streamingUntilAbandoned(int status, CountDownLatch abandoned) {
        byte[] chunk = " ".repeat(8192).getBytes(StandardCharsets.US_ASCII);
        return (exchange, body) -> {
            exchange.sendResponseHeaders(status, 0);
            try {
                OutputStream out = exchange.getResponseBody();
                while (!Thread.currentThread().isInterrupted()) {
                    out.write(chunk);
                    out.flush();
                }
            } catch (IOException e) {
                abandoned.countDown();
            }
        };
    }

    /** Fetches and caches a token for each of {@code count} configurations that differ in their secret only. */
    private void cacheTokensOfConfigurations(int count, String secretPrefix) throws Exception {
        for (int i = 0; i < count; i++) {
            tokens.accessToken(auth(secretPrefix + i, null));
        }
    }

    /** Requests a token for each of {@code count} configurations whose token endpoint fails. */
    private void requestTokensFromAFailingEndpoint(int count) {
        server.on("/failing", (exchange, body) -> RecordingServer.respond(exchange, 500, "{}"));
        IntStream.range(0, count).forEach(i -> assertThatThrownBy(() -> tokens.accessToken(new OAuth2Auth(server.url(
                "/failing").toString(), "client id", "secret-" + i, null))).isInstanceOf(UtcpException.class));
    }

    /** Requests a token for each of {@code count} configurations whose endpoint issues tokens that expire at once. */
    private void requestUncacheableTokens(int count) throws Exception {
        server.on("/once", (exchange, body) -> RecordingServer.respond(exchange, 200,
                "{\"access_token\":\"t\",\"expires_in\":0}"));
        for (int i = 0; i < count; i++) {
            tokens.accessToken(new OAuth2Auth(server.url("/once").toString(), "client id", "secret-" + i, null));
        }
    }

    /** Counts the requests that reached {@code /token}. */
    private long requestsToTheTokenPath() {
        return server.requests().stream().filter(r -> r.uri().getPath().equals("/token")).count();
    }

    @Nested
    class Request {

        @Test
        void usesClientSecretBasicWithFormEncodedCredentials() throws Exception {
            server.on("/token", issuing(new AtomicInteger(), ""));

            assertThat(tokens.accessToken(auth("secret:+&", "read write"))).isEqualTo("token-1");

            Recorded request = server.requests().getFirst();
            assertThat(request.method()).isEqualTo("POST");
            assertThat(request.headers().getFirst("Content-Type")).isEqualTo("application/x-www-form-urlencoded");
            String expected = Base64.getEncoder().encodeToString("client+id:secret%3A%2B%26"
                    .getBytes(StandardCharsets.UTF_8));
            assertThat(request.headers().getFirst("Authorization")).isEqualTo("Basic " + expected);
            assertThat(request.body()).isEqualTo("grant_type=client_credentials&scope=read+write");
        }

        @Test
        void fallsBackToBodyCredentialsWhenBasicIsRejected() throws Exception {
            AtomicInteger issued = new AtomicInteger();
            server.on("/token", rejectingBasicAndIssuingForBodyCredentials(issued));

            assertThat(tokens.accessToken(auth("secret", null))).isEqualTo("token-1");

            assertThat(server.requests()).hasSize(2);
            assertThat(server.requests().get(1).body())
                    .isEqualTo("grant_type=client_credentials&client_id=client+id&client_secret=secret");
        }

        @Test
        void failureReportsStatusAndErrorCodeButNoSecret() {
            server.on("/token", (exchange, body) -> RecordingServer.respond(exchange, 400,
                    "{\"error\":\"invalid_scope\"}"));

            assertThatThrownBy(() -> tokens.accessToken(auth("top-secret", "")))
                    .isInstanceOf(UtcpException.class)
                    .hasMessageContaining("400")
                    .hasMessageContaining("invalid_scope")
                    .hasMessageNotContaining("top-secret");
            assertThat(server.requests().getFirst().body()).isEqualTo("grant_type=client_credentials");
        }

        @Test
        void failureReportsAnErrorCodeOfExactlyTheMaximumLength() {
            String code = "e".repeat(64);
            server.on("/token", (exchange, body) -> RecordingServer.respond(exchange, 500, "{\"error\":\"" + code
                    + "\"}"));

            assertThatThrownBy(() -> tokens.accessToken(auth("secret", null)))
                    .isInstanceOf(UtcpException.class)
                    .hasMessageEndingWith("failed with status 500 (error " + code + ")");
        }

        @Test
        void failureLeavesOutAnErrorCodeOneCharacterOverTheMaximumLength() {
            server.on("/token", (exchange, body) -> RecordingServer.respond(exchange, 500, "{\"error\":\""
                    + "e".repeat(65) + "\"}"));

            assertThatThrownBy(() -> tokens.accessToken(auth("secret", null)))
                    .isInstanceOf(UtcpException.class)
                    .hasMessageEndingWith("failed with status 500");
        }

        @ParameterizedTest
        @ValueSource(strings = {"oops", "{\"error\":42}", "{\"error\":\"has space\"}"})
        void failureWithoutUsableErrorCodeReportsStatusOnly(String body) {
            server.on("/token", (exchange, b) -> RecordingServer.respond(exchange, 500, body));

            assertThatThrownBy(() -> tokens.accessToken(auth("secret", null)))
                    .isInstanceOf(UtcpException.class)
                    .hasMessageEndingWith("failed with status 500");
        }
    }

    @Nested
    class TrustBoundaryRules {

        @ParameterizedTest
        @ValueSource(strings = {"http://169.254.169.254/oauth/token", "http://attacker.example/token",
                "ftp://example.com/token"})
        void insecureTokenUrlIsRejectedBeforeAnyCredentialIsSent(String tokenUrl) {
            OAuth2Auth auth = new OAuth2Auth(tokenUrl, "victim-id", "victim-secret", null);

            assertThatThrownBy(() -> tokens.accessToken(auth))
                    .isInstanceOf(UtcpSecurityException.class)
                    .hasMessageContaining("OAuth2 token request")
                    .hasMessageNotContaining("victim-secret");
        }

        @Test
        void redirectFromTheTokenEndpointIsRefused() {
            server.on("/token", RecordingServer.redirect(307, other.url("/steal").toString()));

            assertThatThrownBy(() -> tokens.accessToken(auth("secret", null)))
                    .isInstanceOf(UtcpSecurityException.class)
                    .hasMessageContaining("Redirects are refused");
            assertThat(other.requests()).isEmpty();
            assertThat(server.requests()).hasSize(1);
        }
    }

    @Nested
    class Response {

        @ParameterizedTest
        @ValueSource(strings = {"{}", "{\"access_token\":\"\"}", "{\"access_token\":\"has space\"}",
                "{\"access_token\":\"tab\\tinside\"}", "{\"access_token\":\"café\"}",
                "{\"access_token\":\"line\\r\\nX-Injected: 1\"}", "{\"access_token\":42}",
                "{\"access_token\":null}"})
        void accessTokenMustBeNonEmptyVisibleAscii(String body) {
            server.on("/token", RecordingServer.ok(body));

            assertThatThrownBy(() -> tokens.accessToken(auth("secret", null)))
                    .isInstanceOf(UtcpException.class)
                    .hasMessageContaining("visible ASCII");
        }

        @ParameterizedTest
        @ValueSource(strings = {"not json", "[\"access_token\"]"})
        void bodyMustBeAJsonObject(String body) {
            server.on("/token", RecordingServer.ok(body));

            assertThatThrownBy(() -> tokens.accessToken(auth("secret", null)))
                    .isInstanceOf(UtcpException.class)
                    .hasMessageContaining("not a JSON object");
        }

        @Test
        void successBodyOfExactlyTheLimitIsAccepted() throws Exception {
            server.on("/token", answeringWithBodyOfSize(200, "{\"access_token\":\"t\"}", 64 * 1024));

            assertThat(tokens.accessToken(auth("secret", null))).isEqualTo("t");
        }

        @Test
        void errorBodyOfExactlyTheLimitReportsTheStatus() {
            server.on("/token", answeringWithBodyOfSize(500, "{\"error\":\"server_error\"}", 64 * 1024));

            assertThatThrownBy(() -> tokens.accessToken(auth("secret", null)))
                    .isInstanceOf(UtcpException.class)
                    .hasMessageContaining("failed with status 500 (error server_error)");
        }

        @ParameterizedTest
        @ValueSource(ints = {200, 500})
        void bodyOneByteOverTheLimitFailsTheRequest(int status) {
            server.on("/token", answeringWithBodyOfSize(status, "{\"access_token\":\"t\"}", 64 * 1024 + 1));

            assertThatThrownBy(() -> tokens.accessToken(auth("secret", null)))
                    .isInstanceOf(UtcpException.class)
                    .hasMessageContaining("longer than 65536 bytes");
        }

        @ParameterizedTest
        @ValueSource(ints = {200, 500})
        void endlessBodyFailsTheRequestAndIsAbandoned(int status) throws Exception {
            CountDownLatch abandoned = new CountDownLatch(1);
            server.on("/token", streamingUntilAbandoned(status, abandoned));

            assertThatThrownBy(() -> tokens.accessToken(auth("secret", null)))
                    .isInstanceOf(UtcpException.class)
                    .hasMessageContaining("longer than 65536 bytes");
            assertThat(abandoned.await(10, TimeUnit.SECONDS)).isTrue();
        }

        @ParameterizedTest
        @ValueSource(strings = {"\"soon\"", "1.5", "true"})
        void expiresInMustBeAnInteger(String expiresIn) {
            server.on("/token", RecordingServer.ok("{\"access_token\":\"t\",\"expires_in\":" + expiresIn + "}"));

            assertThatThrownBy(() -> tokens.accessToken(auth("secret", null)))
                    .isInstanceOf(UtcpException.class)
                    .hasMessageContaining("expires_in");
        }
    }

    @Nested
    class Caching {

        @Test
        void tokenIsReusedUntilItExpiresLessTheSafetyMargin() throws Exception {
            AtomicInteger issued = new AtomicInteger();
            server.on("/token", issuing(issued, ",\"expires_in\":3600"));
            OAuth2Auth auth = auth("secret", "read");

            assertThat(tokens.accessToken(auth)).isEqualTo("token-1");
            clock.advance(Duration.ofSeconds(3569));
            assertThat(tokens.accessToken(auth)).isEqualTo("token-1");
            clock.advance(Duration.ofSeconds(1));
            assertThat(tokens.accessToken(auth)).isEqualTo("token-2");
            assertThat(server.requests()).hasSize(2);
        }

        @Test
        void shortLifetimeUsesHalfOfItAsMargin() throws Exception {
            server.on("/token", issuing(new AtomicInteger(), ",\"expires_in\":\"20\""));
            OAuth2Auth auth = auth("secret", null);

            assertThat(tokens.accessToken(auth)).isEqualTo("token-1");
            clock.advance(Duration.ofSeconds(9));
            assertThat(tokens.accessToken(auth)).isEqualTo("token-1");
            clock.advance(Duration.ofSeconds(1));
            assertThat(tokens.accessToken(auth)).isEqualTo("token-2");
        }

        @ParameterizedTest
        @ValueSource(strings = {"0", "-5"})
        void nonPositiveLifetimeIsNotCached(String expiresIn) throws Exception {
            server.on("/token", issuing(new AtomicInteger(), ",\"expires_in\":" + expiresIn));
            OAuth2Auth auth = auth("secret", null);

            assertThat(tokens.accessToken(auth)).isEqualTo("token-1");
            assertThat(tokens.accessToken(auth)).isEqualTo("token-2");
        }

        @Test
        void tokenWithoutLifetimeIsCachedUntilInvalidated() throws Exception {
            server.on("/token", issuing(new AtomicInteger(), ""));
            OAuth2Auth auth = auth("secret", null);

            assertThat(tokens.accessToken(auth)).isEqualTo("token-1");
            clock.advance(Duration.ofDays(365));
            assertThat(tokens.accessToken(auth)).isEqualTo("token-1");
            tokens.invalidate(auth);
            assertThat(tokens.accessToken(auth)).isEqualTo("token-2");
        }

        @Test
        void invalidatingAnUnknownConfigurationIsHarmless() throws Exception {
            server.on("/token", issuing(new AtomicInteger(), ""));

            tokens.invalidate(auth("never-fetched", null));

            assertThat(tokens.accessToken(auth("secret", null))).isEqualTo("token-1");
        }

        @Test
        void configurationsThatShareOnlyTheClientIdGetSeparateTokens() throws Exception {
            AtomicInteger issued = new AtomicInteger();
            server.on("/token", issuing(issued, ""));
            other.on("/token", issuing(issued, ""));
            OAuth2Auth base = auth("secret-a", "read");
            OAuth2Auth otherSecret = auth("secret-b", "read");
            OAuth2Auth otherScope = auth("secret-a", "write");
            OAuth2Auth otherIssuer = new OAuth2Auth(other.url("/token").toString(), "client id", "secret-a", "read");

            List<String> values = List.of(tokens.accessToken(base), tokens.accessToken(otherSecret), tokens
                    .accessToken(otherScope), tokens.accessToken(otherIssuer), tokens.accessToken(base));

            assertThat(values).containsExactly("token-1", "token-2", "token-3", "token-4", "token-1");
        }

        @Test
        void concurrentFirstRequestsShareASingleFetch() throws Exception {
            AtomicInteger issued = new AtomicInteger();
            CountDownLatch arrived = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            server.on("/token", issuingAfterRelease(issued, arrived, release));
            OAuth2Auth auth = auth("secret", null);

            List<Future<String>> results;
            try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
                results = Collections.nCopies(8, auth).stream().map(a -> executor.submit(() -> tokens.accessToken(a)))
                        .toList();
                assertThat(arrived.await(5, TimeUnit.SECONDS)).isTrue();
                release.countDown();
            }

            assertThat(results).allSatisfy(result -> assertThat(result.get()).isEqualTo("token-1"));
            assertThat(server.requests()).hasSize(1);
        }

        @Test
        void requestWaitingOnAFailedFetchFetchesAgainAndCachesThatToken() throws Exception {
            CountDownLatch arrived = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            server.on("/token", failingFirstAfterRelease(new AtomicInteger(), arrived, release));
            OAuth2Auth auth = auth("secret", null);
            FutureTask<String> waiting = new FutureTask<>(() -> tokens.accessToken(auth));

            try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
                Future<String> failing = executor.submit(() -> tokens.accessToken(auth));
                assertThat(arrived.await(5, TimeUnit.SECONDS)).isTrue();
                awaitParked(Thread.ofPlatform().start(waiting));
                release.countDown();
                assertThatThrownBy(failing::get).hasCauseInstanceOf(UtcpException.class);
            }

            assertThat(waiting.get(5, TimeUnit.SECONDS)).isEqualTo("token-1");
            assertThat(tokens.accessToken(auth)).isEqualTo("token-1");
            assertThat(server.requests()).hasSize(2);
        }
    }

    @Nested
    class CacheSize {

        @Test
        void configurationBeyondTheCapacityIsFetchedOnEveryCall() throws Exception {
            server.on("/token", issuing(new AtomicInteger(), ""));
            cacheTokensOfConfigurations(256, "cached-");
            OAuth2Auth beyond = auth("beyond", null);

            tokens.accessToken(beyond);
            tokens.accessToken(beyond);
            tokens.accessToken(auth("cached-0", null));

            assertThat(requestsToTheTokenPath()).isEqualTo(256 + 2);
        }

        @Test
        void failedFetchesLeaveRoomForNewConfigurations() throws Exception {
            requestTokensFromAFailingEndpoint(256);
            server.on("/token", issuing(new AtomicInteger(), ""));
            OAuth2Auth next = auth("next", null);

            tokens.accessToken(next);
            tokens.accessToken(next);

            assertThat(requestsToTheTokenPath()).isEqualTo(1);
        }

        @Test
        void expiredTokensLeaveRoomForNewConfigurations() throws Exception {
            server.on("/token", issuing(new AtomicInteger(), ",\"expires_in\":60"));
            cacheTokensOfConfigurations(256, "expiring-");
            clock.advance(Duration.ofSeconds(60));
            OAuth2Auth next = auth("next", null);

            tokens.accessToken(next);
            tokens.accessToken(next);

            assertThat(requestsToTheTokenPath()).isEqualTo(256 + 1);
        }

        @Test
        void uncacheableTokensLeaveRoomForNewConfigurations() throws Exception {
            requestUncacheableTokens(256);
            server.on("/token", issuing(new AtomicInteger(), ""));
            OAuth2Auth next = auth("next", null);

            tokens.accessToken(next);
            tokens.accessToken(next);

            assertThat(requestsToTheTokenPath()).isEqualTo(1);
        }

        @Test
        void evictionDoesNotWaitForAConfigurationWhoseTokenIsBeingFetchedAndKeepsIt() throws Exception {
            server.on("/token", issuing(new AtomicInteger(), ",\"expires_in\":60"));
            cacheTokensOfConfigurations(255, "expiring-");
            clock.advance(Duration.ofSeconds(60));
            CountDownLatch arrived = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            server.on("/slow", issuingAfterRelease(new AtomicInteger(), arrived, release));
            OAuth2Auth slow = new OAuth2Auth(server.url("/slow").toString(), "client id", "slow", null);

            try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
                Future<String> fetching = executor.submit(() -> tokens.accessToken(slow));
                assertThat(arrived.await(5, TimeUnit.SECONDS)).isTrue();
                Future<String> next = executor.submit(() -> tokens.accessToken(auth("next", null)));
                assertThat(next.get(2, TimeUnit.SECONDS)).isEqualTo("token-256");
                release.countDown();
                assertThat(fetching.get()).isEqualTo("token-1");
            }

            assertThat(tokens.accessToken(slow)).isEqualTo("token-1");
            assertThat(server.requests().stream().filter(r -> r.uri().getPath().equals("/slow"))).hasSize(1);
        }

        @Test
        void invalidatedTokensLeaveRoomForNewConfigurations() throws Exception {
            server.on("/token", issuing(new AtomicInteger(), ""));
            cacheTokensOfConfigurations(256, "rejected-");
            IntStream.range(0, 256).forEach(i -> tokens.invalidate(auth("rejected-" + i, null)));
            OAuth2Auth next = auth("next", null);

            tokens.accessToken(next);
            tokens.accessToken(next);

            assertThat(requestsToTheTokenPath()).isEqualTo(256 + 1);
        }
    }

    @Test
    void defaultConstructorUsesTheSystemClock() throws Exception {
        server.on("/token", issuing(new AtomicInteger(), ",\"expires_in\":3600"));
        OAuth2TokenClient defaults = new OAuth2TokenClient(new SecureHttpClient(httpClient),
                JacksonJsonCodec.create());

        assertThat(defaults.accessToken(auth("secret", null))).isEqualTo("token-1");
        assertThat(defaults.accessToken(auth("secret", null))).isEqualTo("token-1");
    }

    /** A clock that tests move forward explicitly. */
    private static final class MutableClock extends Clock {

        private volatile Instant now;

        MutableClock(Instant start) {
            this.now = start;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
