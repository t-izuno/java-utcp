/**
 * The {@code mcp} communication protocol: registers the tools (and optionally the resources) of Model Context Protocol
 * servers as UTCP tools and calls them, over stdio or streamable HTTP.
 *
 * <p>
 * The protocol is built on the official MCP Java SDK. It holds connections and child processes, so it is registered as
 * a factory: every client gets its own {@link io.nncdevel.utcp.mcp.McpCommunicationProtocol}, which the client closes
 * together with itself. Register it with {@link io.nncdevel.utcp.mcp.McpPlugin}, which {@link java.util.ServiceLoader}
 * finds on the class path.
 */
@NullMarked
package io.nncdevel.utcp.mcp;

import org.jspecify.annotations.NullMarked;
