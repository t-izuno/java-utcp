package io.nncdevel.utcp.examples.owm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import io.nncdevel.utcp.examples.stub.BrokenHttpServer;
import io.nncdevel.utcp.examples.stub.OpenWeatherStubServer;
import io.nncdevel.utcp.exception.UtcpSecurityException;
import io.nncdevel.utcp.json.JacksonJsonCodec;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.Arrays;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class OpenWeatherClientTest {

    private static final String KEY = "client-test-key";

    private OpenWeatherStubServer stub;

    @BeforeEach
    void start() {
        stub = new OpenWeatherStubServer(KEY);
        stub.start();
    }

    @AfterEach
    void stop() {
        stub.close();
    }

    @Test
    void apiCalls_withBaseUrlEndingInSlash_reachTheFourApisWithTheKeyInAppid() {
        var client = new OpenWeatherClient(stub.baseUrl() + "/", KEY);

        assertThat(JacksonJsonCodec.create().parseJsonObject(client.currentWeather("51.5", "-0.12", "metric")))
                .containsEntry("name", "London");
        assertThat(client.forecast("35.7", "139.7", null, "2")).contains("\"cnt\":2");
        assertThat(client.directGeocoding("東京", "1")).contains("\"name\":\"Tokyo\"");
        assertThat(client.reverseGeocoding("40.7", "-74.0", null)).startsWith("[");
        assertThat(stub.requests()).allSatisfy(request -> {
            assertThat(request.parameter("appid")).hasValue(KEY);
            assertThat(request.path()).doesNotStartWith("//");
        });
        assertThat(stub.requests().get(1).query()).doesNotContainKey("units");
        assertThat(stub.requests().get(2).parameter("q")).hasValue("東京");
    }

    @Test
    void apiCall_withKeyTheApiRejects_throwsApiExceptionWithStatusAndBody() {
        var client = new OpenWeatherClient(stub.baseUrl(), "wrong");

        assertThatThrownBy(() -> client.currentWeather("1", "2", "metric"))
                .isInstanceOfSatisfying(OpenWeatherApiException.class, e -> {
                    assertThat(e.status()).isEqualTo(401);
                    assertThat(e.body()).contains("Invalid API key");
                });
    }

    @Test
    void apiCall_withUnreachableServer_throwsUncheckedIoException() throws IOException {
        int port;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = socket.getLocalPort();
        }
        var client = new OpenWeatherClient("http://127.0.0.1:" + port, KEY);

        assertThatThrownBy(() -> client.directGeocoding("Tokyo", null)).isInstanceOf(UncheckedIOException.class);
    }

    @Test
    void apiCall_whenTheThreadIsInterruptedWhileWaiting_failsAndKeepsTheInterrupt() {
        try (BrokenHttpServer server = BrokenHttpServer.neverAnswering()) {
            var client = new OpenWeatherClient(server.baseUrl(), KEY);
            Thread.currentThread().interrupt();

            assertThatThrownBy(() -> client.directGeocoding("Tokyo", null))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("Interrupted while calling OpenWeatherMap /geo/1.0/direct");
            assertThat(Thread.interrupted()).isTrue();
        }
    }

    @Test
    void apiCall_whenTheConnectionClosesInTheMiddleOfTheBody_throwsUncheckedIoException() {
        try (BrokenHttpServer server = BrokenHttpServer.cuttingTheBodyShort()) {
            var client = new OpenWeatherClient(server.baseUrl(), KEY);

            assertThatThrownBy(() -> client.directGeocoding("Tokyo", null))
                    .isInstanceOf(UncheckedIOException.class)
                    .hasMessageStartingWith("Cannot read the response of OpenWeatherMap /geo/1.0/direct: ");
        }
    }

    @Test
    void constructor_withPlainHttpToARemoteHost_isRefused() {
        assertThatThrownBy(() -> new OpenWeatherClient("http://api.openweathermap.org", KEY))
                .isInstanceOf(UtcpSecurityException.class);
    }

    @Test
    void constructor_withHttpsToARemoteHost_isAccepted() {
        assertThat(new OpenWeatherClient("https://api.openweathermap.org", KEY)).isNotNull();
    }

    @Test
    void apiCall_withResponseOfExactly16MiB_returnsIt() {
        try (FixedBodyServer server = new FixedBodyServer(16 * 1024 * 1024)) {
            var client = new OpenWeatherClient(server.baseUrl(), KEY);

            assertThat(client.directGeocoding("Tokyo", null)).hasSize(16 * 1024 * 1024);
        }
    }

    @Test
    void apiCall_withResponseOneByteOver16MiB_throwsUncheckedIoException() {
        try (FixedBodyServer server = new FixedBodyServer(16 * 1024 * 1024 + 1)) {
            var client = new OpenWeatherClient(server.baseUrl(), KEY);

            assertThatThrownBy(() -> client.directGeocoding("Tokyo", null)).isInstanceOf(UncheckedIOException.class)
                    .hasMessageContaining("longer than 16777216 bytes");
        }
    }

    @Test
    void constructor_withBlankApiKey_isRefused() {
        assertThatThrownBy(() -> new OpenWeatherClient(stub.baseUrl(), " ")).isInstanceOf(
                IllegalArgumentException.class);
    }

    @Test
    void fromEnvironment_withBothVariables_createsAWorkingClient() {
        assertThat(OpenWeatherClient.fromEnvironment(Map.of(OpenWeatherClient.API_KEY_ENV, KEY,
                OpenWeatherClient.BASE_URL_ENV, stub.baseUrl())).directGeocoding("London", "1")).contains("London");
    }

    @Test
    void fromEnvironment_withoutBaseUrl_namesTheMissingVariable() {
        assertThatThrownBy(() -> OpenWeatherClient.fromEnvironment(Map.of(OpenWeatherClient.API_KEY_ENV, KEY)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining(OpenWeatherClient.BASE_URL_ENV);
    }

    @Test
    void fromEnvironment_withEmptyApiKey_namesTheVariable() {
        assertThatThrownBy(() -> OpenWeatherClient.fromEnvironment(Map.of(OpenWeatherClient.BASE_URL_ENV, stub
                .baseUrl(), OpenWeatherClient.API_KEY_ENV, ""))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(OpenWeatherClient.API_KEY_ENV);
    }

    /** A loopback HTTP server that answers every request with {@code 200} and a body of a given number of bytes. */
    private static final class FixedBodyServer implements AutoCloseable {

        private final HttpServer server;

        FixedBodyServer(int bodySize) {
            try {
                server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            byte[] body = new byte[bodySize];
            Arrays.fill(body, (byte) 'x');
            server.createContext("/", exchange -> {
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();
        }

        String baseUrl() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}
