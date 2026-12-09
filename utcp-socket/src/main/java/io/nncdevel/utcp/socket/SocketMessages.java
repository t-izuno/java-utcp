package io.nncdevel.utcp.socket;

import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.data.UtcpManual;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.json.JsonCodec;
import io.nncdevel.utcp.registry.UtcpRegistry;
import io.nncdevel.utcp.security.TrustBoundary;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Builds requests, decodes responses, and reads discovered manuals for the {@code tcp} and {@code udp} protocols.
 *
 * <p>
 * Text requests replace {@code UTCP_ARG_<name>_UTCP_ARG} placeholders in one pass, so text that an argument brings in
 * is never scanned again; a string argument is inserted as is and any other argument as JSON text. When the template
 * looks like JSON (its first non-blank character is <code>{</code> or {@code [}), string arguments are JSON-escaped so
 * that a {@code "} in an argument cannot add fields. Placeholders without an argument stay unchanged.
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
     * Creates the helper.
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
        if (format == RequestDataFormat.TEXT && template != null) {
            return substitute(template, args).getBytes(StandardCharsets.UTF_8);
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
     * @param host the host the manual was discovered from
     * @param port the port the manual was discovered from
     * @return the successful result
     * @throws UtcpException if the answer is not a valid manual or declares a loopback destination from a remote host
     */
    RegisterManualResult manual(CallTemplate manualCallTemplate, byte[] response, @Nullable String charset,
            String host, int port) {
        String text = decode(response, Objects.requireNonNullElse(charset, StandardCharsets.UTF_8.name()));
        Map<String, Object> map = withDefaultToolCallTemplates(codec.parseJsonObject(text), manualCallTemplate);
        UtcpManual manual = registry.manualFromMap(map);
        URI origin = URI.create("tcp://" + bracketed(host) + ":" + port);
        TrustBoundary.requireNoLoopbackDeclarations(origin, declaredUrls(manual), "manual '"
                + manualCallTemplate.name() + "'");
        return RegisterManualResult.success(manualCallTemplate, manual);
    }

    /**
     * Returns the destinations a manual declares, as reported by {@link TrustBoundary#declaredEndpoints} for every tool
     * call template.
     *
     * @param manual the manual
     * @return the URLs or URL templates
     */
    List<String> declaredUrls(UtcpManual manual) {
        List<String> urls = new ArrayList<>();
        for (Tool tool : manual.tools()) {
            urls.addAll(TrustBoundary.declaredEndpoints(registry.callTemplateToMap(tool.toolCallTemplate())));
        }
        return urls;
    }

    private Map<String, Object> withDefaultToolCallTemplates(Map<String, Object> manual, CallTemplate template) {
        if (!(manual.get("tools") instanceof List<?> tools)) {
            return manual;
        }
        List<@Nullable Object> completed = new ArrayList<>(tools.size());
        for (Object tool : tools) {
            if (tool instanceof Map<?, ?> toolMap && toolMap.get("tool_call_template") == null) {
                Map<String, @Nullable Object> copy = new LinkedHashMap<>();
                toolMap.forEach((k, v) -> copy.put(String.valueOf(k), v));
                copy.put("tool_call_template", registry.callTemplateToMap(template));
                completed.add(copy);
            } else {
                completed.add(tool);
            }
        }
        Map<String, Object> copy = new LinkedHashMap<>(manual);
        copy.put("tools", completed);
        return copy;
    }

    private String substitute(String template, Map<String, ?> args) {
        String stripped = template.stripLeading();
        boolean jsonContext = !stripped.isEmpty() && (stripped.charAt(0) == '{' || stripped.charAt(0) == '[');
        return ArgumentPlaceholders.replace(template, name -> replacement(args, name, jsonContext));
    }

    private @Nullable String replacement(Map<String, ?> args, String name, boolean jsonContext) {
        if (!args.containsKey(name)) {
            return null;
        }
        return argumentText(args.get(name), jsonContext);
    }

    private String argumentText(@Nullable Object value, boolean jsonContext) {
        if (value instanceof String text) {
            if (!jsonContext) {
                return text;
            }
            String quoted = codec.writeJson(text);
            return quoted.substring(1, quoted.length() - 1);
        }
        return codec.writeJson(value);
    }

    private static String bracketed(String host) {
        if (host.contains(":") && !host.startsWith("[")) {
            return "[" + host + "]";
        }
        return host;
    }
}
