package io.nncdevel.utcp.http;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * A loopback HTTP/1.1 server on a plain socket. Unlike the JDK server it can drop a connection in the middle of a
 * chunked body, which is how a lost event stream looks to the client.
 */
public final class RawServer implements AutoCloseable {

    /** Writes the response of one connection; {@code index} counts connections from zero. */
    @FunctionalInterface
    public interface Script {
        void respond(int index, Map<String, String> headers, Connection connection) throws IOException;
    }

    /** Writes the response of one connection, whatever its index. */
    @FunctionalInterface
    public interface Reply {
        void write(Connection connection) throws IOException;
    }

    /** Answers the n-th connection with the n-th reply, and every later connection with the last one. */
    public static Script inTurn(Reply... replies) {
        return (index, headers, connection) -> replies[Math.min(index, replies.length - 1)].write(connection);
    }

    /** The response side of one connection. */
    public static final class Connection {

        private static final long PAUSE_MILLIS = 10;

        private static final int MAX_CHUNKS = 500;

        private final OutputStream out;

        private final CountDownLatch clientClosed;

        Connection(OutputStream out, CountDownLatch clientClosed) {
            this.out = out;
            this.clientClosed = clientClosed;
        }

        /**
         * Keeps sending the chunk until a write fails because the client closed the connection, then records that the
         * client closed it. Gives up after {@value #MAX_CHUNKS} chunks, so a client that never closes cannot hang the
         * server.
         */
        void chunkUntilClientCloses(String text) {
            try {
                for (int i = 0; i < MAX_CHUNKS; i++) {
                    chunk(text);
                    Thread.sleep(PAUSE_MILLIS);
                }
            } catch (IOException e) {
                clientClosed.countDown();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        public void head(int status, String contentType) throws IOException {
            write("HTTP/1.1 " + status + " X\r\nContent-Type: " + contentType
                    + "\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n");
        }

        public void chunk(String text) throws IOException {
            chunk(text.getBytes(StandardCharsets.UTF_8));
        }

        void chunk(byte[] bytes) throws IOException {
            out.write((Integer.toHexString(bytes.length) + "\r\n").getBytes(StandardCharsets.US_ASCII));
            out.write(bytes);
            out.write("\r\n".getBytes(StandardCharsets.US_ASCII));
            out.flush();
        }

        /** Ends the body cleanly; returning without calling it drops the connection mid-body. */
        public void end() throws IOException {
            write("0\r\n\r\n");
        }

        private void write(String text) throws IOException {
            out.write(text.getBytes(StandardCharsets.UTF_8));
            out.flush();
        }
    }

    private final ServerSocket socket;

    private final List<Map<String, String>> requests = new CopyOnWriteArrayList<>();

    private final Thread acceptor;

    private final CountDownLatch clientClosed = new CountDownLatch(1);

    public RawServer(Script script) throws IOException {
        socket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        acceptor = Thread.ofVirtual().start(() -> acceptAll(script));
    }

    private void acceptAll(Script script) {
        int index = 0;
        while (!socket.isClosed()) {
            try (Socket client = socket.accept()) {
                Map<String, String> headers = readHead(client);
                requests.add(headers);
                script.respond(index++, headers, new Connection(client.getOutputStream(), clientClosed));
            } catch (IOException e) {
                // Closed socket or a client that went away; the next accept decides.
            }
        }
    }

    private static Map<String, String> readHead(Socket client) throws IOException {
        BufferedReader reader = new BufferedReader(new InputStreamReader(client.getInputStream(),
                StandardCharsets.ISO_8859_1));
        Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        String requestLine = reader.readLine();
        headers.put(":request", requestLine == null ? "" : requestLine);
        int contentLength = 0;
        for (String line = reader.readLine(); line != null && !line.isEmpty(); line = reader.readLine()) {
            int colon = line.indexOf(':');
            String name = line.substring(0, colon).strip();
            String value = line.substring(colon + 1).strip();
            headers.put(name, value);
            if (name.toLowerCase(Locale.ROOT).equals("content-length")) {
                contentLength = Integer.parseInt(value);
            }
        }
        char[] body = new char[contentLength];
        int read = 0;
        while (read < contentLength) {
            int n = reader.read(body, read, contentLength - read);
            if (n < 0) {
                break;
            }
            read += n;
        }
        headers.put(":body", new String(body, 0, read));
        return headers;
    }

    public String url(String path) {
        return "http://127.0.0.1:" + socket.getLocalPort() + path;
    }

    public List<Map<String, String>> requests() {
        return new ArrayList<>(requests);
    }

    /** Tells whether a client closed a connection that {@link Connection#chunkUntilClientCloses} kept writing to. */
    boolean clientClosedWithin(Duration timeout) throws InterruptedException {
        return clientClosed.await(timeout.toMillis(), TimeUnit.MILLISECONDS);
    }

    @Override
    public void close() throws IOException {
        socket.close();
        try {
            acceptor.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
