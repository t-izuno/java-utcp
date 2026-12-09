package io.nncdevel.utcp.examples.mcp;

import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema;
import io.nncdevel.utcp.examples.owm.OpenWeatherApiException;
import io.nncdevel.utcp.examples.owm.OpenWeatherClient;
import io.nncdevel.utcp.exception.UtcpSecurityException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * An MCP server, reached over stdio, whose tools call OpenWeatherMap; the server behind the mcp sample. Built with the
 * server API of the MCP Java SDK.
 *
 * <p>
 * Tools: {@code direct_geocoding} ({@code q}, optional {@code limit}), {@code reverse_geocoding} ({@code lat},
 * {@code lon}, optional {@code limit}), {@code current_weather} ({@code lat}, {@code lon}, optional {@code units}) and
 * {@code forecast} ({@code lat}, {@code lon}, optional {@code units} and {@code cnt}). Each returns the JSON response
 * of OpenWeatherMap as text content; an OpenWeatherMap error, such as an invalid API key, is returned as a result
 * flagged {@code isError}.
 *
 * <p>
 * The API key and the base URL are read at startup from the environment variables
 * {@value OpenWeatherClient#API_KEY_ENV} and {@value OpenWeatherClient#BASE_URL_ENV}, which the client sets through the
 * {@code env} of the server entry, never through the arguments. Standard output carries the MCP messages only; logs go
 * to standard error.
 */
public final class OpenWeatherMcpServer {

    /** The name and version the server reports to clients. */
    public static final String SERVER_NAME = "openweather-mcp-server";

    private static final String SERVER_VERSION = "1.0.0";
    private static final String LAT = "lat";
    private static final String LON = "lon";
    private static final String UNITS = "units";
    private static final String LIMIT = "limit";

    private static final Logger LOG = LoggerFactory.getLogger(OpenWeatherMcpServer.class);

    private OpenWeatherMcpServer() {
        throw new AssertionError("No instances");
    }

    /**
     * Starts the server on standard input and output and serves until the process is stopped.
     *
     * @param args ignored
     * @throws InterruptedException if the main thread is interrupted while serving
     */
    public static void main(String[] args) throws InterruptedException {
        OpenWeatherClient client = OpenWeatherClient.fromEnvironment(System.getenv());
        McpJsonMapper mapper = new JacksonMcpJsonMapper(JsonMapper.builder().build());
        McpSyncServer server = McpServer.sync(new StdioServerTransportProvider(mapper))
                .serverInfo(SERVER_NAME, SERVER_VERSION)
                .capabilities(McpSchema.ServerCapabilities.builder().tools(false).build())
                .tools(tools(client))
                .build();
        LOG.info("{} is serving {} tools over stdio", SERVER_NAME, server.listTools().size());
        // The transport reads standard input on its own threads; the process ends when the client stops it.
        new CountDownLatch(1).await();
    }

    /**
     * Returns the tools of the server.
     *
     * @param client the OpenWeatherMap client the tools call
     * @return the tool specifications
     */
    public static List<SyncToolSpecification> tools(OpenWeatherClient client) {
        Map<String, Object> lat = Map.of("type", "number", "description", "Latitude in decimal degrees");
        Map<String, Object> lon = Map.of("type", "number", "description", "Longitude in decimal degrees");
        Map<String, Object> units = Map.of("type", "string", "description", "Units of measurement; standard when"
                + " omitted", "enum", List.of("standard", "metric", "imperial"));
        Map<String, Object> limit = Map.of("type", "integer", "description", "Maximum number of places");
        return List.of(
                tool("direct_geocoding", "Finds the coordinates of a place by its name",
                        Map.of("q", Map.of("type", "string", "description", "City name, optionally with state and"
                                + " country code, such as London,GB"), LIMIT, limit),
                        List.of("q"),
                        arguments -> client.directGeocoding(required(arguments, "q"), optional(arguments, LIMIT))),
                tool("reverse_geocoding", "Finds the names of places near coordinates",
                        Map.of(LAT, lat, LON, lon, LIMIT, limit), List.of(LAT, LON),
                        arguments -> client.reverseGeocoding(required(arguments, LAT), required(arguments, LON),
                                optional(arguments, LIMIT))),
                tool("current_weather", "Gets the current weather at coordinates",
                        Map.of(LAT, lat, LON, lon, UNITS, units), List.of(LAT, LON),
                        arguments -> client.currentWeather(required(arguments, LAT), required(arguments, LON),
                                optional(arguments, UNITS))),
                tool("forecast", "Gets the 5 day forecast in 3 hour steps at coordinates",
                        Map.of(LAT, lat, LON, lon, UNITS, units, "cnt", Map.of("type", "integer", "description",
                                "Number of 3 hour steps")),
                        List.of(LAT, LON),
                        arguments -> client.forecast(required(arguments, LAT), required(arguments, LON), optional(
                                arguments, UNITS), optional(arguments, "cnt"))));
    }

    private static SyncToolSpecification tool(String name, String description, Map<String, Object> properties,
            List<String> required, Function<Map<String, Object>, String> call) {
        Map<String, Object> inputSchema = Map.of("type", "object", "properties", properties, "required", required);
        return SyncToolSpecification.builder()
                .tool(McpSchema.Tool.builder(name, inputSchema)
                        .description(description + " (OpenWeatherMap, through an MCP server)")
                        .build())
                .callHandler((exchange, request) -> call(call, request.arguments()))
                .build();
    }

    private static McpSchema.CallToolResult call(Function<Map<String, Object>, String> call,
            @Nullable Map<String, Object> arguments) {
        try {
            String json = call.apply(Objects.requireNonNullElse(arguments, Map.of()));
            return McpSchema.CallToolResult.builder().addContent(McpSchema.TextContent.builder(json).build()).build();
        } catch (IllegalArgumentException | OpenWeatherApiException | UncheckedIOException
                | UtcpSecurityException e) {
            return McpSchema.CallToolResult.builder()
                    .addContent(McpSchema.TextContent.builder(String.valueOf(e.getMessage())).build())
                    .isError(true)
                    .build();
        }
    }

    private static String required(Map<String, Object> arguments, String name) {
        String value = optional(arguments, name);
        if (value == null) {
            throw new IllegalArgumentException("Missing argument '" + name + "'");
        }
        return value;
    }

    private static @Nullable String optional(Map<String, Object> arguments, String name) {
        Object value = arguments.get(name);
        if (value == null) {
            return null;
        }
        if (value instanceof BigDecimal decimal) {
            return decimal.toPlainString();
        }
        return String.valueOf(value);
    }
}
