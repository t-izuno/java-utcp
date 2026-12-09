package io.nncdevel.utcp.spi;

import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.RegisterManualResult;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Fetches manuals and calls tools over one transport. Call templates passed to these methods already have their
 * variables substituted.
 */
public interface CommunicationProtocol extends AutoCloseable {

    /**
     * Fetches the manual described by a call template.
     *
     * @param caller the client
     * @param manualCallTemplate the call template of the manual
     * @return the result; return a failed result instead of throwing for transport or format errors
     */
    RegisterManualResult registerManual(UtcpClient caller, CallTemplate manualCallTemplate);

    /**
     * Releases resources held for a manual.
     *
     * @param caller the client
     * @param manualCallTemplate the call template of the manual
     */
    void deregisterManual(UtcpClient caller, CallTemplate manualCallTemplate);

    /**
     * Calls a tool.
     *
     * @param caller the client
     * @param toolName the tool name, {@code manual.tool}
     * @param toolArgs the arguments
     * @param toolCallTemplate the call template of the tool
     * @return the result
     */
    @Nullable
    Object callTool(UtcpClient caller, String toolName, Map<String, ?> toolArgs,
            CallTemplate toolCallTemplate);

    /**
     * Calls a tool and streams its results.
     *
     * @param caller the client
     * @param toolName the tool name, {@code manual.tool}
     * @param toolArgs the arguments
     * @param toolCallTemplate the call template of the tool
     * @return the stream
     */
    ToolStream callToolStreaming(UtcpClient caller, String toolName, Map<String, ?> toolArgs,
            CallTemplate toolCallTemplate);

    /** Releases resources held by the protocol. The default does nothing. */
    @Override
    default void close() {
    }
}
