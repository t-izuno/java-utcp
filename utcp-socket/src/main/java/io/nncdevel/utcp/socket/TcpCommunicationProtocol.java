package io.nncdevel.utcp.socket;

import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.registry.UtcpRegistry;
import io.nncdevel.utcp.spi.CommunicationProtocol;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The {@code tcp} communication protocol.
 *
 * <p>
 * Every call opens a connection to {@code host:port}, sends one framed request (see {@link TcpFraming}), reads one
 * framed response, and closes the connection. The {@code timeout} bounds the whole exchange: connecting, sending, and
 * reading together. The response is decoded with {@code response_byte_format}; without a charset it is returned as a
 * Base64 string.
 *
 * <p>
 * The protocol keeps no state between calls, so one shared instance serves every client.
 */
public final class TcpCommunicationProtocol implements CommunicationProtocol {

    private final SocketMessages messages;

    /**
     * Creates the protocol.
     *
     * @param registry the registry that converts discovered manuals and supplies the JSON codec
     */
    public TcpCommunicationProtocol(UtcpRegistry registry) {
        this.messages = new SocketMessages(registry);
    }

    /**
     * Sends <code>{"type": "utcp"}</code> and reads the response as a UTCP manual.
     *
     * @param caller the client
     * @param manualCallTemplate the call template of the manual; must be a {@link TcpCallTemplate}
     * @return the result; a failed result when the server cannot be reached or does not answer with a valid manual
     * @throws IllegalArgumentException if the call template is not a {@link TcpCallTemplate}
     */
    @Override
    public RegisterManualResult registerManual(UtcpClient caller, CallTemplate manualCallTemplate) {
        TcpCallTemplate template = requireTemplate(manualCallTemplate);
        try {
            byte[] response = exchange(template, SocketMessages.discoveryMessage());
            return messages.manual(template, response, template.responseByteFormat(),
                    SocketMessages.origin("tcp", template.host(), template.port()));
        } catch (UtcpException | IOException e) {
            return RegisterManualResult.failure(template, List.of(String.valueOf(e.getMessage())));
        }
    }

    /**
     * Does nothing: no connection outlives a call.
     *
     * @param caller the client
     * @param manualCallTemplate the call template of the manual
     */
    @Override
    public void deregisterManual(UtcpClient caller, CallTemplate manualCallTemplate) {
        requireTemplate(manualCallTemplate);
    }

    /**
     * Calls a tool.
     *
     * @param caller the client
     * @param toolName the tool name, {@code manual.tool}
     * @param toolArgs the arguments
     * @param toolCallTemplate the call template of the tool; must be a {@link TcpCallTemplate}
     * @return the decoded response, or its Base64 encoding when {@code response_byte_format} is {@code null}
     * @throws UtcpException if the connection fails or times out, the frame is incomplete or too large, or the response
     *     cannot be decoded
     * @throws IllegalArgumentException if the call template is not a {@link TcpCallTemplate}
     */
    @Override
    public Object callTool(UtcpClient caller, String toolName, Map<String, ?> toolArgs,
            CallTemplate toolCallTemplate) {
        TcpCallTemplate template = requireTemplate(toolCallTemplate);
        try {
            byte[] response = exchange(template, messages.request(toolArgs, template.requestDataFormat(),
                    template.requestDataTemplate()));
            return SocketMessages.decode(response, template.responseByteFormat());
        } catch (IOException e) {
            throw new UtcpException("TCP tool call '" + toolName + "' failed: " + e.getMessage(), e);
        }
    }

    /**
     * Calls a tool and yields the whole result as one value, because TCP does not stream natively (specification API
     * reference, {@code tcp_communication_protocol}).
     *
     * @param caller the client
     * @param toolName the tool name, {@code manual.tool}
     * @param toolArgs the arguments
     * @param toolCallTemplate the call template of the tool; must be a {@link TcpCallTemplate}
     * @return a stream with one value
     * @throws UtcpException if the call fails, as for {@link #callTool}
     */
    @Override
    public ToolStream callToolStreaming(UtcpClient caller, String toolName, Map<String, ?> toolArgs,
            CallTemplate toolCallTemplate) {
        return ToolStream.of(Collections.singletonList(callTool(caller, toolName, toolArgs, toolCallTemplate)));
    }

    /**
     * Connects, sends the request, and reads the response within one deadline of {@code timeout} milliseconds.
     *
     * <p>
     * {@link Socket#setSoTimeout} bounds each read only, so a server that trickles bytes, or never reads a large
     * request, could hold the call far beyond the timeout. A virtual thread therefore closes the socket at the
     * deadline, which fails whichever operation is blocked.
     */
    private static byte[] exchange(TcpCallTemplate template, byte[] request) throws IOException {
        Socket socket = new Socket();
        AtomicBoolean expired = new AtomicBoolean();
        Thread watchdog = Thread.ofVirtual().start(() -> closeAtDeadline(socket, template.timeout(), expired));
        try (socket) {
            socket.connect(new InetSocketAddress(template.host(), template.port()), template.timeout());
            OutputStream out = socket.getOutputStream();
            out.write(TcpFraming.encode(request, template));
            out.flush();
            return TcpFraming.read(new BufferedInputStream(socket.getInputStream()), template);
        } catch (IOException | UtcpException e) {
            if (expired.get() || e instanceof SocketTimeoutException) {
                throw new UtcpException("TCP exchange with " + template.host() + ":" + template.port()
                        + " timed out after " + template.timeout() + " ms", e);
            }
            throw e;
        } finally {
            watchdog.interrupt();
        }
    }

    /** Closes the socket after {@code timeoutMillis}, unless the waiting thread is interrupted first. */
    private static void closeAtDeadline(Socket socket, int timeoutMillis, AtomicBoolean expired) {
        try {
            Thread.sleep(timeoutMillis);
        } catch (InterruptedException e) {
            return;
        }
        expired.set(true);
        try {
            socket.close();
        } catch (IOException e) {
            // Closing only interrupts the blocked operation, which reports the timeout; nothing else to release.
        }
    }

    private static TcpCallTemplate requireTemplate(CallTemplate callTemplate) {
        if (callTemplate instanceof TcpCallTemplate template) {
            return template;
        }
        throw new IllegalArgumentException("The tcp protocol cannot use a call template of type '"
                + callTemplate.callTemplateType() + "'");
    }
}
