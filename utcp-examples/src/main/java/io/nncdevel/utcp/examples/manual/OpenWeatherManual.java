package io.nncdevel.utcp.examples.manual;

import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.examples.environment.SampleSetup;
import io.nncdevel.utcp.examples.weather.WeatherLookup;
import io.nncdevel.utcp.examples.weather.WeatherReport;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * What the file and text samples share: the client settings for the OpenWeatherMap UTCP manual and the lookup they run.
 *
 * <p>
 * The manual is read through {@code file} or {@code text}, while its tools are {@code http} tools, so the manual call
 * template lists {@code http} in {@code allowed_communication_protocols}; without it, only tools of the manual's own
 * protocol could be called. A {@code filter_dict} post-processor removes the {@code local_names} of the geocoding
 * results, which hold the place name in dozens of languages.
 */
final class OpenWeatherManual {

    /** The protocols the tools of the manual may use. */
    static final List<String> ALLOWED_PROTOCOLS = List.of("http");

    /** The prefix of the tool names. */
    static final String TOOL_PREFIX = SampleSetup.MANUAL_NAME + ".";

    /** The post-processors of the client. */
    static final List<Map<String, Object>> POST_PROCESSORS = List.of(Map.of(
            "tool_post_processor_type", "filter_dict",
            "exclude_keys", List.of("local_names"),
            "only_include_tools", List.of(TOOL_PREFIX + "direct_geocoding", TOOL_PREFIX + "reverse_geocoding")));

    private static final Logger LOG = LoggerFactory.getLogger(OpenWeatherManual.class);

    private OpenWeatherManual() {
        throw new AssertionError("No instances");
    }

    /**
     * Searches the registered tools for weather tools, then looks up the weather at a place.
     *
     * @param client the client with the manual registered
     * @param placeName the place name
     * @return the report
     */
    static WeatherReport lookUp(UtcpClient client, String placeName) {
        List<String> weatherTools = client.searchTools("weather forecast", 0).stream().map(Tool::name).toList();
        LOG.info("Tools found by searching for 'weather forecast': {}", weatherTools);
        return new WeatherLookup(client, TOOL_PREFIX).byPlaceName(placeName);
    }
}
