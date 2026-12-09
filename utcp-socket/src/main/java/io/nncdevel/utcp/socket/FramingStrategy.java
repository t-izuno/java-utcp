package io.nncdevel.utcp.socket;

import java.util.Locale;

/** How the end of a TCP message is recognized. */
public enum FramingStrategy {
    /** Each message is preceded by its length as an unsigned integer of {@code length_prefix_bytes} bytes. */
    LENGTH_PREFIX,
    /** Each message is followed by {@code message_delimiter}. */
    DELIMITER,
    /** The response has exactly {@code fixed_message_length} bytes; the request is sent unframed. */
    FIXED_LENGTH,
    /** The response is everything the server sends until it closes the connection; the request is sent unframed. */
    STREAM;

    /**
     * Returns the JSON value of this strategy.
     *
     * @return {@code length_prefix}, {@code delimiter}, {@code fixed_length}, or {@code stream}
     */
    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }
}
