package io.nncdevel.utcp.websocket;

import io.nncdevel.utcp.exception.UtcpException;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.Nullable;

/**
 * One open WebSocket connection, with the received messages queued for a reading thread.
 *
 * <p>
 * The JDK invokes the listener methods one at a time, so the fragment buffers need no locking; whole messages, the
 * close of the connection, and errors are handed to the reader through a blocking queue.
 */
final class WebSocketSession implements WebSocket.Listener, AutoCloseable {

    /** How long {@link #close()} waits for the close frame to be written before the connection is aborted. */
    private static final Duration CLOSE_TIMEOUT = Duration.ofSeconds(5);

    /** Something the server sent or that happened to the connection. */
    sealed interface Event {
    }

    /**
     * A complete text message.
     *
     * @param text the text
     */
    record TextMessage(String text) implements Event {
    }

    /** A complete binary message. A class rather than a record, because a record would expose its array. */
    static final class BinaryMessage implements Event {

        private final byte[] bytes;

        /**
         * Creates a message.
         *
         * @param bytes the bytes; copied
         */
        BinaryMessage(byte[] bytes) {
            this.bytes = bytes.clone();
        }

        /**
         * Returns the bytes.
         *
         * @return a copy of the bytes
         */
        byte[] bytes() {
            return bytes.clone();
        }
    }

    /**
     * The server closed the connection.
     *
     * @param statusCode the close status code
     * @param reason the close reason
     */
    record Closed(int statusCode, String reason) implements Event {
    }

    /**
     * The connection failed.
     *
     * @param error the error
     */
    record Failed(Throwable error) implements Event {
    }

    private final BlockingQueue<Event> events = new LinkedBlockingQueue<>();

    private final StringBuilder textFragments = new StringBuilder();

    private final ByteArrayOutputStream binaryFragments = new ByteArrayOutputStream();

    private volatile @Nullable WebSocket webSocket;

    private volatile @Nullable URI uri;

    private volatile boolean ended;

    /** Creates a session that is not open yet; {@link #opened} records the connection after the handshake. */
    WebSocketSession() {
        // The listener receives events once the handshake completes.
    }

    @Override
    public void onOpen(WebSocket socket) {
        socket.request(1);
    }

    @Override
    public @Nullable CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
        textFragments.append(data);
        if (last) {
            events.add(new TextMessage(textFragments.toString()));
            textFragments.setLength(0);
        }
        socket.request(1);
        return null;
    }

    @Override
    public @Nullable CompletionStage<?> onBinary(WebSocket socket, ByteBuffer data, boolean last) {
        byte[] chunk = new byte[data.remaining()];
        data.get(chunk);
        binaryFragments.writeBytes(chunk);
        if (last) {
            events.add(new BinaryMessage(binaryFragments.toByteArray()));
            binaryFragments.reset();
        }
        socket.request(1);
        return null;
    }

    @Override
    public @Nullable CompletionStage<?> onClose(WebSocket socket, int statusCode, String reason) {
        ended = true;
        events.add(new Closed(statusCode, reason));
        return null;
    }

    @Override
    public void onError(WebSocket socket, Throwable error) {
        ended = true;
        events.add(new Failed(error));
    }

    /**
     * Records the connection after a successful opening handshake.
     *
     * @param socket the connection
     * @param finalUri the URL the connection was opened to, after redirects
     */
    void opened(WebSocket socket, URI finalUri) {
        this.webSocket = socket;
        this.uri = finalUri;
    }

    /**
     * Returns the URL the connection was opened to, after redirects.
     *
     * @return the final URL
     */
    URI uri() {
        return Objects.requireNonNull(uri, "the session is not open");
    }

    /**
     * Tells whether the connection can still carry a request and its response.
     *
     * @return {@code false} once the server closed the connection, it failed, or the output was closed
     */
    boolean isUsable() {
        WebSocket socket = webSocket;
        return socket != null && !ended && !socket.isOutputClosed() && !socket.isInputClosed();
    }

    /** Drops messages that arrived while nobody was waiting, such as unsolicited pushes between two calls. */
    void discardPendingMessages() {
        events.removeIf(event -> event instanceof TextMessage || event instanceof BinaryMessage);
    }

    /**
     * Sends a text message.
     *
     * @param text the message
     * @param timeout how long to wait until the message is written
     * @throws UtcpException if the message cannot be sent in time
     * @throws InterruptedException if the thread is interrupted
     */
    void sendText(String text, Duration timeout) throws InterruptedException {
        WebSocket socket = Objects.requireNonNull(webSocket, "the session is not open");
        try {
            socket.sendText(text, true).get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            throw new UtcpException("Could not send the WebSocket message",
                    Objects.requireNonNullElse(e.getCause(), e));
        } catch (TimeoutException e) {
            throw new UtcpException("Sending the WebSocket message timed out after " + timeout.toSeconds() + " s", e);
        }
    }

    /**
     * Waits for the next event.
     *
     * @param timeout how long to wait
     * @return the event
     * @throws UtcpException if nothing arrives in time
     * @throws InterruptedException if the thread is interrupted
     */
    Event nextEvent(Duration timeout) throws InterruptedException {
        Event event = events.poll(timeout.toMillis(), TimeUnit.MILLISECONDS);
        if (event == null) {
            throw new UtcpException("No WebSocket message arrived within " + timeout.toSeconds() + " s");
        }
        return event;
    }

    /** Sends a normal close frame, if the output is still open, and releases the connection. */
    @Override
    public void close() {
        ended = true;
        WebSocket socket = webSocket;
        if (socket == null) {
            return;
        }
        try {
            if (!socket.isOutputClosed()) {
                socket.sendClose(WebSocket.NORMAL_CLOSURE, "").get(CLOSE_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException e) {
            // The connection is aborted below either way; a failed close frame changes nothing for the caller.
        } finally {
            socket.abort();
        }
    }
}
