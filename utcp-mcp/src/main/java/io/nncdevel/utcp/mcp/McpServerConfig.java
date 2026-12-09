package io.nncdevel.utcp.mcp;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * One entry of {@code config.mcpServers}: how to reach an MCP server.
 *
 * <p>
 * The specification accepts "a MCP compliant server configuration" ({@code docs/api/.../mcp_call_template.md}) and
 * documents two kinds: command-based servers reached over stdio, and HTTP-based servers ({@code docs/protocols/mcp.md},
 * "Server Configuration"). Values may contain variable references; they are resolved before a connection is made.
 *
 * @since 0.1.0
 */
public sealed interface McpServerConfig {

    /**
     * A server started as a child process and reached over its standard input and output.
     *
     * @param command the executable; must not be empty
     * @param args the arguments passed after the executable
     * @param cwd the working directory of the process, relative paths resolved against the client's root directory, or
     *     {@code null} for the client's root directory
     * @param env the environment variables added to the process
     * @since 0.1.0
     */
    record Stdio(String command, List<String> args, @Nullable String cwd, Map<String, String> env)
            implements
                McpServerConfig {

        /**
         * Validates and copies the components.
         *
         * @param command the executable; must not be empty
         * @param args the arguments passed after the executable
         * @param cwd the working directory, or {@code null}
         * @param env the environment variables added to the process
         * @throws NullPointerException if {@code command}, {@code args}, or {@code env} is {@code null}
         * @throws IllegalArgumentException if {@code command} is empty
         */
        public Stdio {
            Objects.requireNonNull(command, "command");
            if (command.isEmpty()) {
                throw new IllegalArgumentException("command must not be empty");
            }
            args = List.copyOf(args);
            env = Map.copyOf(env);
        }

        /**
         * Returns the entry without its environment values, which often hold credentials.
         *
         * @return a description without environment values
         */
        @Override
        public String toString() {
            return "Stdio[command=" + command + ", args=" + args + ", cwd=" + cwd + ", env=" + env.keySet() + "]";
        }
    }

    /**
     * A server reached over the MCP streamable HTTP transport.
     *
     * @param url the endpoint URL; HTTPS, or HTTP to a literal loopback address
     * @param headers the headers sent with every request
     * @param authToken a bearer token sent as {@code Authorization: Bearer ...}, or {@code null}
     * @since 0.1.0
     */
    record Http(String url, Map<String, String> headers, @Nullable String authToken) implements McpServerConfig {

        /**
         * Validates and copies the components.
         *
         * @param url the endpoint URL
         * @param headers the headers sent with every request
         * @param authToken the bearer token, or {@code null}
         * @throws NullPointerException if {@code url} or {@code headers} is {@code null}
         */
        public Http {
            Objects.requireNonNull(url, "url");
            headers = Map.copyOf(headers);
        }

        /**
         * Tells whether the entry carries its own credentials, in which case the manual-level OAuth2 is not applied.
         *
         * @return {@code true} when {@code auth_token} or an {@code Authorization} header is set
         */
        public boolean hasOwnCredentials() {
            return authToken != null || headers.keySet().stream().anyMatch("Authorization"::equalsIgnoreCase);
        }

        /**
         * Returns the entry without its token, for messages.
         *
         * @return a description without header values or the token
         */
        @Override
        public String toString() {
            String token = "null";
            if (authToken != null) {
                token = "***";
            }
            return "Http[url=" + url + ", headers=" + headers.keySet() + ", authToken=" + token + "]";
        }
    }
}
