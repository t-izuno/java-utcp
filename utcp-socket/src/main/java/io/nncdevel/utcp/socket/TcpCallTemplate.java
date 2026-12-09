package io.nncdevel.utcp.socket;

import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.auth.Auth;
import java.nio.ByteOrder;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Call template of the {@code tcp} protocol.
 *
 * <p>
 * TCP tools take no authentication, so {@link #auth()} is always {@code null}.
 *
 * @param name the name of the call template; for a manual call template, the manual name
 * @param host the host name or IP address of the server
 * @param port the port of the server, 1 to 65535
 * @param requestDataFormat how the arguments become the request
 * @param requestDataTemplate the template of a {@link RequestDataFormat#TEXT} request, or {@code null} for JSON
 * @param responseByteFormat the charset that decodes the response, such as {@code utf-8}, or {@code null} to return the
 *     raw bytes as a Base64 string
 * @param framingStrategy how the end of a message is recognized
 * @param lengthPrefixBytes the size of the length prefix in bytes: 1, 2, 4, or 8
 * @param lengthPrefixEndian the byte order of the length prefix
 * @param messageDelimiter the delimiter of {@link FramingStrategy#DELIMITER} framing; not empty
 * @param interpretEscapeSequences whether escape sequences such as {@code \n} or {@code \x00} in the delimiter are
 *     interpreted
 * @param fixedMessageLength the response length of {@link FramingStrategy#FIXED_LENGTH} framing, or {@code null} for
 *     the other strategies
 * @param maxResponseSize the largest response accepted, in bytes; positive
 * @param timeout the timeout in milliseconds for the whole exchange: connecting, sending, and reading; positive
 * @param allowedCommunicationProtocols the protocol types tools of this manual may use, or {@code null}
 */
public record TcpCallTemplate(String name, String host, int port, RequestDataFormat requestDataFormat,
        @Nullable String requestDataTemplate, @Nullable String responseByteFormat, FramingStrategy framingStrategy,
        int lengthPrefixBytes, ByteOrder lengthPrefixEndian, String messageDelimiter, boolean interpretEscapeSequences,
        @Nullable Integer fixedMessageLength, int maxResponseSize, int timeout,
        @Nullable List<String> allowedCommunicationProtocols) implements CallTemplate {

    /** The value of {@code call_template_type}. */
    public static final String TYPE = "tcp";

    /** The charset used when {@code response_byte_format} is absent. */
    public static final String DEFAULT_RESPONSE_BYTE_FORMAT = "utf-8";

    /** The length prefix size used when {@code length_prefix_bytes} is absent. */
    public static final int DEFAULT_LENGTH_PREFIX_BYTES = 4;

    /** The delimiter used when {@code message_delimiter} is absent: the NUL character. */
    public static final String DEFAULT_MESSAGE_DELIMITER = "\0";

    /** The response size limit used when {@code max_response_size} is absent. */
    public static final int DEFAULT_MAX_RESPONSE_SIZE = 65_536;

    /** The timeout in milliseconds used when {@code timeout} is absent. */
    public static final int DEFAULT_TIMEOUT_MILLIS = 30_000;

    /** The sizes in bytes a length prefix may have. */
    static final List<Integer> LENGTH_PREFIX_SIZES = List.of(Byte.BYTES, Short.BYTES, Integer.BYTES, Long.BYTES);

    /**
     * Validates the fields.
     *
     * @throws IllegalArgumentException if the port, a size, or the timeout is out of range, the delimiter is empty, a
     *     text request has no template, or fixed-length framing has no length
     */
    public TcpCallTemplate {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(host, "host");
        Objects.requireNonNull(requestDataFormat, "requestDataFormat");
        Objects.requireNonNull(framingStrategy, "framingStrategy");
        Objects.requireNonNull(lengthPrefixEndian, "lengthPrefixEndian");
        Objects.requireNonNull(messageDelimiter, "messageDelimiter");
        require(SocketTemplateFields.isValidPort(port), "port " + SocketTemplateFields.PORT_RANGE);
        require(LENGTH_PREFIX_SIZES.contains(lengthPrefixBytes), "lengthPrefixBytes must be one of "
                + LENGTH_PREFIX_SIZES);
        require(!messageDelimiter.isEmpty(), "messageDelimiter must not be empty");
        require(maxResponseSize > 0, "maxResponseSize must be positive");
        require(timeout > 0, "timeout must be positive");
        require(requestDataFormat != RequestDataFormat.TEXT || requestDataTemplate != null,
                "a text request needs a requestDataTemplate");
        require(framingStrategy != FramingStrategy.FIXED_LENGTH || fixedMessageLength != null,
                "fixed-length framing needs a fixedMessageLength");
        require(fixedMessageLength == null || fixedMessageLength > 0, "fixedMessageLength must be positive");
        if (allowedCommunicationProtocols != null) {
            allowedCommunicationProtocols = List.copyOf(allowedCommunicationProtocols);
        }
    }

    @Override
    public String callTemplateType() {
        return TYPE;
    }

    /**
     * Returns {@code null}: TCP tools take no authentication.
     *
     * @return {@code null}
     */
    @Override
    public @Nullable Auth auth() {
        return null;
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException(message);
        }
    }
}
