package io.nncdevel.utcp.websocket;

import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.data.UtcpClientConfig;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** A caller for protocol tests; the websocket protocol never calls back into its client. */
final class UnusedClient implements UtcpClient {

    @Override
    public UtcpClientConfig config() {
        throw new UnsupportedOperationException();
    }

    @Override
    public Path rootDir() {
        throw new UnsupportedOperationException();
    }

    @Override
    public RegisterManualResult registerManual(CallTemplate manualCallTemplate) {
        throw new UnsupportedOperationException();
    }

    @Override
    public List<RegisterManualResult> registerManuals(List<? extends CallTemplate> manualCallTemplates) {
        throw new UnsupportedOperationException();
    }

    @Override
    public boolean deregisterManual(String manualName) {
        throw new UnsupportedOperationException();
    }

    @Override
    public @Nullable Object callTool(String toolName, Map<String, ?> toolArgs) {
        throw new UnsupportedOperationException();
    }

    @Override
    public ToolStream callToolStreaming(String toolName, Map<String, ?> toolArgs) {
        throw new UnsupportedOperationException();
    }

    @Override
    public List<Tool> searchTools(String query, int limit, @Nullable List<String> anyOfTagsRequired) {
        throw new UnsupportedOperationException();
    }

    @Override
    public List<String> getRequiredVariablesForManualAndTools(CallTemplate manualCallTemplate) {
        throw new UnsupportedOperationException();
    }

    @Override
    public List<String> getRequiredVariablesForRegisteredTool(String toolName) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void close() {
        // Nothing to release.
    }
}
