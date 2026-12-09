package io.nncdevel.utcp.examples.weather;

import io.nncdevel.utcp.client.UtcpClient;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Looks up the weather through the four OpenWeatherMap tools that every sample registers: {@code direct_geocoding},
 * {@code reverse_geocoding}, {@code current_weather} and {@code forecast}.
 *
 * <p>
 * The tools differ between the samples only in their name prefix, such as {@code openweather.} for the manual, OpenAPI
 * and cli samples and {@code openweather.weather.} for the mcp sample, where the MCP server name is part of the tool
 * name. Each tool returns the JSON of the OpenWeatherMap API as plain maps and lists. Coordinates are looked up by
 * place name with direct geocoding (OpenWeatherMap deprecates looking up weather by city name), and a place name by
 * coordinates with reverse geocoding.
 */
public final class WeatherLookup {

    /** The number of 3 hour forecast steps in a report, covering 24 hours. */
    public static final int FORECAST_STEPS = 8;

    private static final String UNITS = "metric";
    private static final int MAX_RESULT_TEXT = 300;

    private final UtcpClient client;
    private final String toolPrefix;

    /**
     * Creates a lookup over registered tools.
     *
     * @param client the client the tools are registered with
     * @param toolPrefix the part of the tool names before {@code direct_geocoding} and the others, including the
     *     trailing dot
     */
    public WeatherLookup(UtcpClient client, String toolPrefix) {
        this.client = Objects.requireNonNull(client, "client");
        this.toolPrefix = Objects.requireNonNull(toolPrefix, "toolPrefix");
    }

    /**
     * Looks up the weather at the best match for a place name.
     *
     * @param placeName the city name, optionally followed by a state code (US only) and a country code, separated by
     *     commas, such as {@code London,GB}
     * @return the report
     * @throws IllegalArgumentException if no place matches the name
     * @throws IllegalStateException if a tool returns something other than the OpenWeatherMap JSON, such as an error
     *     message
     */
    public WeatherReport byPlaceName(String placeName) {
        Map<?, ?> place = firstPlace(call("direct_geocoding", Map.of("q", placeName, "limit", 1)),
                "No place matches '" + placeName + "'");
        return report(place, number(place, "lat"), number(place, "lon"));
    }

    /**
     * Looks up the weather at coordinates, named after the nearest place.
     *
     * @param lat the latitude
     * @param lon the longitude
     * @return the report
     * @throws IllegalArgumentException if no place is near the coordinates
     * @throws IllegalStateException if a tool returns something other than the OpenWeatherMap JSON
     */
    public WeatherReport byCoordinates(double lat, double lon) {
        Map<?, ?> place = firstPlace(call("reverse_geocoding", Map.of("lat", lat, "lon", lon, "limit", 1)),
                "No place is near " + lat + ", " + lon);
        return report(place, lat, lon);
    }

    private WeatherReport report(Map<?, ?> place, double lat, double lon) {
        String toolName = "current_weather";
        Map<?, ?> current = object(call(toolName, Map.of("lat", lat, "lon", lon, "units", UNITS)), toolName);
        Map<?, ?> measurements = object(current.get("main"), toolName);
        Map<?, ?> forecast = object(call("forecast", Map.of("lat", lat, "lon", lon, "units", UNITS, "cnt",
                FORECAST_STEPS)), "forecast");
        List<WeatherReport.ForecastStep> steps = new ArrayList<>();
        for (Object entry : list(forecast.get("list"), "forecast")) {
            Map<?, ?> step = object(entry, "forecast");
            steps.add(new WeatherReport.ForecastStep(text(step, "dt_txt"), description(step), number(object(step.get(
                    "main"), "forecast"), "temp")));
        }
        return new WeatherReport(text(place, "name"), Objects.toString(place.get("country"), ""), lat, lon,
                description(current), number(measurements, "temp"), (int) number(measurements,
                        "humidity"),
                steps);
    }

    private @Nullable Object call(String tool, Map<String, ?> arguments) {
        return client.callTool(toolPrefix + tool, arguments);
    }

    private static Map<?, ?> firstPlace(@Nullable Object result, String notFound) {
        List<?> places = list(result, "geocoding");
        if (places.isEmpty()) {
            throw new IllegalArgumentException(notFound);
        }
        return object(places.get(0), "geocoding");
    }

    /** Returns the first weather condition of a current weather result or forecast step. */
    private static String description(Map<?, ?> conditionsHolder) {
        List<?> conditions = list(conditionsHolder.get("weather"), "weather");
        if (conditions.isEmpty()) {
            return "";
        }
        return text(object(conditions.get(0), "weather"), "description");
    }

    private static Map<?, ?> object(@Nullable Object value, String what) {
        if (value instanceof Map<?, ?> map) {
            return map;
        }
        throw unexpected(value, what);
    }

    private static List<?> list(@Nullable Object value, String what) {
        if (value instanceof List<?> list) {
            return list;
        }
        throw unexpected(value, what);
    }

    private static double number(Map<?, ?> map, String key) {
        if (map.get(key) instanceof Number number) {
            return number.doubleValue();
        }
        throw unexpected(map.get(key), key);
    }

    private static String text(Map<?, ?> map, String key) {
        if (map.get(key) instanceof String text) {
            return text;
        }
        throw unexpected(map.get(key), key);
    }

    private static IllegalStateException unexpected(@Nullable Object value, String what) {
        String shown = String.valueOf(value);
        if (shown.length() > MAX_RESULT_TEXT) {
            shown = shown.substring(0, MAX_RESULT_TEXT) + "...";
        }
        return new IllegalStateException("Unexpected " + what + " result: " + shown);
    }
}
