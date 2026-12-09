package io.nncdevel.utcp.http;

import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.json.JsonCodec;
import java.io.IOException;
import java.io.InputStream;
import java.util.NoSuchElementException;
import org.jspecify.annotations.Nullable;

/**
 * The results of an SSE tool call: the {@code data} of each event, parsed as JSON when it is valid JSON and returned as
 * a string otherwise.
 *
 * <p>
 * Reconnection follows the SSE protocol page ("Error Handling" and "Implementation Notes"): when allowed and an
 * established stream drops, the stream waits the reconnection time (the template's {@code retry_timeout}, replaced by
 * the server's last {@code retry:} value, at most {@link #MAX_RECONNECT_DELAY_MS}), reconnects with
 * {@code Last-Event-ID}, and gives up after {@link #MAX_RECONNECT_ATTEMPTS} reconnects in the whole call. A reconnect
 * handshake that fails with an I/O error or an HTTP error status counts as one attempt and is retried. A clean end of
 * stream ends the iteration. Not thread-safe.
 */
final class SseEventStream implements ToolStream {

    /** Reconnects allowed per call. */
    static final int MAX_RECONNECT_ATTEMPTS = 5;

    /** The total limit of a stream whose caller consumes the events one at a time and keeps none. */
    static final long NO_TOTAL_LIMIT = Long.MAX_VALUE;

    /** The longest wait before a reconnect, in milliseconds. */
    static final long MAX_RECONNECT_DELAY_MS = 60_000;

    private final Connector connector;

    private final JsonCodec codec;

    private final @Nullable String eventType;

    private final boolean reconnect;

    private final Sleeper sleeper;

    private long remainingChars;

    private SseEventReader reader;

    private long retryDelayMs;

    private int reconnectAttempts;

    private boolean pending;

    private @Nullable Object pendingValue;

    private boolean finished;

    /**
     * Opens the first connection. A failure here is never retried.
     *
     * @param connector opens a connection
     * @param codec parses event data
     * @param eventType the only event type delivered, or {@code null} for all
     * @param reconnect whether a dropped stream is reopened
     * @param retryDelayMs the initial reconnection time in milliseconds
     * @param sleeper waits before a reconnect
     * @param maxTotalChars the most characters of event data the delivered events may hold together: the memory limit
     *     when the caller keeps every event, {@link #NO_TOTAL_LIMIT} when it consumes them one at a time
     * @throws IOException if the connection cannot be opened
     * @throws InterruptedException if the thread is interrupted
     * @throws UtcpException if the server refuses the request or does not send an event stream
     */
    SseEventStream(Connector connector, JsonCodec codec, @Nullable String eventType, boolean reconnect,
            long retryDelayMs, Sleeper sleeper, long maxTotalChars) throws IOException, InterruptedException {
        this.connector = connector;
        this.codec = codec;
        this.eventType = eventType;
        this.reconnect = reconnect;
        this.retryDelayMs = retryDelayMs;
        this.sleeper = sleeper;
        this.remainingChars = maxTotalChars;
        this.reader = new SseEventReader(connector.connect(null), null);
    }

    @Override
    public boolean hasNext() {
        while (!pending && !finished) {
            readNext();
        }
        return pending;
    }

    @Override
    public @Nullable Object next() {
        if (!hasNext()) {
            throw new NoSuchElementException();
        }
        pending = false;
        Object value = pendingValue;
        pendingValue = null;
        return value;
    }

    @Override
    public void close() {
        if (!finished) {
            finished = true;
            HttpResponses.closeQuietly(reader);
        }
    }

    private void readNext() {
        SseEventReader.SseEvent event;
        try {
            event = reader.next();
        } catch (IOException e) {
            if (finished) {
                return;
            }
            reconnectAfter(e);
            return;
        } catch (UtcpException e) {
            // A malformed stream is not retried; release the connection before reporting it.
            close();
            throw e;
        }
        Long serverRetry = reader.retry();
        if (serverRetry != null) {
            retryDelayMs = serverRetry;
        }
        if (event == null) {
            close();
            return;
        }
        if (eventType == null || eventType.equals(event.type())) {
            deliver(event.data());
        }
    }

    private void deliver(String data) {
        remainingChars -= data.length();
        if (remainingChars < 0) {
            close();
            throw new UtcpException("The data of the SSE events is longer than " + HttpResponses.MAX_BODY_SIZE
                    + " characters in total");
        }
        pendingValue = HttpResponses.parseJsonOrText(codec, data);
        pending = true;
    }

    private void reconnectAfter(IOException cause) {
        String lastEventId = reader.lastEventId();
        HttpResponses.closeQuietly(reader);
        if (!reconnect) {
            finished = true;
            throw new UtcpException("SSE connection lost: " + cause.getMessage(), cause);
        }
        IOException lastFailure = cause;
        while (true) {
            reconnectAttempts++;
            if (reconnectAttempts > MAX_RECONNECT_ATTEMPTS) {
                finished = true;
                throw new UtcpException("SSE connection lost and " + MAX_RECONNECT_ATTEMPTS
                        + " reconnects failed: " + lastFailure.getMessage(), lastFailure);
            }
            try {
                sleeper.sleep(Math.min(retryDelayMs, MAX_RECONNECT_DELAY_MS));
                reader = new SseEventReader(connector.connect(lastEventId), lastEventId);
                return;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                finished = true;
                throw new UtcpException("SSE reconnect was interrupted", e);
            } catch (IOException e) {
                // A failed reconnect counts as one attempt and is retried; the latest I/O error is reported.
                lastFailure = e;
            } catch (HandshakeStatusException e) {
                // A failed reconnect handshake counts as one attempt and is retried.
            }
        }
    }

    /** Opens an SSE connection. */
    @FunctionalInterface
    interface Connector {

        /**
         * Sends the request and checks the response.
         *
         * @param lastEventId the id to send as {@code Last-Event-ID}, or {@code null}
         * @return the event stream body
         * @throws IOException if sending or receiving fails
         * @throws InterruptedException if the thread is interrupted
         * @throws HandshakeStatusException if the server answers with an error status
         * @throws UtcpException if the server does not send an event stream or the request crosses the trust boundary
         */
        InputStream connect(@Nullable String lastEventId) throws IOException, InterruptedException;
    }

    /** Waits before a reconnect; the protocol passes {@link Thread#sleep(long)}. */
    @FunctionalInterface
    interface Sleeper {

        /**
         * Waits.
         *
         * @param millis how long to wait, in milliseconds
         * @throws InterruptedException if the thread is interrupted
         */
        void sleep(long millis) throws InterruptedException;
    }

    /** Thrown by a {@link Connector} for an error status, which a reconnect may retry. */
    static final class HandshakeStatusException extends UtcpException {

        private static final long serialVersionUID = 1L;

        /**
         * Wraps a status error.
         *
         * @param cause the status error with its message
         */
        HandshakeStatusException(UtcpException cause) {
            super(String.valueOf(cause.getMessage()), cause);
        }
    }
}
