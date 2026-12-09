package io.nncdevel.utcp.examples.stub;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * A loopback server on a plain socket that breaks HTTP in ways the JDK server cannot: it never answers, or it closes
 * the connection in the middle of a body.
 */
public final class BrokenHttpServer implements AutoCloseable {

    private final ServerSocket socket;

    private BrokenHttpServer(ServerSocket socket) {
        this.socket = socket;
    }

    /**
     * Starts a server that accepts connections into its backlog but never reads a request or answers one.
     *
     * @return the started server
     */
    public static BrokenHttpServer neverAnswering() {
        return new BrokenHttpServer(bind());
    }

    /**
     * Starts a server that answers every request with {@code 200}, a {@code Content-Length} of 100 and only 3 bytes of
     * body, and then closes the connection.
     *
     * @return the started server
     */
    public static BrokenHttpServer cuttingTheBodyShort() {
        ServerSocket socket = bind();
        Thread.ofVirtual().start(() -> answerCutShort(socket));
        return new BrokenHttpServer(socket);
    }

    /**
     * Returns the base URL of the server.
     *
     * @return {@code http://127.0.0.1:<port>}
     */
    public String baseUrl() {
        return "http://127.0.0.1:" + socket.getLocalPort();
    }

    @Override
    public void close() {
        try {
            socket.close();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static ServerSocket bind() {
        try {
            return new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Answers the first connection; the tests send one request each. */
    private static void answerCutShort(ServerSocket socket) {
        try (Socket connection = socket.accept()) {
            BufferedReader head = new BufferedReader(new InputStreamReader(connection.getInputStream(),
                    StandardCharsets.US_ASCII));
            String line = head.readLine();
            while (line != null && !line.isEmpty()) {
                line = head.readLine();
            }
            OutputStream out = connection.getOutputStream();
            out.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 100\r\n\r\n[1,"
                    .getBytes(StandardCharsets.US_ASCII));
            out.flush();
        } catch (IOException e) {
            if (!socket.isClosed()) {
                throw new UncheckedIOException(e);
            }
        }
    }
}
