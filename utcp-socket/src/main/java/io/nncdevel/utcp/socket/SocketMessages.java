package io.nncdevel.utcp.socket;

import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.data.UtcpManual;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.json.JsonCodec;
import io.nncdevel.utcp.registry.UtcpRegistry;
import io.nncdevel.utcp.security.TrustBoundary;
import io.nncdevel.utcp.spi.ArgumentPlaceholders;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Builds requests, decodes responses, and reads discovered manuals for the {@code tcp} and {@code udp} protocols.
 *
 * <p>
 * Text requests replace {@code UTCP_ARG_<name>_UTCP_ARG} placeholders as {@link ArgumentPlaceholders#replaceInText}
 * describes, the rule the WebSocket protocol shares.
 *
 * <p>
 * Responses are decoded strictly: bytes that are not valid in the configured charset fail the call instead of being
 * replaced, so a wrong {@code response_byte_format} is never mistaken for a result. Without a charset, the raw bytes
 * are returned as a Base64 string, because tool results are limited to JSON values.
 */
final class SocketMessages {

    private static final String DISCOVERY_MESSAGE = "{\"type\":\"utcp\"}";

    private final UtcpRegistry registry;

    private final JsonCodec codec;

    /**
     * Creates the message builder.
     *
     * @param registry the registry that converts manuals and supplies the JSON codec
     */
    SocketMessages(UtcpRegistry registry) {
        this.registry = registry;
        this.codec = registry.jsonCodec();
    }

    /**
     * Returns the message that asks a socket server for its manual.
     *
     * @return <code>{"type":"utcp"}</code> encoded as UTF-8
     */
    static byte[] discoveryMessage() {
        return DISCOVERY_MESSAGE.getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Builds the request of a tool call.
     *
     * @param args the arguments
     * @param format the request format
     * @param template the template of a text request
     * @return the request encoded as UTF-8
     */
    byte[] request(Map<String, ?> args, RequestDataFormat format, @Nullable String template) {
        if (format == RequestDataFormat.TEXT) {
            String text = Objects.requireNonNull(template, "both call templates require a template for a text request");
            return ArgumentPlaceholders.replaceInText(text, args, codec).getBytes(StandardCharsets.UTF_8);
        }
        return codec.writeJson(args).getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Decodes a response.
     *
     * @param bytes the response
     * @param charset the charset name, or {@code null} for raw bytes
     * @return the decoded text, or the Base64 encoding of the bytes when {@code charset} is {@code null}
     * @throws UtcpException if the bytes are not valid in the charset
     */
    static String decode(byte[] bytes, @Nullable String charset) {
        if (charset == null) {
            return Base64.getEncoder().encodeToString(bytes);
        }
        try {
            return Charset.forName(charset).newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            throw new UtcpException("The response is not valid " + charset, e);
        }
    }

    /**
     * Reads the answer to the discovery message as a manual.
     *
     * <p>
     * Tools without a {@code tool_call_template} use the manual call template. A manual discovered from a non-loopback
     * host may not declare loopback tool URLs, token URLs, or socket hosts ({@code docs/security.md}, "No redirection
     * at loopback").
     *
     * @param manualCallTemplate the call template the manual was discovered with
     * @param response the answer
     * @param charset the charset of the answer, or {@code null} for UTF-8
     * @param origin the origin the manual was discovered from, as {@link #origin}
     * @return the successful result, which records the origin as its discovery URL
     * @throws UtcpException if the answer is not a valid manual or declares a loopback destination from a remote host
     */
    RegisterManualResult manual(CallTemplate manualCallTemplate, byte[] response, @Nullable String charset,
            URI origin) {
        String text = decode(response, Objects.requireNonNullElse(charset, StandardCharsets.UTF_8.name()));
        UtcpManual manual = registry.manualFromMap(codec.parseJsonObject(text), manualCallTemplate);
        TrustBoundary.requireNoLoopbackDeclarations(origin, manual, registry, "manual '" + manualCallTemplate.name()
                + "'");
        return RegisterManualResult.discovered(manualCallTemplate, manual, origin);
    }

    /**
     * Returns the origin of a socket server, which is the discovery URL of a manual fetched from it.
     *
     * @param scheme the protocol name, {@code tcp} or {@code udp}
     * @param host the host; an IPv6 literal is bracketed
     * @param port the port
     * @return {@code scheme://host:port}
     */
    static URI origin(String scheme, String host, int port) {
        return URI.create(scheme + "://" + bracketed(host) + ":" + port);
    }

    private static String bracketed(String host) {
        if (host.contains(":") && !host.startsWith("[")) {
            return "[" + host + "]";
        }
        return host;
    }
}
