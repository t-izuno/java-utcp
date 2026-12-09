package io.nncdevel.utcp.socket;

import io.nncdevel.utcp.exception.UtcpException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Objects;

/**
 * Frames TCP requests and reads framed responses.
 *
 * <p>
 * Length-prefix and delimiter framing apply to both directions: the request carries the same prefix or delimiter that
 * marks the end of the response. Fixed-length and stream framing send the request as is. {@code max_response_size} caps
 * every strategy except fixed length, whose length the template states itself: a length prefix or a missing delimiter
 * could otherwise make the client buffer whatever the server sends. A response that would exceed the cap, or a
 * connection that closes before the frame is complete, fails the call; a partial response is never returned as a
 * result.
 */
final class TcpFraming {

    private static final int BYTE_MASK = 0xFF;

    private static final int RADIX_HEX = 16;

    private static final int RADIX_OCTAL = 8;

    private static final int MAX_OCTAL_DIGITS = 3;

    private static final int HEX_BYTE_DIGITS = 2;

    private static final int UNICODE_SHORT_DIGITS = 4;

    private static final int UNICODE_LONG_DIGITS = 8;

    private static final int INITIAL_BUFFER = 1024;

    private TcpFraming() {
        throw new AssertionError("not instantiable");
    }

    /**
     * Frames a request.
     *
     * @param message the request
     * @param template the call template with the framing settings
     * @return the bytes to send
     * @throws UtcpException if the request is too long for the length prefix
     */
    static byte[] encode(byte[] message, TcpCallTemplate template) {
        return switch (template.framingStrategy()) {
            case LENGTH_PREFIX -> withLengthPrefix(message, template);
            case DELIMITER -> {
                byte[] delimiter = delimiter(template);
                byte[] framed = Arrays.copyOf(message, message.length + delimiter.length);
                System.arraycopy(delimiter, 0, framed, message.length, delimiter.length);
                yield framed;
            }
            case FIXED_LENGTH, STREAM -> message;
        };
    }

    /**
     * Reads one framed response.
     *
     * @param in the input of the connection
     * @param template the call template with the framing settings
     * @return the response without its prefix or delimiter
     * @throws UtcpException if the connection closes before the frame is complete or the response exceeds
     *     {@code max_response_size}
     * @throws IOException if reading fails or times out
     */
    static byte[] read(InputStream in, TcpCallTemplate template) throws IOException {
        return switch (template.framingStrategy()) {
            case LENGTH_PREFIX -> readLengthPrefixed(in, template);
            case DELIMITER -> readDelimited(in, delimiter(template), template.maxResponseSize());
            case FIXED_LENGTH -> readExactly(in, Objects.requireNonNull(template.fixedMessageLength()), "message");
            case STREAM -> readToEnd(in, template.maxResponseSize());
        };
    }

    /**
     * Returns the delimiter bytes of a template, with escape sequences interpreted when the template asks for it.
     *
     * @param template the call template
     * @return the delimiter encoded as UTF-8
     */
    static byte[] delimiter(TcpCallTemplate template) {
        if (template.interpretEscapeSequences()) {
            return interpretEscapes(template.messageDelimiter()).getBytes(StandardCharsets.UTF_8);
        }
        return template.messageDelimiter().getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Interprets backslash escape sequences: {@code \\}, {@code \'}, {@code \"}, {@code \a}, {@code \b}, {@code \f},
     * {@code \n}, {@code \r}, {@code \t}, {@code \v}, a backslash followed by one to three octal digits, {@code \x}
     * followed by two hexadecimal digits, and {@code \}{@code u} or {@code \U} followed by four or eight hexadecimal
     * digits. These are the escapes that manuals written for other UTCP implementations use in
     * {@code message_delimiter}. Any other backslash, and an escape with too few digits, is kept literally.
     *
     * @param text the text
     * @return the text with escape sequences replaced
     */
    static String interpretEscapes(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c != '\\' || i + 1 >= text.length()) {
                sb.append(c);
                i++;
                continue;
            }
            i = appendEscape(text, i + 1, sb);
        }
        return sb.toString();
    }

    /** Appends the escape that starts after a backslash at {@code start} and returns the index after it. */
    private static int appendEscape(String text, int start, StringBuilder sb) {
        char e = text.charAt(start);
        String simple = switch (e) {
            case '\\' -> "\\";
            case '\'' -> "'";
            case '"' -> "\"";
            case 'a' -> "\u0007";
            case 'b' -> "\b";
            case 'f' -> "\f";
            case 'n' -> "\n";
            case 'r' -> "\r";
            case 't' -> "\t";
            case 'v' -> "\u000B";
            default -> null;
        };
        if (simple != null) {
            sb.append(simple);
            return start + 1;
        }
        int digits = switch (e) {
            case 'x' -> HEX_BYTE_DIGITS;
            case 'u' -> UNICODE_SHORT_DIGITS;
            case 'U' -> UNICODE_LONG_DIGITS;
            default -> 0;
        };
        if (digits > 0) {
            return appendCodePoint(text, start + 1, digits, RADIX_HEX, sb, start - 1);
        }
        if (Character.digit(e, RADIX_OCTAL) >= 0) {
            int end = start;
            while (end < text.length() && end - start < MAX_OCTAL_DIGITS
                    && Character.digit(text.charAt(end), RADIX_OCTAL) >= 0) {
                end++;
            }
            sb.appendCodePoint(Integer.parseInt(text.substring(start, end), RADIX_OCTAL));
            return end;
        }
        sb.append('\\');
        return start;
    }

    private static int appendCodePoint(String text, int start, int digits, int radix, StringBuilder sb,
            int backslash) {
        int end = start + digits;
        if (end > text.length()) {
            sb.append('\\');
            return backslash + 1;
        }
        int codePoint = parseCodePoint(text.substring(start, end), radix);
        if (!Character.isValidCodePoint(codePoint)) {
            sb.append('\\');
            return backslash + 1;
        }
        sb.appendCodePoint(codePoint);
        return end;
    }

    /** Parses the digits of an escape sequence, or returns {@code -1} when one of them is not a digit. */
    private static int parseCodePoint(String number, int radix) {
        if (!number.chars().allMatch(ch -> Character.digit(ch, radix) >= 0)) {
            return -1;
        }
        return Integer.parseUnsignedInt(number, radix);
    }

    private static byte[] withLengthPrefix(byte[] message, TcpCallTemplate template) {
        int prefixBytes = template.lengthPrefixBytes();
        if (prefixBytes < Integer.BYTES && message.length >>> (Byte.SIZE * prefixBytes) != 0) {
            throw new UtcpException("The request of " + message.length + " bytes does not fit a " + prefixBytes
                    + "-byte length prefix");
        }
        ByteBuffer buffer = ByteBuffer.allocate(prefixBytes + message.length).order(template.lengthPrefixEndian());
        switch (prefixBytes) {
            case Byte.BYTES -> buffer.put((byte) message.length);
            case Short.BYTES -> buffer.putShort((short) message.length);
            case Integer.BYTES -> buffer.putInt(message.length);
            default -> buffer.putLong(message.length);
        }
        return buffer.put(message).array();
    }

    private static byte[] readLengthPrefixed(InputStream in, TcpCallTemplate template) throws IOException {
        int prefixBytes = template.lengthPrefixBytes();
        ByteBuffer prefix = ByteBuffer.wrap(readExactly(in, prefixBytes, "length prefix"))
                .order(template.lengthPrefixEndian());
        long length = switch (prefixBytes) {
            case Byte.BYTES -> prefix.get() & BYTE_MASK;
            case Short.BYTES -> Short.toUnsignedLong(prefix.getShort());
            case Integer.BYTES -> Integer.toUnsignedLong(prefix.getInt());
            default -> prefix.getLong();
        };
        // A negative eight-byte length is an unsigned value above Long.MAX_VALUE, so it exceeds any limit too.
        if (length < 0 || length > template.maxResponseSize()) {
            throw tooLarge(template.maxResponseSize());
        }
        return readExactly(in, (int) length, "message");
    }

    /**
     * Reads bytes until the delimiter. The bytes held never exceed {@code maxResponseSize} plus the delimiter length;
     * the sum is computed in {@code long} and capped at {@link Integer#MAX_VALUE}, because in {@code int} it overflows
     * for a limit near {@link Integer#MAX_VALUE}, and no array can be larger anyway.
     */
    private static byte[] readDelimited(InputStream in, byte[] delimiter, int maxResponseSize) throws IOException {
        int limit = (int) Math.min((long) maxResponseSize + delimiter.length, Integer.MAX_VALUE);
        byte[] buffer = new byte[Math.min(INITIAL_BUFFER, limit)];
        int size = 0;
        while (true) {
            int b = in.read();
            if (b < 0) {
                throw new UtcpException("The connection closed before the message delimiter arrived");
            }
            if (size == limit) {
                throw tooLarge(maxResponseSize);
            }
            if (size == buffer.length) {
                buffer = Arrays.copyOf(buffer, (int) Math.min(2L * buffer.length, limit));
            }
            buffer[size++] = (byte) b;
            if (size >= delimiter.length && Arrays.equals(buffer, size - delimiter.length, size, delimiter, 0,
                    delimiter.length)) {
                return Arrays.copyOf(buffer, size - delimiter.length);
            }
        }
    }

    /**
     * Reads until the server closes the connection. One byte past the limit is probed with a separate read rather than
     * by reading {@code maxResponseSize + 1} bytes, which overflows for a limit of {@link Integer#MAX_VALUE}.
     */
    private static byte[] readToEnd(InputStream in, int maxResponseSize) throws IOException {
        byte[] bytes = in.readNBytes(maxResponseSize);
        if (bytes.length == maxResponseSize && in.read() >= 0) {
            throw tooLarge(maxResponseSize);
        }
        return bytes;
    }

    private static byte[] readExactly(InputStream in, int length, String what) throws IOException {
        byte[] bytes = in.readNBytes(length);
        if (bytes.length < length) {
            throw new UtcpException("The connection closed after " + bytes.length + " of " + length + " bytes of the "
                    + what);
        }
        return bytes;
    }

    private static UtcpException tooLarge(int maxResponseSize) {
        return new UtcpException("The response exceeds max_response_size (" + maxResponseSize + " bytes)");
    }
}
