package io.nncdevel.utcp.mcp;

import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.auth.Auth;
import io.nncdevel.utcp.data.auth.OAuth2Auth;
import io.nncdevel.utcp.registry.MapReader;
import io.nncdevel.utcp.registry.Serializer;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Call template of the {@code mcp} protocol: a set of named MCP servers whose tools become UTCP tools.
 *
 * <p>
 * The JSON form follows the specification ({@code docs/protocols/mcp.md}): {@code call_template_type} is {@code mcp},
 * {@code config.mcpServers} maps server names to {@link McpServerConfig server entries}, the optional {@code auth} is
 * an OAuth2 client credentials configuration, and {@code register_resources_as_tools} defaults to {@code false}.
 *
 * <p>
 * The same template serves as the manual call template and as the call template of every tool it produces; tools are
 * named {@code server.tool} and resources {@code server.resource_name}.
 *
 * @param name the call template name; for a manual call template, the manual name
 * @param mcpServers the servers by name, in declaration order
 * @param auth the OAuth2 client credentials applied to HTTP servers without credentials of their own, or {@code null}
 * @param registerResourcesAsTools whether the servers' resources are registered as tools that read them
 * @param allowedCommunicationProtocols the protocol types the manual's tools may use, or {@code null} for only
 *     {@code mcp}
 * @since 0.1.0
 */
public record McpCallTemplate(String name, Map<String, McpServerConfig> mcpServers, @Nullable OAuth2Auth auth,
        boolean registerResourcesAsTools, @Nullable List<String> allowedCommunicationProtocols)
        implements
            CallTemplate {

    /** The value of {@code call_template_type} for this template. */
    public static final String TYPE = "mcp";

    /**
     * Validates and copies the components; the server order is kept.
     *
     * @throws NullPointerException if {@code name} or {@code mcpServers} is {@code null}
     */
    public McpCallTemplate {
        Objects.requireNonNull(name, "name");
        mcpServers = Collections.unmodifiableMap(new LinkedHashMap<>(mcpServers));
        if (allowedCommunicationProtocols != null) {
            allowedCommunicationProtocols = List.copyOf(allowedCommunicationProtocols);
        }
    }

    @Override
    public String callTemplateType() {
        return TYPE;
    }

    /** Converts the template to and from its JSON object. */
    static final class McpCallTemplateSerializer implements Serializer<McpCallTemplate> {

        private static final String TRANSPORT_STDIO = "stdio";

        private static final String TRANSPORT_HTTP = "http";

        /** Creates the serializer; it holds no state. */
        McpCallTemplateSerializer() {
            // Stateless.
        }

        /**
         * Validates a JSON object. Unknown fields of a server entry are ignored, because MCP server configurations
         * written for other clients often carry client-specific fields.
         */
        @Override
        public McpCallTemplate fromMap(MapReader map) {
            MapReader servers = map.requireObject("config").requireObject("mcpServers");
            Map<String, McpServerConfig> parsed = new LinkedHashMap<>();
            for (String serverName : servers.raw().keySet()) {
                if (serverName.isEmpty()) {
                    throw servers.error(serverName, "server names must not be empty");
                }
                parsed.put(serverName, server(servers.requireObject(serverName)));
            }
            Auth auth = map.callTemplateAuth();
            if (auth != null && !(auth instanceof OAuth2Auth)) {
                throw map.error("auth", "must be an oauth2 authentication; the mcp protocol supports no other kind");
            }
            return new McpCallTemplate(map.callTemplateName(), parsed, (OAuth2Auth) auth, map.optBoolean(
                    "register_resources_as_tools", false), map.allowedCommunicationProtocols());
        }

        private static McpServerConfig server(MapReader server) {
            String transport = server.optString("transport");
            if (transport == null) {
                if (server.has("command")) {
                    return stdio(server);
                }
                if (server.has("url")) {
                    return http(server);
                }
                throw server.error("command", "or 'url' is required");
            }
            return switch (transport) {
                case TRANSPORT_STDIO -> stdio(server);
                case TRANSPORT_HTTP -> http(server);
                default -> throw server.error("transport", "must be '" + TRANSPORT_STDIO + "' or '" + TRANSPORT_HTTP
                        + "'");
            };
        }

        /**
         * Reads a stdio server. {@code command} is usually a string with separate {@code args}; the specification's
         * security page also shows it as an array ({@code docs/security.md}, "MCP Security"), whose first element is
         * the executable and the rest come before {@code args}.
         */
        private static McpServerConfig.Stdio stdio(MapReader server) {
            List<String> args = new ArrayList<>();
            String command;
            if (server.opt("command") instanceof List<?>) {
                List<String> parts = server.stringList("command");
                if (parts.isEmpty()) {
                    throw server.error("command", "must not be empty");
                }
                command = parts.getFirst();
                args.addAll(parts.subList(1, parts.size()));
            } else {
                command = server.requireString("command");
            }
            if (command.isEmpty()) {
                throw server.error("command", "must not be empty");
            }
            args.addAll(server.stringList("args"));
            Map<String, String> env = server.optStringMap("env");
            return new McpServerConfig.Stdio(command, args, server.optString("cwd"),
                    Objects.requireNonNullElse(env, Map.of()));
        }

        private static McpServerConfig.Http http(MapReader server) {
            String url = server.requireString("url");
            if (url.isEmpty()) {
                throw server.error("url", "must not be empty");
            }
            Map<String, String> headers = server.optStringMap("headers");
            McpServerConfig.Http http = new McpServerConfig.Http(url, Objects.requireNonNullElse(headers, Map.of()),
                    server.optString("auth_token"));
            if (http.authToken() != null
                    && http.headers().keySet().stream().anyMatch("Authorization"::equalsIgnoreCase)) {
                throw server.error("auth_token", "must not be combined with an Authorization header");
            }
            return http;
        }

        @Override
        public Map<String, Object> toMap(McpCallTemplate value, UtcpRegistry registry) {
            Map<String, Object> servers = new LinkedHashMap<>();
            value.mcpServers().forEach((serverName, server) -> servers.put(serverName, serverToMap(server)));
            Map<String, Object> map = registry.callTemplateBaseMap(value);
            map.put("config", Map.of("mcpServers", servers));
            map.put("register_resources_as_tools", value.registerResourcesAsTools());
            return map;
        }

        private static Map<String, Object> serverToMap(McpServerConfig server) {
            Map<String, Object> map = new LinkedHashMap<>();
            switch (server) {
                case McpServerConfig.Stdio stdio -> {
                    map.put("command", stdio.command());
                    map.put("args", stdio.args());
                    if (stdio.cwd() != null) {
                        map.put("cwd", stdio.cwd());
                    }
                    map.put("env", stdio.env());
                }
                case McpServerConfig.Http http -> {
                    map.put("transport", TRANSPORT_HTTP);
                    map.put("url", http.url());
                    map.put("headers", http.headers());
                    if (http.authToken() != null) {
                        map.put("auth_token", http.authToken());
                    }
                }
            }
            return map;
        }
    }
}
