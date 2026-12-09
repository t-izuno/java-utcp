package io.nncdevel.utcp.http;

import io.nncdevel.utcp.exception.UtcpException;
import java.io.BufferedReader;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import org.jspecify.annotations.Nullable;

/**
 * Parses the {@code text/event-stream} format as defined by the HTML Living Standard, section 9.2.6 "Interpreting an
 * event stream": UTF-8, lines ended by CR, LF, or CRLF, a leading byte order mark ignored, {@code :} comments,
 * {@code data}, {@code event}, {@code id} (ignored when it contains NUL), and {@code retry} (ASCII digits only). An
 * event is dispatched at a blank line when it has data; an unterminated event at the end of the stream is discarded.
 *
 * <p>
 * An event that grows beyond {@link #MAX_EVENT_CHARS} characters without a blank line fails the stream, as the SSE
 * protocol page requires for a malformed stream. Not thread-safe.
 */
final class SseEventReader implements Closeable {

    /** The largest event, in characters, before the stream is treated as malformed (16 MiB). */
    static final int MAX_EVENT_CHARS = HttpResponses.MAX_BODY_SIZE;

    private static final char BYTE_ORDER_MARK = (char) 0xFEFF;

    private static final String DEFAULT_EVENT_TYPE = "message";

    private final BufferedReader reader;

    private final StringBuilder line = new StringBuilder();

    private final StringBuilder data = new StringBuilder();

    private @Nullable String eventType;

    private @Nullable String lastEventId;

    private @Nullable Long retry;

    private int eventChars;

    private boolean firstChar = true;

    private boolean afterCarriageReturn;

    /**
     * Creates a reader.
     *
     * @param stream the response body; closed by {@link #close()}
     * @param lastEventId the last event id of a previous connection, or {@code null}
     */
    SseEventReader(InputStream stream, @Nullable String lastEventId) {
        this.reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
        this.lastEventId = lastEventId;
    }

    /**
     * Reads up to the next dispatched event.
     *
     * @return the event, or {@code null} at the end of the stream
     * @throws IOException if reading fails, for example because the connection dropped
     * @throws UtcpException if an event exceeds {@link #MAX_EVENT_CHARS}
     */
    @Nullable
    SseEvent next() throws IOException {
        while (true) {
            int c = reader.read();
            if (c < 0) {
                return null;
            }
            SseEvent event = accept((char) c);
            if (event != null) {
                return event;
            }
        }
    }

    /** Consumes one character and returns the event it completes, if any. */
    private @Nullable SseEvent accept(char ch) {
        if (isSkipped(ch)) {
            return null;
        }
        afterCarriageReturn = ch == '\r';
        if (ch == '\r' || ch == '\n') {
            SseEvent event = processLine(line.toString());
            line.setLength(0);
            return event;
        }
        line.append(ch);
        if (++eventChars > MAX_EVENT_CHARS) {
            throw new UtcpException("SSE event exceeded " + MAX_EVENT_CHARS
                    + " characters without a blank-line delimiter");
        }
        return null;
    }

    /** Tells whether a character is a leading byte order mark or the LF of a CRLF pair. */
    private boolean isSkipped(char ch) {
        boolean first = firstChar;
        firstChar = false;
        if (first && ch == BYTE_ORDER_MARK) {
            return true;
        }
        if (ch == '\n' && afterCarriageReturn) {
            afterCarriageReturn = false;
            return true;
        }
        return false;
    }

    /**
     * Returns the id of the last event, which a reconnection sends as {@code Last-Event-ID}.
     *
     * @return the id, or {@code null} when no event carried one
     */
    @Nullable
    String lastEventId() {
        return lastEventId;
    }

    /**
     * Returns the reconnection time sent by the server.
     *
     * @return the time in milliseconds, or {@code null} when the server sent none
     */
    @Nullable
    Long retry() {
        return retry;
    }

    @Override
    public void close() throws IOException {
        reader.close();
    }

    private @Nullable SseEvent processLine(String text) {
        if (text.isEmpty()) {
            return dispatch();
        }
        if (text.charAt(0) == ':') {
            return null;
        }
        int colon = text.indexOf(':');
        if (colon < 0) {
            applyField(text, "");
            return null;
        }
        String value = text.substring(colon + 1);
        if (value.startsWith(" ")) {
            value = value.substring(1);
        }
        applyField(text.substring(0, colon), value);
        return null;
    }

    private void applyField(String field, String value) {
        switch (field) {
            case "data" -> data.append(value).append('\n');
            case "event" -> eventType = value;
            case "id" -> setLastEventId(value);
            case "retry" -> setRetry(value);
            default -> {
                // Unknown fields are ignored by the standard.
            }
        }
    }

    private void setLastEventId(String value) {
        if (value.indexOf('\0') < 0) {
            lastEventId = value;
        }
    }

    private void setRetry(String value) {
        if (value.isEmpty() || !value.chars().allMatch(ch -> ch >= '0' && ch <= '9')) {
            return;
        }
        try {
            retry = Long.parseLong(value);
        } catch (NumberFormatException e) {
            // More digits than a long holds: the standard ignores values it cannot use.
        }
    }

    private @Nullable SseEvent dispatch() {
        eventChars = 0;
        String type = eventType;
        if (type == null || type.isEmpty()) {
            type = DEFAULT_EVENT_TYPE;
        }
        eventType = null;
        if (data.isEmpty()) {
            return null;
        }
        String payload = data.substring(0, data.length() - 1);
        data.setLength(0);
        return new SseEvent(type, payload);
    }

    /**
     * A dispatched event.
     *
     * @param type the event type, {@code message} when the event named none
     * @param data the data lines joined with LF
     */
    record SseEvent(String type, String data) {
    }
}
