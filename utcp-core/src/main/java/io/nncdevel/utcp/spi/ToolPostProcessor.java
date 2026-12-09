package io.nncdevel.utcp.spi;

import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.Tool;
import org.jspecify.annotations.Nullable;

/** Transforms tool results before they are returned to the caller. */
public interface ToolPostProcessor {

    /**
     * Transforms a result.
     *
     * @param caller the client
     * @param tool the tool that produced the result
     * @param manualCallTemplate the call template of the tool's manual
     * @param result the result, or one element of a streaming result
     * @return the transformed result
     */
    @Nullable
    Object postProcess(UtcpClient caller, Tool tool, CallTemplate manualCallTemplate,
            @Nullable Object result);
}
