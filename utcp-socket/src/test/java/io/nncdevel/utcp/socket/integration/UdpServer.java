package io.nncdevel.utcp.socket.integration;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

/**
 * A UDP server on a loopback port that answers every request datagram with the datagrams its handler returns, pausing a
 * millisecond between them so that the receive buffer of the client does not overflow.
 */
final class UdpServer implements AutoCloseable {

    private static final int MAX_DATAGRAM_SIZE = 65_535;

    private final DatagramSocket socket;

    private final List<String> received = new CopyOnWriteArrayList<>();

    /**
     * Starts the server.
     *
     * @param handler returns the answer datagrams for a request; an empty list answers nothing
     * @throws IOException if the port cannot be opened
     */
    UdpServer(Function<String, List<byte[]>> handler) throws IOException {
        socket = new DatagramSocket(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
        Thread.ofVirtual().start(() -> serve(handler));
    }

    /**
     * Returns the port.
     *
     * @return the port
     */
    int port() {
        return socket.getLocalPort();
    }

    /**
     * Returns the requests received so far, decoded as UTF-8.
     *
     * @return the requests in arrival order
     */
    List<String> received() {
        return List.copyOf(received);
    }

    @Override
    public void close() {
        socket.close();
    }

    private void serve(Function<String, List<byte[]>> handler) {
        byte[] buffer = new byte[MAX_DATAGRAM_SIZE];
        while (!socket.isClosed()) {
            try {
                answer(buffer, handler);
            } catch (IOException e) {
                return;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private void answer(byte[] buffer, Function<String, List<byte[]>> handler) throws IOException,
            InterruptedException {
        DatagramPacket request = new DatagramPacket(buffer, buffer.length);
        socket.receive(request);
        String text = new String(request.getData(), 0, request.getLength(), StandardCharsets.UTF_8);
        received.add(text);
        SocketAddress client = request.getSocketAddress();
        for (byte[] answer : handler.apply(text)) {
            socket.send(new DatagramPacket(answer, answer.length, client));
            Thread.sleep(1);
        }
    }
}
