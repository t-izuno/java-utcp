package io.nncdevel.utcp.examples.owm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.examples.stub.OpenWeatherStubServer;
import io.nncdevel.utcp.exception.UtcpSecurityException;
import io.nncdevel.utcp.json.JacksonJsonCodec;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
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
    void callsTheFourApisWithTheKeyInAppid() {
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
    void anErrorStatusBecomesAnApiException() {
        var client = new OpenWeatherClient(stub.baseUrl(), "wrong");

        assertThatThrownBy(() -> client.currentWeather("1", "2", "metric"))
                .isInstanceOfSatisfying(OpenWeatherApiException.class, e -> {
                    assertThat(e.status()).isEqualTo(401);
                    assertThat(e.body()).contains("Invalid API key");
                });
    }

    @Test
    void anUnreachableServerBecomesAnUncheckedIoException() throws IOException {
        int port;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = socket.getLocalPort();
        }
        var client = new OpenWeatherClient("http://127.0.0.1:" + port, KEY);

        assertThatThrownBy(() -> client.directGeocoding("Tokyo", null)).isInstanceOf(UncheckedIOException.class);
    }

    @Test
    void plainHttpIsAllowedOnlyOnLoopback() {
        assertThatThrownBy(() -> new OpenWeatherClient("http://api.openweathermap.org", KEY))
                .isInstanceOf(UtcpSecurityException.class);
        assertThat(new OpenWeatherClient("https://api.openweathermap.org", KEY)).isNotNull();
    }

    @Test
    void theApiKeyMustNotBeBlank() {
        assertThatThrownBy(() -> new OpenWeatherClient(stub.baseUrl(), " ")).isInstanceOf(
                IllegalArgumentException.class);
    }

    @Test
    void fromEnvironmentNeedsBothVariables() {
        assertThat(OpenWeatherClient.fromEnvironment(Map.of(OpenWeatherClient.API_KEY_ENV, KEY,
                OpenWeatherClient.BASE_URL_ENV, stub.baseUrl())).directGeocoding("London", "1")).contains("London");
        assertThatThrownBy(() -> OpenWeatherClient.fromEnvironment(Map.of(OpenWeatherClient.API_KEY_ENV, KEY)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining(OpenWeatherClient.BASE_URL_ENV);
        assertThatThrownBy(() -> OpenWeatherClient.fromEnvironment(Map.of(OpenWeatherClient.BASE_URL_ENV, stub
                .baseUrl(), OpenWeatherClient.API_KEY_ENV, ""))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(OpenWeatherClient.API_KEY_ENV);
    }
}
