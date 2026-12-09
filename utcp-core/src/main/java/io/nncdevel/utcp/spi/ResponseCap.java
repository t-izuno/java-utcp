package io.nncdevel.utcp.spi;

/**
 * The cap shared by the communication protocols on what one call holds in memory.
 *
 * <p>
 * A response, a file, a process output, or a message is read whole before it is parsed, so a server or a file that
 * sends more than this makes the client fail the call instead of buffering it. Every protocol uses this one value, so
 * that the same manual fails alike whichever protocol carries it, and a caller learns one limit rather than one per
 * protocol.
 */
public final class ResponseCap {

    /**
     * The largest amount one call holds in memory: 16 MiB. Bytes are counted for binary content and for each stream
     * read as bytes; characters are counted for text messages, NDJSON lines, and SSE events, where the protocol reads
     * decoded text.
     */
    public static final int MAX_BUFFERED_BYTES = 16 * 1024 * 1024;

    private ResponseCap() {
        throw new AssertionError("not instantiable");
    }
}
