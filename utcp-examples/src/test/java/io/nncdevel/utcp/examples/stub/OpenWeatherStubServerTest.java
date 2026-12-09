package io.nncdevel.utcp.examples.stub;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.json.JacksonJsonCodec;
import io.nncdevel.utcp.json.JsonCodec;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.assertj.core.api.ListAssert;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class OpenWeatherStubServerTest {

    private static final String KEY = "test-key";

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonCodec json = JacksonJsonCodec.create();
    private OpenWeatherStubServer server;

    @BeforeEach
    void startServer() {
        server = new OpenWeatherStubServer(KEY, json);
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.close();
    }

    @Test
    void baseUrlUsesLoopbackAddressAndEphemeralPort() {
        assertThat(server.baseUrl()).startsWith("http://127.0.0.1:");
        assertThat(server.baseUrl()).doesNotEndWith("/");
    }

    @Test
    void baseUrlFailsBeforeStart() {
        try (OpenWeatherStubServer notStarted = new OpenWeatherStubServer(KEY)) {
            assertThatThrownBy(notStarted::baseUrl).isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void startFailsWhenCalledTwice() {
        assertThatThrownBy(server::start).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void closeIsIdempotentAndKeepsBaseUrl() {
        server.close();
        server.close();

        assertThat(server.baseUrl()).startsWith("http://127.0.0.1:");
    }

    @Test
    void constructorRejectsBlankApiKey() {
        assertThatThrownBy(() -> new OpenWeatherStubServer(" ")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void constructorRejectsNullApiKey() {
        assertThatThrownBy(() -> new OpenWeatherStubServer(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void currentWeatherWithMetricUnitsReturnsNearestCity() throws Exception {
        HttpResponse<String> response = get("/data/2.5/weather?lat=35.68&lon=139.69&units=metric&appid=" + KEY);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                value -> assertThat(value).startsWith("application/json"));
        Map<String, Object> body = object(response);
        assertThat(body).containsEntry("name", "Tokyo").containsEntry("cod", 200).containsEntry("timezone", 32_400);
        assertThat(body.get("main")).asInstanceOf(InstanceOfAssertFactories.map(String.class, Object.class))
                .containsEntry("temp", 18.5).containsEntry("humidity", 60);
        assertThat(body.get("coord")).asInstanceOf(InstanceOfAssertFactories.map(String.class, Object.class))
                .containsEntry("lat", 35.6895);
        assertThat(body).containsKeys("weather", "base", "visibility", "wind", "clouds", "dt", "sys", "id");
    }

    @Test
    void currentWeatherWithImperialUnitsConvertsTemperature() throws Exception {
        Map<String, Object> body = object(get("/data/2.5/weather?lat=51.5&lon=-0.12&units=imperial&appid=" + KEY));

        assertThat(body).containsEntry("name", "London");
        assertThat(body.get("main")).asInstanceOf(InstanceOfAssertFactories.map(String.class, Object.class))
                .containsEntry("temp", 48.56);
    }

    @Test
    void currentWeatherWithoutUnitsReturnsKelvin() throws Exception {
        Map<String, Object> body = object(get("/data/2.5/weather?lat=51.5&lon=-0.12&appid=" + KEY));

        assertThat(body.get("main")).asInstanceOf(InstanceOfAssertFactories.map(String.class, Object.class))
                .containsEntry("temp", 282.35);
    }

    @Test
    void recordsQueryParametersOfReceivedRequests() throws Exception {
        get("/data/2.5/weather?lat=35.68&lon=139.69&units=metric&lang=ja&appid=" + KEY);

        List<OpenWeatherStubServer.RecordedRequest> recorded = server.requests();
        assertThat(recorded).hasSize(1);
        OpenWeatherStubServer.RecordedRequest request = recorded.get(0);
        assertThat(request.path()).isEqualTo("/data/2.5/weather");
        assertThat(request.parameter("lat")).contains("35.68");
        assertThat(request.parameter("lang")).contains("ja");
        assertThat(request.parameter("cnt")).isEmpty();
    }

    @Test
    void recordsRejectedRequestsWithoutApiKey() throws Exception {
        get("/data/2.5/weather?lat=35.68&lon=139.69");

        assertThat(server.requests()).hasSize(1);
        assertThat(server.requests().get(0).parameter("appid")).isEmpty();
    }

    @Test
    void recordedQueryDecodesValuesAndKeepsRepeatedParameters() throws Exception {
        get("/geo/1.0/direct?q=New%20York&q=Tokyo&limit=1&appid=" + KEY);

        OpenWeatherStubServer.RecordedRequest request = server.requests().get(0);
        assertThat(request.parameter("q")).contains("New York");
        assertThat(request.query().get("q")).containsExactly("New York", "Tokyo");
    }

    @Test
    void parameterWithoutEqualsSignIsRecordedAsEmptyValue() throws Exception {
        get("/data/2.5/weather?flag&lat=35.68&lon=139.69&appid=" + KEY);

        assertThat(server.requests().get(0).parameter("flag")).contains("");
    }

    @Test
    void emptyPairsAtTheStartTheEndAndInTheMiddleAreSkipped() throws Exception {
        get("/data/2.5/weather?&lat=35.68&&lon=139.69&appid=" + KEY + "&");

        assertThat(server.requests().get(0).query()).containsOnlyKeys("lat", "lon", "appid");
    }

    @Test
    void onlyTheFirstEqualsSignSeparatesNameAndValue() throws Exception {
        get("/data/2.5/weather?x=a=b&empty=&=nameless&lat=35.68&lon=139.69&appid=" + KEY);

        OpenWeatherStubServer.RecordedRequest request = server.requests().get(0);
        assertThat(request.parameter("x")).contains("a=b");
        assertThat(request.parameter("empty")).contains("");
        assertThat(request.parameter("")).contains("nameless");
    }

    @Test
    void aRequestWithoutQueryHasNoParameters() throws Exception {
        get("/data/2.5/weather");
        get("/data/2.5/weather?");

        assertThat(server.requests()).allSatisfy(request -> assertThat(request.query()).isEmpty());
    }

    @Test
    void anEncodedAmpersandStaysInsideTheValue() throws Exception {
        get("/geo/1.0/direct?q=A%26B&appid=" + KEY);

        assertThat(server.requests().get(0).parameter("q")).contains("A&B");
    }

    @Test
    void wrongApiKeyReturns401WithJsonBody() throws Exception {
        HttpResponse<String> response = get("/data/2.5/weather?lat=35.68&lon=139.69&appid=wrong");

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(object(response)).containsEntry("cod", 401).containsEntry("message", "Invalid API key.");
    }

    @Test
    void missingApiKeyReturns401ForEveryEndpoint() throws Exception {
        assertThat(get("/data/2.5/weather?lat=1&lon=1").statusCode()).isEqualTo(401);
        assertThat(get("/data/2.5/forecast?lat=1&lon=1").statusCode()).isEqualTo(401);
        assertThat(get("/geo/1.0/direct?q=Tokyo").statusCode()).isEqualTo(401);
        assertThat(get("/geo/1.0/reverse?lat=1&lon=1").statusCode()).isEqualTo(401);
    }

    @Test
    void missingRequiredParameterReturns400() throws Exception {
        HttpResponse<String> response = get("/data/2.5/weather?lon=139.69&appid=" + KEY);

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(object(response)).containsEntry("cod", 400);
    }

    @Test
    void nonNumericCoordinateReturns400() throws Exception {
        assertThat(get("/data/2.5/weather?lat=abc&lon=1&appid=" + KEY).statusCode()).isEqualTo(400);
    }

    @Test
    void latitudeOutOfRangeReturns400() throws Exception {
        assertThat(get("/data/2.5/weather?lat=95&lon=1&appid=" + KEY).statusCode()).isEqualTo(400);
    }

    @Test
    void latitudeThatIsNotAFiniteNumberReturns400() throws Exception {
        assertThat(get("/data/2.5/weather?lat=NaN&lon=1&appid=" + KEY).statusCode()).isEqualTo(400);
    }

    @Test
    void unknownUnitsReturn400() throws Exception {
        assertThat(get("/data/2.5/weather?lat=1&lon=1&units=kelvin&appid=" + KEY).statusCode()).isEqualTo(400);
    }

    @Test
    void blankGeocodingQueryReturns400() throws Exception {
        assertThat(get("/geo/1.0/direct?q=%20&appid=" + KEY).statusCode()).isEqualTo(400);
    }

    @Test
    void geocodingLimitAboveFiveReturns400() throws Exception {
        assertThat(get("/geo/1.0/direct?q=Tokyo&limit=6&appid=" + KEY).statusCode()).isEqualTo(400);
    }

    @Test
    void unknownPathReturns404() throws Exception {
        assertThat(get("/unknown").statusCode()).isEqualTo(404);
    }

    @Test
    void unsupportedMethodReturns405() throws Exception {
        HttpRequest post = HttpRequest.newBuilder(URI.create(server.baseUrl() + "/data/2.5/weather?appid=" + KEY))
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();

        assertThat(client.send(post, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(405);
    }

    @Test
    void forecastReturnsFortyEntriesByDefault() throws Exception {
        Map<String, Object> body = object(get("/data/2.5/forecast?lat=35.68&lon=139.69&appid=" + KEY));

        assertThat(body).containsEntry("cod", "200").containsEntry("cnt", 40);
        entries(body).hasSize(40);
        entries(body).first().asInstanceOf(InstanceOfAssertFactories.map(String.class, Object.class))
                .containsEntry("dt", 1_767_225_600)
                .containsEntry("dt_txt", "2026-01-01 00:00:00")
                .containsEntry("pop", 0.0)
                .containsKeys("main", "weather", "clouds", "wind", "visibility", "sys");
        assertThat(body.get("city")).asInstanceOf(InstanceOfAssertFactories.map(String.class, Object.class))
                .containsEntry("name", "Tokyo");
    }

    @Test
    void forecastEntryAtNightIsMarkedAsNight() throws Exception {
        Map<String, Object> body = object(get("/data/2.5/forecast?lat=35.68&lon=139.69&appid=" + KEY));

        entries(body).first().asInstanceOf(InstanceOfAssertFactories.map(String.class, Object.class))
                .extractingByKey("sys").isEqualTo(Map.of("pod", "n"));
    }

    @Test
    void forecastEntryAtDayIsMarkedAsDay() throws Exception {
        Map<String, Object> body = object(get("/data/2.5/forecast?lat=35.68&lon=139.69&appid=" + KEY));

        entries(body).element(3).asInstanceOf(InstanceOfAssertFactories.map(String.class, Object.class))
                .extractingByKey("sys").isEqualTo(Map.of("pod", "d"));
    }

    @Test
    void forecastHonoursCnt() throws Exception {
        Map<String, Object> body = object(get("/data/2.5/forecast?lat=51.5&lon=-0.12&cnt=3&units=metric&appid=" + KEY));

        assertThat(body).containsEntry("cnt", 3);
        entries(body).hasSize(3);
        assertThat(body.get("city")).asInstanceOf(InstanceOfAssertFactories.map(String.class, Object.class))
                .containsEntry("name", "London");
        entries(body).first().asInstanceOf(InstanceOfAssertFactories.map(String.class, Object.class))
                .extractingByKey("main").asInstanceOf(InstanceOfAssertFactories.map(String.class, Object.class))
                .containsEntry("temp", 7.2);
    }

    @Test
    void forecastWithBlankCntReturnsFortyEntries() throws Exception {
        Map<String, Object> body = object(get("/data/2.5/forecast?lat=35.68&lon=139.69&cnt=&appid=" + KEY));

        assertThat(body).containsEntry("cnt", 40);
    }

    @Test
    void forecastWithNonNumericCntReturns400() throws Exception {
        assertThat(get("/data/2.5/forecast?lat=1&lon=1&cnt=abc&appid=" + KEY).statusCode()).isEqualTo(400);
    }

    @Test
    void forecastCntBelowOneReturns400() throws Exception {
        assertThat(get("/data/2.5/forecast?lat=1&lon=1&cnt=0&appid=" + KEY).statusCode()).isEqualTo(400);
    }

    @Test
    void forecastCntAboveFortyReturns400() throws Exception {
        assertThat(get("/data/2.5/forecast?lat=1&lon=1&cnt=41&appid=" + KEY).statusCode()).isEqualTo(400);
    }

    @Test
    void directGeocodingMatchesCityAndHonoursLimit() throws Exception {
        HttpResponse<String> response = get("/geo/1.0/direct?q=Tokyo&limit=1&appid=" + KEY);

        assertThat(response.statusCode()).isEqualTo(200);
        array(response).hasSize(1);
        array(response).first().asInstanceOf(InstanceOfAssertFactories.map(String.class, Object.class))
                .containsEntry("name", "Tokyo")
                .containsEntry("country", "JP")
                .containsEntry("state", "Tokyo")
                .containsEntry("lat", 35.6895);
        array(response).first().asInstanceOf(InstanceOfAssertFactories.map(String.class, Object.class))
                .extractingByKey("local_names")
                .asInstanceOf(InstanceOfAssertFactories.map(String.class, Object.class)).containsEntry("ja", "東京");
    }

    @Test
    void directGeocodingIgnoresCountryCodeAndDecodesName() throws Exception {
        ListAssert<Object> list = array(get("/geo/1.0/direct?q=New%20York,US&appid=" + KEY));

        list.hasSize(1);
        list.first().asInstanceOf(InstanceOfAssertFactories.map(String.class, Object.class)).containsEntry("name",
                "New York");
    }

    @Test
    void directGeocodingReturnsEmptyArrayForUnknownName() throws Exception {
        array(get("/geo/1.0/direct?q=Osaka&appid=" + KEY)).isEmpty();
    }

    @Test
    void directGeocodingReturnsEmptyArrayForMissingNameBeforeComma() throws Exception {
        array(get("/geo/1.0/direct?q=,US&appid=" + KEY)).isEmpty();
    }

    @Test
    void reverseGeocodingReturnsNearestCitiesFirst() throws Exception {
        ListAssert<Object> list = array(get("/geo/1.0/reverse?lat=51.5&lon=-0.12&limit=2&appid=" + KEY));

        list.hasSize(2);
        list.first().asInstanceOf(InstanceOfAssertFactories.map(String.class, Object.class))
                .containsEntry("name", "London").containsEntry("state", "England");
    }

    @Test
    void reverseGeocodingDefaultsLimitToFive() throws Exception {
        array(get("/geo/1.0/reverse?lat=0&lon=0&appid=" + KEY)).hasSize(3);
    }

    private HttpResponse<String> get(String pathAndQuery) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(server.baseUrl() + pathAndQuery)).GET().build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private Map<String, Object> object(HttpResponse<String> response) {
        return json.parseJsonObject(response.body());
    }

    private ListAssert<Object> array(HttpResponse<String> response) {
        return assertThat(json.parseJson(response.body())).asInstanceOf(InstanceOfAssertFactories.list(Object.class));
    }

    private static ListAssert<Object> entries(Map<String, Object> body) {
        return assertThat(body.get("list")).asInstanceOf(InstanceOfAssertFactories.list(Object.class));
    }
}
