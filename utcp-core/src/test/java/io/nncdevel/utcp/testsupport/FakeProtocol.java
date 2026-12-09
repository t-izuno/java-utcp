package io.nncdevel.utcp.testsupport;

import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.data.UtcpManual;
import io.nncdevel.utcp.spi.CommunicationProtocol;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * A programmable communication protocol. Manuals are looked up by the manual call template name; tool calls return a
 * configurable function of the call. Every interaction is recorded for assertions.
 */
public final class FakeProtocol implements CommunicationProtocol {

    private final Map<String, Function<CallTemplate, RegisterManualResult>> manuals = new ConcurrentHashMap<>();
    private volatile Function<Call, @Nullable Object> callHandler = call -> call.toolArgs();
    private volatile @Nullable RuntimeException closeFailure;
    private volatile @Nullable RuntimeException deregisterFailure;

    /** Every call template passed to {@link #registerManual}. */
    public final List<CallTemplate> registered = Collections.synchronizedList(new ArrayList<>());
    /** Every call template passed to {@link #deregisterManual}. */
    public final List<CallTemplate> deregistered = Collections.synchronizedList(new ArrayList<>());
    /** Every tool call. */
    public final List<Call> calls = Collections.synchronizedList(new ArrayList<>());
    /** Number of {@link #close()} calls. */
    public final AtomicInteger closeCount = new AtomicInteger();
    /** Number of times a returned stream was closed. */
    public final AtomicInteger streamCloseCount = new AtomicInteger();

    /**
     * A recorded tool call.
     *
     * @param toolName the tool name
     * @param toolArgs the arguments
     * @param toolCallTemplate the substituted tool call template
     */
    public record Call(String toolName, Map<String, ?> toolArgs, CallTemplate toolCallTemplate) {
    }

    /**
     * Makes the manual with the given name return the tools.
     *
     * @param manualName the manual name as the client passes it (normalized)
     * @param tools the tools
     * @return this
     */
    public FakeProtocol manual(String manualName, Tool... tools) {
        manuals.put(manualName, template -> RegisterManualResult.success(template, UtcpManual.of(List.of(tools))));
        return this;
    }

    /**
     * Makes the manual with the given name behave as the function says.
     *
     * @param manualName the manual name
     * @param behavior computes the result or throws
     * @return this
     */
    public FakeProtocol manual(String manualName, Function<CallTemplate, RegisterManualResult> behavior) {
        manuals.put(manualName, behavior);
        return this;
    }

    /**
     * Sets the result of tool calls.
     *
     * @param handler computes the result from the call
     * @return this
     */
    public FakeProtocol onCall(Function<Call, @Nullable Object> handler) {
        this.callHandler = handler;
        return this;
    }

    /**
     * Makes {@link #close()} throw.
     *
     * @param failure the exception
     * @return this
     */
    public FakeProtocol failOnClose(RuntimeException failure) {
        this.closeFailure = failure;
        return this;
    }

    /**
     * Makes {@link #deregisterManual} throw after recording the call.
     *
     * @param failure the exception
     * @return this
     */
    public FakeProtocol failOnDeregister(RuntimeException failure) {
        this.deregisterFailure = failure;
        return this;
    }

    @Override
    public RegisterManualResult registerManual(UtcpClient caller, CallTemplate manualCallTemplate) {
        registered.add(manualCallTemplate);
        Function<CallTemplate, RegisterManualResult> behavior = manuals.get(manualCallTemplate.name());
        if (behavior == null) {
            return RegisterManualResult.failure(manualCallTemplate, List.of("no such manual"));
        }
        return behavior.apply(manualCallTemplate);
    }

    @Override
    public void deregisterManual(UtcpClient caller, CallTemplate manualCallTemplate) {
        deregistered.add(manualCallTemplate);
        RuntimeException failure = deregisterFailure;
        if (failure != null) {
            throw failure;
        }
    }

    @Override
    public @Nullable Object callTool(UtcpClient caller, String toolName, Map<String, ?> toolArgs,
            CallTemplate toolCallTemplate) {
        Call call = new Call(toolName, toolArgs, toolCallTemplate);
        calls.add(call);
        return callHandler.apply(call);
    }

    @Override
    public ToolStream callToolStreaming(UtcpClient caller, String toolName, Map<String, ?> toolArgs,
            CallTemplate toolCallTemplate) {
        Call call = new Call(toolName, toolArgs, toolCallTemplate);
        calls.add(call);
        Object result = callHandler.apply(call);
        List<?> values = result instanceof List<?> list ? list : Collections.singletonList(result);
        return ToolStream.of(values.iterator(), streamCloseCount::incrementAndGet);
    }

    @Override
    public void close() {
        closeCount.incrementAndGet();
        RuntimeException failure = closeFailure;
        if (failure != null) {
            throw failure;
        }
    }
}
