package io.nncdevel.utcp.examples.owm;

import io.nncdevel.utcp.security.CredentialLocations;
import io.nncdevel.utcp.security.SecureHttpClient;
import io.nncdevel.utcp.security.TrustBoundary;
import io.nncdevel.utcp.spi.DefaultHttpClientFactory;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.StringJoiner;
import org.jspecify.annotations.Nullable;

/**
 * Calls the four OpenWeatherMap free APIs and returns their JSON response bodies unchanged.
 *
 * <p>
 * The command of the cli sample and the MCP server of the mcp sample both use this client, and both receive its
 * settings through the environment variables {@value #API_KEY_ENV} and {@value #BASE_URL_ENV} (see
 * {@link #fromEnvironment(Map)}), never through command-line arguments. Requests go through {@link SecureHttpClient},
 * so the base URL must be HTTPS or loopback HTTP and the API key is not carried across a redirect to another origin.
 * Instances are immutable and thread-safe.
 */
public final class OpenWeatherClient {

    /** The environment variable that holds the API key. */
    public static final String API_KEY_ENV = "OPENWEATHER_API_KEY";

    /** The environment variable that holds the base URL, such as {@code https://api.openweathermap.org}. */
    public static final String BASE_URL_ENV = "OPENWEATHER_BASE_URL";

    private static final String API_KEY_PARAMETER = "appid";
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(30);
    private static final int STATUS_CLASS_DIVISOR = 100;
    private static final int SUCCESS_CLASS = 2;

    /** The longest response body read, in bytes; the library caps HTTP responses at the same 16 MiB. */
    private static final int MAX_BODY_SIZE = 16 * 1024 * 1024;

    private final SecureHttpClient http;
    private final String baseUrl;
    private final String apiKey;

    /**
     * Creates a client.
     *
     * @param baseUrl the base URL of the API without a trailing slash; must be HTTPS, or HTTP to a loopback host
     * @param apiKey the API key; must not be blank
     * @throws IllegalArgumentException if the API key is blank
     * @throws io.nncdevel.utcp.exception.UtcpSecurityException if the base URL is not allowed by the trust boundary
     */
    public OpenWeatherClient(String baseUrl, String apiKey) {
        Objects.requireNonNull(baseUrl, "baseUrl");
        Objects.requireNonNull(apiKey, "apiKey");
        if (apiKey.isBlank()) {
            throw new IllegalArgumentException("The API key must not be blank");
        }
        TrustBoundary.requireAllowedUrl(baseUrl, TrustBoundary.Transport.HTTP, "OpenWeatherMap base URL");
        this.baseUrl = withoutTrailingSlash(baseUrl);
        this.apiKey = apiKey;
        this.http = SecureHttpClient.create(DefaultHttpClientFactory.create());
    }

    /**
     * Creates a client from {@value #API_KEY_ENV} and {@value #BASE_URL_ENV}.
     *
     * @param environment the environment variables, such as {@link System#getenv()}
     * @return the client
     * @throws IllegalArgumentException if a variable is missing or blank
     * @throws io.nncdevel.utcp.exception.UtcpSecurityException if the base URL is not allowed by the trust boundary
     */
    public static OpenWeatherClient fromEnvironment(Map<String, String> environment) {
        return new OpenWeatherClient(require(environment, BASE_URL_ENV), require(environment, API_KEY_ENV));
    }

    /**
     * Gets the current weather ({@code /data/2.5/weather}).
     *
     * @param lat the latitude
     * @param lon the longitude
     * @param units {@code standard}, {@code metric} or {@code imperial}, or {@code null} for the API default
     *     ({@code standard})
     * @return the JSON response body
     * @throws OpenWeatherApiException if the API answers with a status other than 2xx
     * @throws UncheckedIOException if the request cannot be sent or the response is longer than 16 MiB
     */
    public String currentWeather(String lat, String lon, @Nullable String units) {
        return get("/data/2.5/weather", "lat", lat, "lon", lon, "units", units);
    }

    /**
     * Gets the 5 day / 3 hour forecast ({@code /data/2.5/forecast}).
     *
     * @param lat the latitude
     * @param lon the longitude
     * @param units {@code standard}, {@code metric} or {@code imperial}, or {@code null} for the API default
     *     ({@code standard})
     * @param count the number of 3 hour steps, or {@code null} for all of them
     * @return the JSON response body
     * @throws OpenWeatherApiException if the API answers with a status other than 2xx
     * @throws UncheckedIOException if the request cannot be sent or the response is longer than 16 MiB
     */
    public String forecast(String lat, String lon, @Nullable String units, @Nullable String count) {
        return get("/data/2.5/forecast", "lat", lat, "lon", lon, "units", units, "cnt", count);
    }

    /**
     * Finds places by name ({@code /geo/1.0/direct}).
     *
     * @param query the city name, optionally followed by a state code and a country code, separated by commas
     * @param limit the maximum number of places, or {@code null} for the API default
     * @return the JSON response body, an array
     * @throws OpenWeatherApiException if the API answers with a status other than 2xx
     * @throws UncheckedIOException if the request cannot be sent or the response is longer than 16 MiB
     */
    public String directGeocoding(String query, @Nullable String limit) {
        return get("/geo/1.0/direct", "q", query, "limit", limit);
    }

    /**
     * Finds places near coordinates ({@code /geo/1.0/reverse}).
     *
     * @param lat the latitude
     * @param lon the longitude
     * @param limit the maximum number of places, or {@code null} for the API default
     * @return the JSON response body, an array
     * @throws OpenWeatherApiException if the API answers with a status other than 2xx
     * @throws UncheckedIOException if the request cannot be sent or the response is longer than 16 MiB
     */
    public String reverseGeocoding(String lat, String lon, @Nullable String limit) {
        return get("/geo/1.0/reverse", "lat", lat, "lon", lon, "limit", limit);
    }

    /** Sends a GET request; a parameter whose value is {@code null} is left out. */
    private String get(String path, @Nullable String... namesAndValues) {
        Map<String, String> query = new LinkedHashMap<>();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            String name = Objects.requireNonNull(namesAndValues[i]);
            String value = namesAndValues[i + 1];
            if (value != null) {
                query.put(name, value);
            }
        }
        query.put(API_KEY_PARAMETER, apiKey);
        StringJoiner encoded = new StringJoiner("&");
        query.forEach((name, value) -> encoded.add(encode(name) + "=" + encode(value)));
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + path + "?" + encoded))
                .timeout(REQUEST_TIMEOUT)
                .header("Accept", "application/json")
                .GET()
                .build();
        HttpResponse<InputStream> response = send(request, path);
        String body = readBody(response, path);
        // Compares the status class, not a 200..299 range: the JDK client never hands a 1xx response to the caller,
        // so a lower bound would be a branch no response can take.
        if (response.statusCode() / STATUS_CLASS_DIVISOR != SUCCESS_CLASS) {
            throw new OpenWeatherApiException(response.statusCode(), body);
        }
        return body;
    }

    /**
     * Reads at most {@value #MAX_BODY_SIZE} bytes of the body; reading it whole into a string, as
     * {@code BodyHandlers.ofString} does, would let a server make the client buffer any amount.
     */
    private static String readBody(HttpResponse<InputStream> response, String path) {
        byte[] bytes;
        try (InputStream in = response.body()) {
            bytes = in.readNBytes(MAX_BODY_SIZE + 1);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read the response of OpenWeatherMap " + path + ": "
                    + e.getMessage(), e);
        }
        if (bytes.length > MAX_BODY_SIZE) {
            String message = "The response of OpenWeatherMap " + path + " is longer than " + MAX_BODY_SIZE + " bytes";
            throw new UncheckedIOException(message, new IOException(message));
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private HttpResponse<InputStream> send(HttpRequest request, String path) {
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofInputStream(),
                    new CredentialLocations(Set.of(), Set.of(API_KEY_PARAMETER)), "OpenWeatherMap " + path);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot call OpenWeatherMap " + path + ": " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while calling OpenWeatherMap " + path, e);
        }
    }

    private static String withoutTrailingSlash(String url) {
        if (url.endsWith("/")) {
            return url.substring(0, url.length() - 1);
        }
        return url;
    }

    private static String encode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8);
    }

    private static String require(Map<String, String> environment, String name) {
        String value = environment.get(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("The environment variable " + name + " is not set");
        }
        return value;
    }
}
