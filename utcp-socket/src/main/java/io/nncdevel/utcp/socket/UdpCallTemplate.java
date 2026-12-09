package io.nncdevel.utcp.socket;

import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.auth.Auth;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Call template of the {@code udp} protocol.
 *
 * <p>
 * UDP tools take no authentication, so {@link #auth()} is always {@code null}.
 *
 * @param name the name of the call template; for a manual call template, the manual name
 * @param host the host name or IP address of the server
 * @param port the port of the server, 1 to 65535
 * @param numberOfResponseDatagrams how many datagrams form the response; {@code 0} when the server does not answer
 * @param requestDataFormat how the arguments become the request
 * @param requestDataTemplate the template of a {@link RequestDataFormat#TEXT} request, or {@code null} for JSON
 * @param responseByteFormat the charset that decodes the response, such as {@code utf-8}, or {@code null} to return the
 *     raw bytes as a Base64 string
 * @param timeout the time in milliseconds within which all response datagrams must arrive; positive
 * @param allowedCommunicationProtocols the protocol types tools of this manual may use, or {@code null}
 */
public record UdpCallTemplate(String name, String host, int port, int numberOfResponseDatagrams,
        RequestDataFormat requestDataFormat, @Nullable String requestDataTemplate, @Nullable String responseByteFormat,
        int timeout, @Nullable List<String> allowedCommunicationProtocols) implements CallTemplate {

    /** The value of {@code call_template_type}. */
    public static final String TYPE = "udp";

    /** The number of response datagrams used when {@code number_of_response_datagrams} is absent. */
    public static final int DEFAULT_NUMBER_OF_RESPONSE_DATAGRAMS = 1;

    /** The timeout in milliseconds used when {@code timeout} is absent. */
    public static final int DEFAULT_TIMEOUT_MILLIS = 30_000;

    private static final int MAX_PORT = 65_535;

    /**
     * Validates the fields.
     *
     * @throws IllegalArgumentException if the port, the datagram count, or the timeout is out of range, or a text
     *     request has no template
     */
    public UdpCallTemplate {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(host, "host");
        Objects.requireNonNull(requestDataFormat, "requestDataFormat");
        if (port < 1 || port > MAX_PORT) {
            throw new IllegalArgumentException("port must be between 1 and 65535");
        }
        if (numberOfResponseDatagrams < 0) {
            throw new IllegalArgumentException("numberOfResponseDatagrams must not be negative");
        }
        if (timeout <= 0) {
            throw new IllegalArgumentException("timeout must be positive");
        }
        if (requestDataFormat == RequestDataFormat.TEXT && requestDataTemplate == null) {
            throw new IllegalArgumentException("a text request needs a requestDataTemplate");
        }
        allowedCommunicationProtocols = allowedCommunicationProtocols == null
                ? null
                : List.copyOf(allowedCommunicationProtocols);
    }

    @Override
    public String callTemplateType() {
        return TYPE;
    }

    /**
     * Returns {@code null}: UDP tools take no authentication.
     *
     * @return {@code null}
     */
    @Override
    public @Nullable Auth auth() {
        return null;
    }
}
