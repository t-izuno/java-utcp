package io.nncdevel.utcp.examples.weather;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * The weather at one place, as the samples print it. Temperatures are in degrees Celsius.
 *
 * @param place the place name
 * @param country the ISO 3166 country code, or an empty string when unknown
 * @param lat the latitude
 * @param lon the longitude
 * @param description the current weather, such as {@code clear sky}
 * @param temperature the current temperature
 * @param humidity the current relative humidity in percent
 * @param forecast the forecast in 3 hour steps, earliest first
 */
public record WeatherReport(String place, String country, double lat, double lon, String description,
        double temperature, int humidity, List<ForecastStep> forecast) {

    /**
     * Validates and copies the components.
     *
     * @throws NullPointerException if a reference component is {@code null}
     */
    public WeatherReport {
        Objects.requireNonNull(place, "place");
        Objects.requireNonNull(country, "country");
        Objects.requireNonNull(description, "description");
        forecast = List.copyOf(forecast);
    }

    /**
     * One step of the forecast.
     *
     * @param time the time of the step in UTC, as OpenWeatherMap writes it ({@code yyyy-MM-dd HH:mm:ss})
     * @param description the expected weather
     * @param temperature the expected temperature
     */
    public record ForecastStep(String time, String description, double temperature) {

        /**
         * Validates the components.
         *
         * @throws NullPointerException if {@code time} or {@code description} is {@code null}
         */
        public ForecastStep {
            Objects.requireNonNull(time, "time");
            Objects.requireNonNull(description, "description");
        }
    }

    /**
     * Formats the report as lines of text for the console.
     *
     * @return the text, with a line per forecast step
     */
    public String format() {
        StringBuilder text = new StringBuilder();
        text.append(place);
        if (!country.isEmpty()) {
            text.append(", ").append(country);
        }
        text.append(String.format(Locale.ROOT, " (%.4f, %.4f)%n", lat, lon));
        text.append(String.format(Locale.ROOT, "Now: %s, %.1f C, humidity %d%%%n", description, temperature,
                humidity));
        for (ForecastStep step : forecast) {
            text.append(String.format(Locale.ROOT, "%s UTC: %s, %.1f C%n", step.time(), step.description(), step
                    .temperature()));
        }
        return text.toString();
    }
}
