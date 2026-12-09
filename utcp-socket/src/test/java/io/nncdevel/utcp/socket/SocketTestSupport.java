package io.nncdevel.utcp.socket;

import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.data.UtcpClientConfig;
import io.nncdevel.utcp.data.auth.Auth;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** Loopback servers and stand-ins shared by the socket protocol tests. */
final class SocketTestSupport {

    private SocketTestSupport() {
    }

    /** Handles one TCP connection of a {@link TcpServer}. */
    interface ConnectionHandler {

        /**
         * Handles the connection; the server closes it afterwards.
         *
         * @param in the input
         * @param out the output
         * @throws IOException if reading or writing fails
         * @throws InterruptedException if the thread is interrupted
         */
        void handle(InputStream in, OutputStream out) throws IOException, InterruptedException;
    }

    /** A TCP server on a loopback port that runs a handler for every connection. */
    static final class TcpServer implements AutoCloseable {

        private final ServerSocket serverSocket;

        TcpServer(ConnectionHandler handler) throws IOException {
            serverSocket = new ServerSocket();
            serverSocket.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
            Thread.ofVirtual().start(() -> acceptAll(handler));
        }

        private void acceptAll(ConnectionHandler handler) {
            while (!serverSocket.isClosed()) {
                try {
                    Socket socket = serverSocket.accept();
                    Thread.ofVirtual().start(() -> serve(socket, handler));
                } catch (IOException e) {
                    return;
                }
            }
        }

        int port() {
            return serverSocket.getLocalPort();
        }

        @Override
        public void close() throws IOException {
            serverSocket.close();
        }

        private static void serve(Socket socket, ConnectionHandler handler) {
            try (socket) {
                handler.handle(socket.getInputStream(), socket.getOutputStream());
            } catch (IOException e) {
                // The client went away; nothing to do for a test server.
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /**
     * Returns a loopback port with no listener.
     *
     * @return the port
     * @throws IOException if no port can be opened
     */
    static int closedPort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        }
    }

    /** A caller for protocol tests; the socket protocols never call back into their client. */
    static final class UnusedClient implements UtcpClient {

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

    /** A call template of another protocol. */
    record OtherTemplate() implements CallTemplate {

        @Override
        public String name() {
            return "other";
        }

        @Override
        public String callTemplateType() {
            return "other";
        }

        @Override
        public @Nullable Auth auth() {
            return null;
        }

        @Override
        public @Nullable List<String> allowedCommunicationProtocols() {
            return null;
        }
    }
}
