package io.nncdevel.utcp.client;

import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.data.UtcpClientConfig;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * A UTCP client: registers manuals, searches their tools, and calls them.
 *
 * <p>
 * Create instances with {@code io.nncdevel.utcp.Utcp}. Tool arguments and results are plain Java values: {@link Map},
 * {@link List}, {@link String}, {@link Number}, {@link Boolean} and {@code null}. Implementations are safe for use by
 * multiple threads.
 */
public interface UtcpClient extends AutoCloseable {

    /**
     * Returns the configuration the client was created with, with the relative paths of its variable loaders resolved
     * against {@link #rootDir()}. Variable references are left as they are; they are substituted each time a call
     * template is used.
     *
     * @return the configuration
     */
    UtcpClientConfig config();

    /**
     * Returns the root directory that relative file paths are resolved against.
     *
     * @return the root directory
     */
    Path rootDir();

    /**
     * Registers a manual. The manual name is normalized and its variables are substituted before the protocol fetches
     * the manual.
     *
     * @param manualCallTemplate the call template of the manual
     * @return the result; a protocol-level failure is reported in the result rather than thrown
     * @throws IllegalArgumentException if a manual with the same name is already registered or the protocol type is
     *     unknown
     * @throws io.nncdevel.utcp.exception.UtcpVariableNotFoundException if a variable of the manual call template cannot
     *     be resolved
     * @throws IllegalStateException if the client is closed
     */
    RegisterManualResult registerManual(CallTemplate manualCallTemplate);

    /**
     * Registers several manuals concurrently.
     *
     * @param manualCallTemplates the call templates
     * @return the results in the order of the arguments
     * @throws IllegalStateException if the client is closed
     */
    List<RegisterManualResult> registerManuals(List<? extends CallTemplate> manualCallTemplates);

    /**
     * Deregisters a manual and its tools.
     *
     * @param manualName the manual name
     * @return {@code true} if the manual was registered
     */
    boolean deregisterManual(String manualName);

    /**
     * Calls a tool.
     *
     * @param toolName the tool name, {@code manual.tool}
     * @param toolArgs the arguments
     * @return the result after post-processing
     * @throws IllegalArgumentException if the tool is not registered or its protocol is not allowed
     * @throws io.nncdevel.utcp.exception.UtcpVariableNotFoundException if a variable of the tool call template cannot be
     *     resolved
     * @throws IllegalStateException if the client is closed
     */
    @Nullable
    Object callTool(String toolName, Map<String, ?> toolArgs);

    /**
     * Calls a tool and returns its results as a stream.
     *
     * @param toolName the tool name, {@code manual.tool}
     * @param toolArgs the arguments
     * @return the stream; every element is post-processed
     * @throws IllegalArgumentException if the tool is not registered or its protocol is not allowed
     * @throws io.nncdevel.utcp.exception.UtcpVariableNotFoundException if a variable of the tool call template cannot be
     *     resolved
     * @throws IllegalStateException if the client is closed
     */
    ToolStream callToolStreaming(String toolName, Map<String, ?> toolArgs);

    /**
     * Searches the registered tools.
     *
     * @param query the search text
     * @param limit the maximum number of results; {@code 0} or less means no limit
     * @param anyOfTagsRequired when not {@code null}, only tools with at least one of these tags are returned
     * @return the matching tools, best match first
     */
    List<Tool> searchTools(String query, int limit, @Nullable List<String> anyOfTagsRequired);

    /**
     * Searches the registered tools without a tag filter.
     *
     * @param query the search text
     * @param limit the maximum number of results; {@code 0} or less means no limit
     * @return the matching tools, best match first
     */
    default List<Tool> searchTools(String query, int limit) {
        return searchTools(query, limit, null);
    }

    /**
     * Returns the variables needed to register a manual and to call its tools. When the manual call template itself
     * needs variables, only those are returned, because the manual cannot be fetched without them.
     *
     * @param manualCallTemplate the call template of the manual
     * @return the fully qualified (namespaced) variable names
     */
    List<String> getRequiredVariablesForManualAndTools(CallTemplate manualCallTemplate);

    /**
     * Returns the variables needed to call a registered tool.
     *
     * @param toolName the tool name, {@code manual.tool}
     * @return the fully qualified (namespaced) variable names
     * @throws IllegalArgumentException if the tool is not registered
     */
    List<String> getRequiredVariablesForRegisteredTool(String toolName);

    /**
     * Closes the protocols created for this client. Afterwards, registering manuals and calling tools throw
     * {@link IllegalStateException}.
     *
     * @throws io.nncdevel.utcp.exception.UtcpProtocolCloseException if a protocol fails to close
     */
    @Override
    void close();
}
