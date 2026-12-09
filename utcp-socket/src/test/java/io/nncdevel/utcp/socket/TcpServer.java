package io.nncdevel.utcp.socket;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** A TCP server on a loopback port that runs a handler for every connection; closing it closes every connection. */
final class TcpServer implements AutoCloseable {

    /** Handles one TCP connection. */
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

    private final ServerSocket serverSocket;

    private final List<Socket> sockets = new CopyOnWriteArrayList<>();

    TcpServer(ConnectionHandler handler) throws IOException {
        serverSocket = new ServerSocket();
        serverSocket.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
        Thread.ofVirtual().start(() -> acceptAll(handler));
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

    int port() {
        return serverSocket.getLocalPort();
    }

    @Override
    public void close() throws IOException {
        serverSocket.close();
        for (Socket socket : sockets) {
            socket.close();
        }
    }

    private void acceptAll(ConnectionHandler handler) {
        while (!serverSocket.isClosed()) {
            try {
                Socket socket = serverSocket.accept();
                sockets.add(socket);
                Thread.ofVirtual().start(() -> serve(socket, handler));
            } catch (IOException e) {
                return;
            }
        }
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
