package io.nncdevel.utcp.examples.weather;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class WeatherReportTest {

    @Test
    void formatWritesOneLinePerForecastStep() {
        var report = new WeatherReport("London", "GB", 51.5085, -0.1257, "broken clouds", 9.2, 81, List.of(
                new WeatherReport.ForecastStep("2026-01-01 00:00:00", "broken clouds", 7.2)));

        assertThat(report.format().lines()).containsExactly(
                "London, GB (51.5085, -0.1257)",
                "Now: broken clouds, 9.2 C, humidity 81%",
                "2026-01-01 00:00:00 UTC: broken clouds, 7.2 C");
    }

    @Test
    void formatLeavesOutAnUnknownCountry() {
        var report = new WeatherReport("Somewhere", "", 1, 2, "clear sky", 20, 50, List.of());

        assertThat(report.format().lines()).first().isEqualTo("Somewhere (1.0000, 2.0000)");
    }
}
