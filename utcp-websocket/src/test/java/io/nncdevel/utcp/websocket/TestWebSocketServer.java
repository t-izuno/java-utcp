package io.nncdevel.utcp.websocket;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.jspecify.annotations.Nullable;

/**
 * A minimal WebSocket server (RFC 6455) on a loopback port, for tests. It records every opening handshake and lets a
 * test answer it with a connection handler or with a plain HTTP status such as a redirect.
 */
public final class TestWebSocketServer implements AutoCloseable {

    private static final String ACCEPT_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";

    private static final int OP_CONTINUATION = 0x0;

    private static final int OP_TEXT = 0x1;

    private static final int OP_BINARY = 0x2;

    private static final int OP_RESERVED = 0x3;

    private static final int OP_CLOSE = 0x8;

    private static final int OP_PING = 0x9;

    private static final int OP_PONG = 0xA;

    /**
     * An opening handshake as the server received it.
     *
     * @param target the request target, path and query
     * @param headers the headers, keyed by lower-case name
     */
    public record Handshake(String target, Map<String, String> headers) {

        /**
         * Returns a header.
         *
         * @param name the name in any case
         * @return the value, or {@code null}
         */
        @Nullable
        public String header(String name) {
            return headers.get(name.toLowerCase(Locale.ROOT));
        }
    }

    /** Decides how a handshake is answered. */
    public interface Responder {

        /**
         * Answers a handshake.
         *
         * @param handshake the handshake
         * @return the reply
         */
        Reply reply(Handshake handshake);
    }

    /** The answer to a handshake. */
    public sealed interface Reply {
    }

    /**
     * Accepts the connection and runs a handler on it.
     *
     * @param handler the handler
     */
    public record Accept(ConnectionHandler handler) implements Reply {
    }

    /**
     * Answers with an HTTP status instead of upgrading.
     *
     * @param status the status code
     * @param location the {@code Location} header, or {@code null}
     */
    public record Status(int status, @Nullable String location) implements Reply {
    }

    /** Talks to one accepted client. */
    public interface ConnectionHandler {

        /**
         * Handles the connection; the server closes it afterwards.
         *
         * @param connection the connection
         * @throws IOException if reading or writing fails
         * @throws InterruptedException if the thread is interrupted
         */
        void handle(Connection connection) throws IOException, InterruptedException;
    }

    private final ServerSocket serverSocket;

    private final Responder responder;

    private final List<Handshake> handshakes = new CopyOnWriteArrayList<>();

    private final List<Socket> sockets = new CopyOnWriteArrayList<>();

    private final List<Connection> connections = new CopyOnWriteArrayList<>();

    private TestWebSocketServer(Responder responder) throws IOException {
        this.responder = responder;
        this.serverSocket = new ServerSocket();
        serverSocket.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
        Thread.ofVirtual().start(this::acceptLoop);
    }

    /**
     * Starts a server.
     *
     * @param responder answers every handshake
     * @return the running server
     * @throws IOException if the port cannot be opened
     */
    public static TestWebSocketServer start(Responder responder) throws IOException {
        return new TestWebSocketServer(responder);
    }

    /**
     * Starts a server that accepts every handshake with one handler.
     *
     * @param handler the handler
     * @return the running server
     * @throws IOException if the port cannot be opened
     */
    public static TestWebSocketServer accepting(ConnectionHandler handler) throws IOException {
        return new TestWebSocketServer(handshake -> new Accept(handler));
    }

    /**
     * Returns the {@code ws} URL of a path on this server.
     *
     * @param pathAndQuery the path, starting with {@code /}
     * @return the URL
     */
    public String url(String pathAndQuery) {
        return "ws://127.0.0.1:" + port() + pathAndQuery;
    }

    /**
     * Returns the port.
     *
     * @return the port
     */
    public int port() {
        return serverSocket.getLocalPort();
    }

    /**
     * Returns the handshakes received so far.
     *
     * @return the handshakes in arrival order
     */
    public List<Handshake> handshakes() {
        return List.copyOf(handshakes);
    }

    /**
     * Returns the accepted connections so far.
     *
     * @return the connections in arrival order
     */
    public List<Connection> connections() {
        return List.copyOf(connections);
    }

    @Override
    public void close() throws IOException {
        serverSocket.close();
        for (Socket socket : sockets) {
            socket.close();
        }
    }

    private void acceptLoop() {
        while (!serverSocket.isClosed()) {
            try {
                Socket socket = serverSocket.accept();
                sockets.add(socket);
                Thread.ofVirtual().start(() -> serve(socket));
            } catch (IOException e) {
                return;
            }
        }
    }

    private void serve(Socket socket) {
        try (socket) {
            InputStream in = new BufferedInputStream(socket.getInputStream());
            OutputStream out = socket.getOutputStream();
            Handshake handshake = readHandshake(in);
            handshakes.add(handshake);
            Reply reply = responder.reply(handshake);
            if (reply instanceof Status status) {
                String location = status.location() == null ? "" : "Location: " + status.location() + "\r\n";
                out.write(("HTTP/1.1 " + status.status() + " Test\r\n" + location
                        + "Content-Length: 0\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                out.flush();
                return;
            }
            String protocol = handshake.header("Sec-WebSocket-Protocol");
            String protocolLine = protocol == null
                    ? ""
                    : "Sec-WebSocket-Protocol: " + firstToken(protocol)
                            + "\r\n";
            out.write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                    + "Sec-WebSocket-Accept: " + acceptKey(handshake.header("Sec-WebSocket-Key")) + "\r\n"
                    + protocolLine + "\r\n").getBytes(StandardCharsets.US_ASCII));
            out.flush();
            Connection connection = new Connection(in, out);
            connections.add(connection);
            ((Accept) reply).handler().handle(connection);
            connection.close();
        } catch (IOException e) {
            // The client went away; nothing to do for a test server.
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static Handshake readHandshake(InputStream in) throws IOException {
        String requestLine = readLine(in);
        int targetStart = requestLine.indexOf(' ') + 1;
        String target = requestLine.substring(targetStart, requestLine.indexOf(' ', targetStart));
        Map<String, String> headers = new TreeMap<>();
        for (String line = readLine(in); !line.isEmpty(); line = readLine(in)) {
            int colon = line.indexOf(':');
            headers.put(line.substring(0, colon).strip().toLowerCase(Locale.ROOT), line.substring(colon + 1).strip());
        }
        return new Handshake(target, Map.copyOf(headers));
    }

    private static String firstToken(String commaSeparated) {
        int comma = commaSeparated.indexOf(',');
        return (comma < 0 ? commaSeparated : commaSeparated.substring(0, comma)).strip();
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        for (int b = in.read(); b != '\n'; b = in.read()) {
            if (b < 0) {
                throw new EOFException();
            }
            if (b != '\r') {
                line.write(b);
            }
        }
        return line.toString(StandardCharsets.UTF_8);
    }

    private static String acceptKey(@Nullable String key) {
        try {
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            byte[] digest = sha1.digest((key + ACCEPT_GUID).getBytes(StandardCharsets.US_ASCII));
            return Base64.getEncoder().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** One accepted connection, seen from the server. */
    public static final class Connection {

        private final InputStream in;

        private final OutputStream out;

        private volatile boolean closedByPeer;

        private Connection(InputStream in, OutputStream out) {
            this.in = in;
            this.out = out;
        }

        /**
         * Reads the next text message, answering pings on the way.
         *
         * @return the message, or {@code null} when the client closed the connection
         * @throws IOException if reading fails
         */
        @Nullable
        public String receiveText() throws IOException {
            ByteArrayOutputStream message = new ByteArrayOutputStream();
            while (true) {
                int first = readFrameStart();
                if (first < 0) {
                    closedByPeer = true;
                    return null;
                }
                int opcode = first & 0x0F;
                byte[] payload = readPayload();
                if (opcode == OP_CLOSE) {
                    closedByPeer = true;
                    return null;
                }
                if (opcode == OP_PING) {
                    writeFrame(OP_PONG, payload, true);
                    continue;
                }
                if (opcode != OP_TEXT && opcode != OP_CONTINUATION) {
                    continue;
                }
                message.writeBytes(payload);
                if ((first & 0x80) != 0) {
                    return message.toString(StandardCharsets.UTF_8);
                }
            }
        }

        /** Reads the first byte of a frame, or {@code -1} when the connection is gone. */
        private int readFrameStart() throws IOException {
            try {
                return in.read();
            } catch (SocketException e) {
                return -1;
            }
        }

        /**
         * Tells whether the client closed the connection, as seen by the last read.
         *
         * @return {@code true} after the client closed it
         */
        public boolean isClosedByPeer() {
            return closedByPeer;
        }

        /**
         * Sends a text message.
         *
         * @param text the message
         * @throws IOException if writing fails
         */
        public void sendText(String text) throws IOException {
            writeFrame(OP_TEXT, text.getBytes(StandardCharsets.UTF_8), true);
        }

        /**
         * Sends a text message in several fragments.
         *
         * @param fragments the fragments
         * @throws IOException if writing fails
         */
        public void sendFragmentedText(String... fragments) throws IOException {
            for (int i = 0; i < fragments.length; i++) {
                writeFrame(i == 0 ? OP_TEXT : OP_CONTINUATION, fragments[i].getBytes(StandardCharsets.UTF_8),
                        i == fragments.length - 1);
            }
        }

        /**
         * Sends a binary message.
         *
         * @param bytes the message
         * @throws IOException if writing fails
         */
        public void sendBinary(byte[] bytes) throws IOException {
            writeFrame(OP_BINARY, bytes, true);
        }

        /**
         * Sends a frame with a reserved opcode, which a client must treat as a protocol error (RFC 6455, section 5.2).
         *
         * @throws IOException if writing fails
         */
        public void sendReservedOpcodeFrame() throws IOException {
            writeFrame(OP_RESERVED, new byte[0], true);
        }

        /**
         * Sends a close frame.
         *
         * @throws IOException if writing fails
         */
        public void close() throws IOException {
            try {
                writeFrame(OP_CLOSE, new byte[]{0x03, (byte) 0xE8}, true);
            } catch (SocketException e) {
                // Already closed by the client.
            }
        }

        private byte[] readPayload() throws IOException {
            int second = readByte();
            long length = second & 0x7F;
            if (length == 126) {
                length = ((long) readByte() << 8) | readByte();
            } else if (length == 127) {
                length = 0;
                for (int i = 0; i < 8; i++) {
                    length = (length << 8) | readByte();
                }
            }
            byte[] mask = (second & 0x80) != 0 ? in.readNBytes(4) : null;
            byte[] payload = in.readNBytes((int) length);
            if (mask != null) {
                for (int i = 0; i < payload.length; i++) {
                    payload[i] = (byte) (payload[i] ^ mask[i % 4]);
                }
            }
            return payload;
        }

        private int readByte() throws IOException {
            int b = in.read();
            if (b < 0) {
                throw new EOFException();
            }
            return b;
        }

        private synchronized void writeFrame(int opcode, byte[] payload, boolean fin) throws IOException {
            ByteArrayOutputStream frame = new ByteArrayOutputStream();
            frame.write((fin ? 0x80 : 0) | opcode);
            if (payload.length < 126) {
                frame.write(payload.length);
            } else if (payload.length <= 0xFFFF) {
                frame.write(126);
                frame.write(payload.length >>> 8);
                frame.write(payload.length & 0xFF);
            } else {
                frame.write(127);
                for (int i = 7; i >= 0; i--) {
                    frame.write((int) (((long) payload.length >>> (8 * i)) & 0xFF));
                }
            }
            frame.writeBytes(payload);
            out.write(frame.toByteArray());
            out.flush();
        }
    }
}
