package io.nncdevel.utcp.examples.stub;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.nncdevel.utcp.json.JacksonJsonCodec;
import io.nncdevel.utcp.json.JsonCodec;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.jspecify.annotations.Nullable;

/**
 * A loopback stub that imitates the four OpenWeatherMap free APIs used by the samples: current weather
 * ({@code /data/2.5/weather}), the 5 day / 3 hour forecast ({@code /data/2.5/forecast}), direct geocoding
 * ({@code /geo/1.0/direct}) and reverse geocoding ({@code /geo/1.0/reverse}).
 *
 * <p>
 * The server listens on {@code 127.0.0.1} at an ephemeral port, so tests and samples need neither an API key nor
 * network access. Responses are deterministic. Only three sample cities are known (Tokyo, London and New York). A
 * weather request is answered with the nearest of them, and geocoding matches them by name or by distance.
 *
 * <p>
 * The response shapes follow the official documentation. The following points are not officially documented and are the
 * stub's own choice:
 * <ul>
 * <li>The body of a 401 response ({@code {"cod":401,"message":"Invalid API key."}}) and of a 400 response.</li>
 * <li>The {@code lang} parameter is accepted and ignored; descriptions are always in English.</li>
 * <li>Parameter ranges are validated: {@code cnt} is 1 to 40, {@code limit} is 1 to 5, and {@code units} is
 * {@code standard}, {@code metric} or {@code imperial}.</li>
 * </ul>
 *
 * <p>
 * Every request that reaches the server is recorded, including rejected ones, so that tests can assert on the query
 * parameters that were sent. The recorded list is thread-safe because the server handles requests on virtual threads.
 */
public final class OpenWeatherStubServer implements AutoCloseable {

    private static final String LOOPBACK_ADDRESS = "127.0.0.1";
    private static final byte[] LOOPBACK_BYTES = {127, 0, 0, 1};
    private static final String WEATHER_PATH = "/data/2.5/weather";
    private static final String FORECAST_PATH = "/data/2.5/forecast";
    private static final String DIRECT_PATH = "/geo/1.0/direct";
    private static final String REVERSE_PATH = "/geo/1.0/reverse";
    private static final Set<String> KNOWN_PATHS = Set.of(WEATHER_PATH, FORECAST_PATH, DIRECT_PATH, REVERSE_PATH);
    private static final Set<String> UNITS = Set.of("standard", "metric", "imperial");

    private static final int STATUS_OK = 200;
    private static final int STATUS_BAD_REQUEST = 400;
    private static final int STATUS_UNAUTHORIZED = 401;
    private static final int STATUS_NOT_FOUND = 404;
    private static final int STATUS_METHOD_NOT_ALLOWED = 405;

    /** The first observation time of every sample series, 2026-01-01T00:00:00Z in epoch seconds. */
    private static final long BASE_EPOCH = 1_767_225_600L;
    private static final long FORECAST_STEP_SECONDS = 3 * 3_600L;
    private static final long SUN_OFFSET_SECONDS = 21_600L;
    private static final int FORECAST_MAX_ENTRIES = 40;
    private static final int FORECAST_DEFAULT_ENTRIES = FORECAST_MAX_ENTRIES;
    private static final int GEOCODING_MAX_LIMIT = 5;
    private static final int GEOCODING_DEFAULT_LIMIT = GEOCODING_MAX_LIMIT;
    private static final double LATITUDE_BOUND = 90.0;
    private static final double LONGITUDE_BOUND = 180.0;

    private static final int SAMPLE_CLOUDS_PERCENT = 20;
    private static final int SAMPLE_VISIBILITY_METERS = 10_000;
    private static final int SAMPLE_WIND_DEGREES = 230;
    private static final double GUST_FACTOR = 1.5;
    private static final double MPS_TO_MPH = 2.236936;
    private static final int SAMPLE_PRESSURE_GROUND_OFFSET = 5;
    private static final int SAMPLE_POPULATION = 1_000_000;
    private static final int SAMPLE_SYS_TYPE = 2;
    private static final int SAMPLE_SYS_ID = 2_019_346;
    private static final double FEELS_LIKE_OFFSET_CELSIUS = 1.0;
    private static final double MIN_MAX_OFFSET_CELSIUS = 1.0;
    private static final double FORECAST_SWING_CELSIUS = 0.5;
    private static final int FORECAST_SWING_PERIOD = 8;
    private static final int FORECAST_POP_PERIOD = 5;
    private static final double FORECAST_POP_STEP = 0.1;
    private static final int DAY_START_HOUR = 6;
    private static final int DAY_END_HOUR = 18;
    private static final int HOURS_PER_DAY = 24;
    private static final int HOUR_STEP = 3;
    private static final double KELVIN_OFFSET = 273.15;
    private static final double FAHRENHEIT_PER_CELSIUS = 9.0 / 5.0;
    private static final double FAHRENHEIT_OFFSET = 32.0;
    private static final double ROUNDING_SCALE = 100.0;

    private static final DateTimeFormatter DT_TEXT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
            .withZone(ZoneOffset.UTC);

    private static final List<City> CITIES = List.of(
            new City("Tokyo", "東京", "JP", "Tokyo", 35.6895, 139.6917, 32_400, 1_850_147,
                    18.5, 60, 1015, 3.6, 800, "Clear", "clear sky", "01d"),
            new City("London", "ロンドン", "GB", "England", 51.5085, -0.1257, 0, 2_643_743,
                    9.2, 81, 1008, 5.1, 803, "Clouds", "broken clouds", "04d"),
            new City("New York", "ニューヨーク", "US", "New York", 40.7128, -74.0060, -18_000, 5_128_581,
                    4.8, 55, 1021, 2.4, 500, "Rain", "light rain", "10d"));

    private final byte[] apiKey;
    private final JsonCodec json;
    private final CopyOnWriteArrayList<RecordedRequest> requests = new CopyOnWriteArrayList<>();
    private @Nullable Running running;
    private boolean closed;

    /**
     * Creates a stub that accepts the given API key and writes JSON with the default Jackson codec. The server is not
     * started until {@link #start()} is called.
     *
     * @param apiKey the API key that requests must pass as {@code appid}; must not be blank
     * @throws NullPointerException if the API key is {@code null}
     * @throws IllegalArgumentException if the API key is blank
     */
    public OpenWeatherStubServer(String apiKey) {
        this(apiKey, JacksonJsonCodec.create());
    }

    /**
     * Creates a stub that accepts the given API key and writes its response bodies with the given JSON codec. The
     * server is not started until {@link #start()} is called.
     *
     * @param apiKey the API key that requests must pass as {@code appid}; must not be blank
     * @param json the codec that writes the response bodies; must not be {@code null}
     * @throws NullPointerException if the API key or the codec is {@code null}
     * @throws IllegalArgumentException if the API key is blank
     */
    public OpenWeatherStubServer(String apiKey, JsonCodec json) {
        Objects.requireNonNull(apiKey, "apiKey");
        if (apiKey.isBlank()) {
            throw new IllegalArgumentException("The API key must not be blank");
        }
        this.apiKey = apiKey.getBytes(StandardCharsets.UTF_8);
        this.json = Objects.requireNonNull(json, "json");
    }

    /**
     * Starts the server on {@code 127.0.0.1} at an ephemeral port.
     *
     * @throws IllegalStateException if the server has already been started
     * @throws UncheckedIOException if the socket cannot be bound
     */
    public synchronized void start() {
        if (running != null) {
            throw new IllegalStateException("The stub server has already been started");
        }
        try {
            HttpServer created = HttpServer.create(
                    new InetSocketAddress(loopbackAddress(), 0), 0);
            ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor();
            created.setExecutor(pool);
            created.createContext("/", this::handle);
            created.start();
            running = new Running(created, pool);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to start the OpenWeatherMap stub server", e);
        }
    }

    /**
     * Returns the base URL of the started server, without a trailing slash, such as {@code http://127.0.0.1:50000}.
     *
     * @return the base URL, which remains valid after {@link #close()}
     * @throws IllegalStateException if the server has not been started
     */
    public String baseUrl() {
        Running started = running;
        if (started == null) {
            throw new IllegalStateException("The stub server has not been started");
        }
        return "http://" + LOOPBACK_ADDRESS + ":" + started.server().getAddress().getPort();
    }

    /**
     * Returns the requests received so far, in arrival order.
     *
     * @return a snapshot of the recorded requests
     */
    public List<RecordedRequest> requests() {
        return List.copyOf(requests);
    }

    /**
     * Stops the server and waits for the requests in progress to finish. Calling this method more than once has no
     * further effect.
     */
    @Override
    public synchronized void close() {
        Running started = running;
        if (started == null || closed) {
            return;
        }
        closed = true;
        started.server().stop(0);
        started.executor().close();
    }

    /**
     * A request that reached the stub, with its path and decoded query parameters.
     *
     * @param path the request path, such as {@code /data/2.5/weather}
     * @param query the decoded query parameters, keyed by name; a name may carry several values
     */
    public record RecordedRequest(String path, Map<String, List<String>> query) {

        /**
         * Copies the query so that the record does not share its lists with the caller.
         *
         * @param path the request path, stored as given
         * @param query the query to copy; must not be {@code null}
         */
        public RecordedRequest {
            Map<String, List<String>> copy = new LinkedHashMap<>();
            query.forEach((name, values) -> copy.put(name, List.copyOf(values)));
            query = Map.copyOf(copy);
        }

        /**
         * Returns the first value of a query parameter.
         *
         * @param name the parameter name
         * @return the first value, or empty if the parameter was not sent
         */
        public Optional<String> parameter(String name) {
            return first(query, name);
        }
    }

    /**
     * Returns the loopback address built from literal bytes, so that no name lookup takes place.
     *
     * @return the address {@code 127.0.0.1}
     * @throws UnknownHostException if the address length is invalid
     */
    private static InetAddress loopbackAddress() throws UnknownHostException {
        return InetAddress.getByAddress(LOOPBACK_BYTES);
    }

    private void handle(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        Map<String, List<String>> query = parseQuery(exchange.getRequestURI().getRawQuery());
        requests.add(new RecordedRequest(path, query));

        Response response = respond(exchange.getRequestMethod(), path, query);
        byte[] body = json.writeJson(response.body()).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(response.status(), body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    private Response respond(String method, String path, Map<String, List<String>> query) {
        try {
            return dispatch(method, path, query);
        } catch (ApiException e) {
            return new Response(e.status(), map("cod", e.status(), "message", e.reason()));
        }
    }

    private Response dispatch(String method, String path, Map<String, List<String>> query) {
        if (!KNOWN_PATHS.contains(path)) {
            throw new ApiException(STATUS_NOT_FOUND, "Not Found");
        }
        if (!"GET".equals(method)) {
            throw new ApiException(STATUS_METHOD_NOT_ALLOWED, "Method Not Allowed");
        }
        if (!isAuthorized(query)) {
            throw new ApiException(STATUS_UNAUTHORIZED, "Invalid API key.");
        }
        Object body = switch (path) {
            case WEATHER_PATH -> currentWeather(query);
            case FORECAST_PATH -> forecast(query);
            case DIRECT_PATH -> directGeocoding(query);
            default -> reverseGeocoding(query);
        };
        return new Response(STATUS_OK, body);
    }

    private boolean isAuthorized(Map<String, List<String>> query) {
        return first(query, "appid")
                .map(candidate -> MessageDigest.isEqual(apiKey, candidate.getBytes(StandardCharsets.UTF_8)))
                .orElse(false);
    }

    private static Map<String, Object> currentWeather(Map<String, List<String>> query) {
        double lat = requireCoordinate(query, "lat", LATITUDE_BOUND);
        double lon = requireCoordinate(query, "lon", LONGITUDE_BOUND);
        String units = units(query);
        City city = nearest(lat, lon);
        return map(
                "coord", map("lon", city.lon(), "lat", city.lat()),
                "weather", List.of(weatherEntry(city)),
                "base", "stations",
                "main", map(
                        "temp", temperature(city.tempC(), units),
                        "feels_like", temperature(city.tempC() - FEELS_LIKE_OFFSET_CELSIUS, units),
                        "temp_min", temperature(city.tempC() - MIN_MAX_OFFSET_CELSIUS, units),
                        "temp_max", temperature(city.tempC() + MIN_MAX_OFFSET_CELSIUS, units),
                        "pressure", city.pressure(),
                        "humidity", city.humidity(),
                        "sea_level", city.pressure(),
                        "grnd_level", city.pressure() - SAMPLE_PRESSURE_GROUND_OFFSET),
                "visibility", SAMPLE_VISIBILITY_METERS,
                "wind", windEntry(city, units),
                "clouds", map("all", SAMPLE_CLOUDS_PERCENT),
                "dt", BASE_EPOCH,
                "sys", map(
                        "type", SAMPLE_SYS_TYPE,
                        "id", SAMPLE_SYS_ID,
                        "country", city.country(),
                        "sunrise", BASE_EPOCH - SUN_OFFSET_SECONDS,
                        "sunset", BASE_EPOCH + SUN_OFFSET_SECONDS),
                "timezone", city.timezoneOffset(),
                "id", city.id(),
                "name", city.name(),
                "cod", STATUS_OK);
    }

    private static Map<String, Object> forecast(Map<String, List<String>> query) {
        double lat = requireCoordinate(query, "lat", LATITUDE_BOUND);
        double lon = requireCoordinate(query, "lon", LONGITUDE_BOUND);
        String units = units(query);
        int count = optionalInt(query, "cnt", FORECAST_DEFAULT_ENTRIES, 1, FORECAST_MAX_ENTRIES);
        City city = nearest(lat, lon);

        List<Object> entries = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            entries.add(forecastEntry(city, index, units));
        }
        return map(
                "cod", String.valueOf(STATUS_OK),
                "message", 0,
                "cnt", entries.size(),
                "list", entries,
                "city", map(
                        "id", city.id(),
                        "name", city.name(),
                        "coord", map("lat", city.lat(), "lon", city.lon()),
                        "country", city.country(),
                        "population", SAMPLE_POPULATION,
                        "timezone", city.timezoneOffset(),
                        "sunrise", BASE_EPOCH - SUN_OFFSET_SECONDS,
                        "sunset", BASE_EPOCH + SUN_OFFSET_SECONDS));
    }

    private static Map<String, Object> forecastEntry(City city, int index, String units) {
        long dt = BASE_EPOCH + index * FORECAST_STEP_SECONDS;
        double tempC = city.tempC()
                + ((index % FORECAST_SWING_PERIOD) - FORECAST_SWING_PERIOD / 2) * FORECAST_SWING_CELSIUS;
        int utcHour = (int) ((index * (long) HOUR_STEP) % HOURS_PER_DAY);
        boolean daytime = utcHour >= DAY_START_HOUR && utcHour < DAY_END_HOUR;
        return map(
                "dt", dt,
                "main", map(
                        "temp", temperature(tempC, units),
                        "feels_like", temperature(tempC - FEELS_LIKE_OFFSET_CELSIUS, units),
                        "temp_min", temperature(tempC - FORECAST_SWING_CELSIUS, units),
                        "temp_max", temperature(tempC + FORECAST_SWING_CELSIUS, units),
                        "pressure", city.pressure(),
                        "sea_level", city.pressure(),
                        "grnd_level", city.pressure() - SAMPLE_PRESSURE_GROUND_OFFSET,
                        "humidity", city.humidity(),
                        "temp_kf", 0),
                "weather", List.of(weatherEntry(city)),
                "clouds", map("all", SAMPLE_CLOUDS_PERCENT),
                "wind", windEntry(city, units),
                "visibility", SAMPLE_VISIBILITY_METERS,
                "pop", (index % FORECAST_POP_PERIOD) * FORECAST_POP_STEP,
                "sys", map("pod", partOfDay(daytime)),
                "dt_txt", DT_TEXT.format(Instant.ofEpochSecond(dt)));
    }

    private static List<Map<String, Object>> directGeocoding(Map<String, List<String>> query) {
        String text = requireText(query, "q");
        int limit = optionalInt(query, "limit", GEOCODING_DEFAULT_LIMIT, 1, GEOCODING_MAX_LIMIT);
        String name = beforeComma(text).trim();
        return CITIES.stream()
                .filter(city -> city.name().equalsIgnoreCase(name) || city.jaName().equals(name))
                .limit(limit)
                .map(OpenWeatherStubServer::geoEntry)
                .toList();
    }

    /** Returns the {@code sys.pod} value of a forecast step: {@code d} for day, {@code n} for night. */
    private static String partOfDay(boolean daytime) {
        if (daytime) {
            return "d";
        }
        return "n";
    }

    /** Returns the city name part of a geocoding query such as {@code London,GB}. */
    private static String beforeComma(String text) {
        int comma = text.indexOf(',');
        if (comma < 0) {
            return text;
        }
        return text.substring(0, comma);
    }

    private static List<Map<String, Object>> reverseGeocoding(Map<String, List<String>> query) {
        double lat = requireCoordinate(query, "lat", LATITUDE_BOUND);
        double lon = requireCoordinate(query, "lon", LONGITUDE_BOUND);
        int limit = optionalInt(query, "limit", GEOCODING_DEFAULT_LIMIT, 1, GEOCODING_MAX_LIMIT);
        return CITIES.stream()
                .sorted(byDistanceTo(lat, lon))
                .limit(limit)
                .map(OpenWeatherStubServer::geoEntry)
                .toList();
    }

    private static Map<String, Object> geoEntry(City city) {
        return map(
                "name", city.name(),
                "local_names", map("en", city.name(), "ja", city.jaName()),
                "lat", city.lat(),
                "lon", city.lon(),
                "country", city.country(),
                "state", city.state());
    }

    private static Map<String, Object> weatherEntry(City city) {
        return map(
                "id", city.weatherId(),
                "main", city.main(),
                "description", city.description(),
                "icon", city.icon());
    }

    private static Map<String, Object> windEntry(City city, String units) {
        return map(
                "speed", windSpeed(city.windMs(), units),
                "deg", SAMPLE_WIND_DEGREES,
                "gust", windSpeed(city.windMs() * GUST_FACTOR, units));
    }

    private static City nearest(double lat, double lon) {
        return CITIES.stream()
                .min(byDistanceTo(lat, lon))
                .orElseThrow();
    }

    private static Comparator<City> byDistanceTo(double lat, double lon) {
        return Comparator.comparingDouble(city -> {
            double dLat = city.lat() - lat;
            double dLon = city.lon() - lon;
            return dLat * dLat + dLon * dLon;
        });
    }

    private static double temperature(double celsius, String units) {
        return switch (units) {
            case "metric" -> round2(celsius);
            case "imperial" -> round2(celsius * FAHRENHEIT_PER_CELSIUS + FAHRENHEIT_OFFSET);
            default -> round2(celsius + KELVIN_OFFSET);
        };
    }

    private static double windSpeed(double metersPerSecond, String units) {
        if ("imperial".equals(units)) {
            return round2(metersPerSecond * MPS_TO_MPH);
        }
        return round2(metersPerSecond);
    }

    private static double round2(double value) {
        return Math.round(value * ROUNDING_SCALE) / ROUNDING_SCALE;
    }

    private static String units(Map<String, List<String>> query) {
        String units = first(query, "units").orElse("standard");
        if (!UNITS.contains(units)) {
            throw new ApiException(STATUS_BAD_REQUEST, "Invalid parameter: units");
        }
        return units;
    }

    private static double requireCoordinate(Map<String, List<String>> query, String name, double bound) {
        String raw = requireText(query, name);
        double value;
        try {
            value = Double.parseDouble(raw);
        } catch (NumberFormatException e) {
            throw new ApiException(STATUS_BAD_REQUEST, "Invalid parameter: " + name);
        }
        if (!Double.isFinite(value) || Math.abs(value) > bound) {
            throw new ApiException(STATUS_BAD_REQUEST, "Invalid parameter: " + name);
        }
        return value;
    }

    private static String requireText(Map<String, List<String>> query, String name) {
        return first(query, name)
                .filter(value -> !value.isBlank())
                .orElseThrow(() -> new ApiException(STATUS_BAD_REQUEST, "Missing required parameter: " + name));
    }

    private static int optionalInt(Map<String, List<String>> query, String name, int defaultValue, int min, int max) {
        Optional<String> raw = first(query, name).filter(value -> !value.isBlank());
        if (raw.isEmpty()) {
            return defaultValue;
        }
        int value;
        try {
            value = Integer.parseInt(raw.get());
        } catch (NumberFormatException e) {
            throw new ApiException(STATUS_BAD_REQUEST, "Invalid parameter: " + name);
        }
        if (value < min || value > max) {
            throw new ApiException(STATUS_BAD_REQUEST, "Invalid parameter: " + name);
        }
        return value;
    }

    private static Optional<String> first(Map<String, List<String>> query, String name) {
        // addPair never stores an empty list, so a present list always has a first value.
        return Optional.ofNullable(query.get(name)).map(List::getFirst);
    }

    private static Map<String, List<String>> parseQuery(@Nullable String rawQuery) {
        Map<String, List<String>> result = new LinkedHashMap<>();
        if (rawQuery == null) {
            return result;
        }
        // Scans with indexOf rather than a regular expression; an empty pair, as in "a=1&&b=2" or the whole of an
        // empty query, is skipped.
        int start = 0;
        while (start <= rawQuery.length()) {
            int end = rawQuery.indexOf('&', start);
            if (end < 0) {
                end = rawQuery.length();
            }
            addPair(result, rawQuery.substring(start, end));
            start = end + 1;
        }
        return result;
    }

    /** Adds one {@code name=value} pair; a pair without {@code =} has an empty value. */
    private static void addPair(Map<String, List<String>> result, String pair) {
        if (pair.isEmpty()) {
            return;
        }
        int equals = pair.indexOf('=');
        String name = decode(pair);
        String value = "";
        if (equals >= 0) {
            name = decode(pair.substring(0, equals));
            value = decode(pair.substring(equals + 1));
        }
        result.computeIfAbsent(name, key -> new ArrayList<>()).add(value);
    }

    private static String decode(String text) {
        return URLDecoder.decode(text, StandardCharsets.UTF_8);
    }

    private static Map<String, Object> map(Object... keyValues) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            result.put((String) keyValues[i], keyValues[i + 1]);
        }
        return result;
    }

    /** The started server and the executor that runs its handlers, which are always started and stopped together. */
    private record Running(HttpServer server, ExecutorService executor) {
    }

    private record City(
            String name,
            String jaName,
            String country,
            String state,
            double lat,
            double lon,
            int timezoneOffset,
            long id,
            double tempC,
            int humidity,
            int pressure,
            double windMs,
            int weatherId,
            String main,
            String description,
            String icon) {
    }

    private record Response(int status, Object body) {
    }

    /**
     * An error that is answered with an HTTP status and an error body instead of a normal response.
     */
    private static final class ApiException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        private final int status;
        private final String reason;

        /**
         * Creates an error with the HTTP status to answer with.
         *
         * @param status the HTTP status code
         * @param reason the message placed in the error body; must not be {@code null}
         */
        ApiException(int status, String reason) {
            super(reason);
            this.status = status;
            this.reason = reason;
        }

        /**
         * Returns the message placed in the error body.
         *
         * @return the message, never {@code null}
         */
        String reason() {
            return reason;
        }

        /**
         * Returns the HTTP status code to answer with.
         *
         * @return the HTTP status code
         */
        int status() {
            return status;
        }
    }
}
