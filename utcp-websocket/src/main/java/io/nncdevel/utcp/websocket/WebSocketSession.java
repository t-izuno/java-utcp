package io.nncdevel.utcp.websocket;

import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.spi.ResponseCap;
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
 *
 * <p>
 * Reading is demand driven: the session asks the JDK for the next message only when the reader has taken (or discarded)
 * the one before, so at most {@value #QUEUED_MESSAGES} complete message waits in the queue, besides the one being
 * assembled from its fragments. A message, counted in characters for text and in bytes for binary, may be at most
 * {@value #MAX_MESSAGE_SIZE} long (16 MiB, the limit of the other protocols); a longer one fails the session and aborts
 * the connection instead of being buffered. Requesting every frame as it arrives would let a server that sends faster
 * than the caller reads fill the memory of the client.
 */
final class WebSocketSession implements WebSocket.Listener, AutoCloseable {

    /** How long {@link #close()} waits for the close frame to be written before the connection is aborted. */
    private static final Duration CLOSE_TIMEOUT = Duration.ofSeconds(5);

    /** The longest message accepted: characters of a text message, bytes of a binary message. */
    static final int MAX_MESSAGE_SIZE = ResponseCap.MAX_BUFFERED_BYTES;

    /** The number of complete messages the queue holds at most before the reader takes one. */
    static final int QUEUED_MESSAGES = 1;

    /** Something the server sent or that happened to the connection. */
    sealed interface Event {
    }

    /** A complete message. */
    sealed interface Message extends Event {
    }

    /**
     * A complete text message.
     *
     * @param text the text
     */
    record TextMessage(String text) implements Message {
    }

    /** A complete binary message. A class rather than a record, because a record would expose its array. */
    static final class BinaryMessage implements Message {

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

    /** Holds the queued messages and the one event that ends the connection. */
    private final BlockingQueue<Event> events = new LinkedBlockingQueue<>(QUEUED_MESSAGES + 1);

    private final StringBuilder textFragments = new StringBuilder();

    private final ByteArrayOutputStream binaryFragments = new ByteArrayOutputStream();

    private volatile @Nullable WebSocket webSocket;

    private volatile @Nullable URI uri;

    private volatile boolean ended;

    private volatile boolean abandoned;

    /** Set once the event that ends the connection is queued, so that a second one cannot overflow the queue. */
    private boolean terminated;

    /** Creates a session that is not open yet; {@link #opened} records the connection after the handshake. */
    WebSocketSession() {
        // The listener receives events once the handshake completes.
    }

    @Override
    public void onOpen(WebSocket socket) {
        webSocket = socket;
        if (abandoned) {
            socket.abort();
            return;
        }
        socket.request(QUEUED_MESSAGES);
    }

    /**
     * Gives up a handshake that timed out or was interrupted. Cancelling the future of the handshake does not stop the
     * JDK from completing it, so a connection that opens afterwards is aborted here rather than left open with nobody
     * reading it.
     */
    void abandon() {
        abandoned = true;
        WebSocket socket = webSocket;
        if (socket != null) {
            socket.abort();
        }
    }

    @Override
    public @Nullable CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
        if ((long) textFragments.length() + data.length() > MAX_MESSAGE_SIZE) {
            textFragments.setLength(0);
            failTooLarge(socket, "characters");
            return null;
        }
        textFragments.append(data);
        if (!last) {
            socket.request(1);
            return null;
        }
        events.add(new TextMessage(textFragments.toString()));
        textFragments.setLength(0);
        return null;
    }

    @Override
    public @Nullable CompletionStage<?> onBinary(WebSocket socket, ByteBuffer data, boolean last) {
        if ((long) binaryFragments.size() + data.remaining() > MAX_MESSAGE_SIZE) {
            binaryFragments.reset();
            failTooLarge(socket, "bytes");
            return null;
        }
        byte[] chunk = new byte[data.remaining()];
        data.get(chunk);
        binaryFragments.writeBytes(chunk);
        if (!last) {
            socket.request(1);
            return null;
        }
        events.add(new BinaryMessage(binaryFragments.toByteArray()));
        binaryFragments.reset();
        return null;
    }

    @Override
    public @Nullable CompletionStage<?> onClose(WebSocket socket, int statusCode, String reason) {
        terminate(new Closed(statusCode, reason));
        return null;
    }

    @Override
    public void onError(WebSocket socket, Throwable error) {
        terminate(new Failed(error));
    }

    private void failTooLarge(WebSocket socket, String unit) {
        terminate(new Failed(new UtcpException("The WebSocket message is longer than " + MAX_MESSAGE_SIZE + " "
                + unit)));
        socket.abort();
    }

    private void terminate(Event event) {
        ended = true;
        if (!terminated) {
            terminated = true;
            events.add(event);
        }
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
        WebSocket socket = Objects.requireNonNull(webSocket, "the session is not open");
        return !ended && !socket.isOutputClosed() && !socket.isInputClosed();
    }

    /** Drops messages that arrived while nobody was waiting, such as unsolicited pushes between two calls. */
    void discardPendingMessages() {
        int discarded = 0;
        while (events.peek() instanceof Message) {
            events.remove();
            discarded++;
        }
        requestMessages(discarded);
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
        if (event instanceof Message) {
            requestMessages(1);
        }
        return event;
    }

    /** Asks for more messages now that the queue has room for them. */
    private void requestMessages(int count) {
        if (count > 0) {
            Objects.requireNonNull(webSocket, "the session is not open").request(count);
        }
    }

    /** Sends a normal close frame, if the output is still open, and releases the connection. */
    @Override
    public void close() {
        ended = true;
        WebSocket socket = Objects.requireNonNull(webSocket, "the session is not open");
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
