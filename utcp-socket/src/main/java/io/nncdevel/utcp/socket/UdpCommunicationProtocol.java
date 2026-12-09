package io.nncdevel.utcp.socket;

import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.registry.UtcpRegistry;
import io.nncdevel.utcp.spi.CommunicationProtocol;
import io.nncdevel.utcp.spi.ResponseCap;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * The {@code udp} communication protocol.
 *
 * <p>
 * Every call sends the request as one datagram from a fresh socket connected to {@code host:port}, so datagrams from
 * any other address are discarded by the system, and waits for {@code number_of_response_datagrams} datagrams. Their
 * payloads are concatenated in arrival order, up to 16 MiB in total, and decoded with {@code response_byte_format};
 * without a charset the bytes are returned as a Base64 string. All datagrams must arrive within {@code timeout}
 * milliseconds; fewer fail the call instead of returning a partial response. With {@code number_of_response_datagrams}
 * of {@code 0}, the call returns an empty string right after sending.
 *
 * <p>
 * The protocol keeps no state between calls, so one shared instance serves every client.
 */
public final class UdpCommunicationProtocol implements CommunicationProtocol {

    /** The largest UDP payload; a smaller buffer would silently truncate a datagram. */
    private static final int MAX_DATAGRAM_SIZE = 65_535;

    /**
     * The largest response, all datagrams together, in bytes: the cap of the other protocols. Without it,
     * {@code number_of_response_datagrams} would let a server make the client buffer that many full datagrams.
     */
    private static final int MAX_RESPONSE_SIZE = ResponseCap.MAX_BUFFERED_BYTES;

    /**
     * The shortest receive timeout. A timeout of {@code 0} would wait forever, so a deadline that has just passed still
     * waits this long; a datagram that is already queued is then taken, and otherwise the receive times out.
     */
    private static final long MIN_RECEIVE_WAIT_MILLIS = 1;

    private final SocketMessages messages;

    /**
     * Creates the protocol.
     *
     * @param registry the registry that converts discovered manuals and supplies the JSON codec
     */
    public UdpCommunicationProtocol(UtcpRegistry registry) {
        this.messages = new SocketMessages(registry);
    }

    /**
     * Sends <code>{"type": "utcp"}</code> and reads the response datagrams as a UTCP manual.
     *
     * @param caller the client
     * @param manualCallTemplate the call template of the manual; must be a {@link UdpCallTemplate}
     * @return the result; a failed result when no valid manual arrives or {@code number_of_response_datagrams} is
     * {@code 0}
     * @throws IllegalArgumentException if the call template is not a {@link UdpCallTemplate}
     */
    @Override
    public RegisterManualResult registerManual(UtcpClient caller, CallTemplate manualCallTemplate) {
        UdpCallTemplate template = requireTemplate(manualCallTemplate);
        if (template.numberOfResponseDatagrams() == 0) {
            return RegisterManualResult.failure(template, List.of("number_of_response_datagrams is 0, so no manual"
                    + " can be received"));
        }
        try {
            byte[] response = exchange(template, SocketMessages.discoveryMessage());
            return messages.manual(template, response, template.responseByteFormat(),
                    SocketMessages.origin("udp", template.host(), template.port()));
        } catch (UtcpException | IOException e) {
            return RegisterManualResult.failure(template, List.of(String.valueOf(e.getMessage())));
        }
    }

    /**
     * Does nothing: no socket outlives a call.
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
     * @param toolCallTemplate the call template of the tool; must be a {@link UdpCallTemplate}
     * @return the decoded response, its Base64 encoding when {@code response_byte_format} is {@code null}, or an empty
     * string when no response is expected
     * @throws UtcpException if sending fails, not all datagrams arrive in time, they exceed 16 MiB together, or the
     *     response cannot be decoded
     * @throws IllegalArgumentException if the call template is not a {@link UdpCallTemplate}
     */
    @Override
    public Object callTool(UtcpClient caller, String toolName, Map<String, ?> toolArgs,
            CallTemplate toolCallTemplate) {
        UdpCallTemplate template = requireTemplate(toolCallTemplate);
        try {
            byte[] response = exchange(template, messages.request(toolArgs, template.requestDataFormat(),
                    template.requestDataTemplate()));
            return SocketMessages.decode(response, template.responseByteFormat());
        } catch (IOException e) {
            throw new UtcpException("UDP tool call '" + toolName + "' failed: " + e.getMessage(), e);
        }
    }

    /**
     * Calls a tool and yields the whole result as one value, because UDP does not stream natively (specification API
     * reference, {@code udp_communication_protocol}).
     *
     * @param caller the client
     * @param toolName the tool name, {@code manual.tool}
     * @param toolArgs the arguments
     * @param toolCallTemplate the call template of the tool; must be a {@link UdpCallTemplate}
     * @return a stream with one value
     * @throws UtcpException if the call fails, as for {@link #callTool}
     */
    @Override
    public ToolStream callToolStreaming(UtcpClient caller, String toolName, Map<String, ?> toolArgs,
            CallTemplate toolCallTemplate) {
        return ToolStream.of(Collections.singletonList(callTool(caller, toolName, toolArgs, toolCallTemplate)));
    }

    private static byte[] exchange(UdpCallTemplate template, byte[] request) throws IOException {
        InetSocketAddress address = new InetSocketAddress(template.host(), template.port());
        if (address.isUnresolved()) {
            throw new UtcpException("Unknown UDP host: " + template.host());
        }
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.connect(address);
            socket.send(new DatagramPacket(request, request.length));
            return receiveResponses(socket, template);
        }
    }

    /** Receives the expected number of datagrams before the template's timeout and joins their payloads. */
    private static byte[] receiveResponses(DatagramSocket socket, UdpCallTemplate template) throws IOException {
        ByteArrayOutputStream response = new ByteArrayOutputStream();
        long deadline = System.nanoTime() + Duration.ofMillis(template.timeout()).toNanos();
        byte[] buffer = new byte[MAX_DATAGRAM_SIZE];
        for (int received = 0; received < template.numberOfResponseDatagrams(); received++) {
            long remainingMillis = Duration.ofNanos(deadline - System.nanoTime()).toMillis();
            socket.setSoTimeout((int) Math.max(MIN_RECEIVE_WAIT_MILLIS, remainingMillis));
            DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
            try {
                socket.receive(packet);
            } catch (SocketTimeoutException e) {
                throw timedOut(template, received);
            }
            if (response.size() + packet.getLength() > MAX_RESPONSE_SIZE) {
                throw new UtcpException("The UDP response exceeds " + MAX_RESPONSE_SIZE + " bytes");
            }
            response.write(buffer, 0, packet.getLength());
        }
        return response.toByteArray();
    }

    private static UtcpException timedOut(UdpCallTemplate template, int received) {
        return new UtcpException("Received " + received + " of " + template.numberOfResponseDatagrams()
                + " UDP datagrams from " + template.host() + ":" + template.port() + " within " + template.timeout()
                + " ms");
    }

    private static UdpCallTemplate requireTemplate(CallTemplate callTemplate) {
        if (callTemplate instanceof UdpCallTemplate template) {
            return template;
        }
        throw new IllegalArgumentException("The udp protocol cannot use a call template of type '"
                + callTemplate.callTemplateType() + "'");
    }
}
