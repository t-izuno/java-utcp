package io.nncdevel.utcp.security;

import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.data.UtcpManual;
import io.nncdevel.utcp.exception.UtcpSecurityException;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalLong;
import org.jspecify.annotations.Nullable;

/**
 * URL rules of the client-enforced trust boundary.
 *
 * <p>
 * The UTCP specification requires that "every URL a client connects to ... must use HTTPS/WSS, or plain HTTP/WS to a
 * literal loopback address only" ({@code docs/security.md}). The HTTP protocol page lists the loopback hosts as
 * "{@code localhost}, {@code 127.0.0.0/8}, {@code ::1}, and their wildcard and IPv4-mapped forms"
 * ({@code docs/protocols/http.md}, "HTTPS Enforcement"), so this class treats these hosts as loopback:
 *
 * <ul>
 * <li>{@code localhost} (case-insensitive, with or without one trailing dot);
 * <li>any IPv4 address in {@code 127.0.0.0/8} and the wildcard {@code 0.0.0.0}, in every spelling the system resolver
 * accepts: dotted decimal, shortened ({@code 127.1}), a single integer ({@code 2130706433}), octal
 * ({@code 0177.0.0.1}), hexadecimal ({@code 0x7f000001}), and with a trailing dot;
 * <li>the IPv6 addresses {@code ::1} and {@code ::}, and the IPv4-mapped forms of the IPv4 addresses above.
 * </ul>
 *
 * <p>
 * The classification is purely syntactic: a DNS name is never resolved. Names that merely resolve to loopback
 * (including subdomains of {@code localhost}) are not loopback here, so plain HTTP to them is refused.
 */
public final class TrustBoundary {

    private static final int IPV4_BITS = 32;

    private static final int BYTE_BITS = 8;

    private static final int LOOPBACK_FIRST_OCTET = 127;

    private static final int MAX_IPV4_PARTS = 4;

    /** An octal part of a 32-bit address has at most 11 digits; longer parts would also overflow parseLong. */
    private static final int MAX_IPV4_PART_DIGITS = 11;

    private static final int DECIMAL = 10;

    private static final int OCTAL = 8;

    private static final int HEXADECIMAL = 16;

    private static final int ASCII_LIMIT = 0x80;

    /** Stands for the parts of a URL that messages leave out. */
    private static final String OMITTED = "...";

    private TrustBoundary() {
    }

    /** The families of URL schemes a caller connects with. */
    public enum Transport {
        /** {@code https}, or {@code http} to loopback. */
        HTTP("https", "http"),
        /** {@code wss}, or {@code ws} to loopback. */
        WEBSOCKET("wss", "ws");

        private final String secureScheme;

        private final String plainScheme;

        Transport(String secureScheme, String plainScheme) {
            this.secureScheme = secureScheme;
            this.plainScheme = plainScheme;
        }

        /**
         * Returns the scheme that is allowed for every host.
         *
         * @return {@code https} or {@code wss}
         */
        public String secureScheme() {
            return secureScheme;
        }

        /**
         * Returns the scheme that is allowed for loopback hosts only.
         *
         * @return {@code http} or {@code ws}
         */
        public String plainScheme() {
            return plainScheme;
        }
    }

    /**
     * Parses a URL and checks it against the destination rule.
     *
     * @param url the URL
     * @param transport the scheme family the caller connects with
     * @param context what the URL is used for, such as {@code manual discovery}; included in the error message
     * @return the parsed URL
     * @throws UtcpSecurityException if the URL cannot be parsed or is not allowed
     * @see #requireAllowedUrl(URI, Transport, String)
     */
    public static URI requireAllowedUrl(String url, Transport transport, String context) {
        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException e) {
            throw new UtcpSecurityException("Invalid URL for " + context + ": " + e.getReason());
        }
        return requireAllowedUrl(uri, transport, context);
    }

    /**
     * Checks a URL against the destination rule.
     *
     * <p>
     * The URL must be absolute and hierarchical, have a host and no user information, use the secure scheme of the
     * transport, or use the plain scheme with a {@linkplain #isLoopbackHost loopback host}. User information is refused
     * because credentials in a URL would travel without the protection applied to headers, and because it makes a URL
     * such as {@code https://127.0.0.1@example.com/} read as something it is not.
     *
     * @param uri the URL
     * @param transport the scheme family the caller connects with
     * @param context what the URL is used for, such as {@code tool invocation}; included in the error message
     * @return the same URL
     * @throws UtcpSecurityException if the URL is not allowed
     */
    public static URI requireAllowedUrl(URI uri, Transport transport, String context) {
        String problem = findProblem(uri, transport);
        if (problem != null) {
            throw new UtcpSecurityException("URL for " + context + " is not allowed (" + problem + "): " + redact(uri));
        }
        return uri;
    }

    private static @Nullable String findProblem(URI uri, Transport transport) {
        String scheme = uri.getScheme();
        if (scheme == null || uri.isOpaque()) {
            return "not an absolute hierarchical URL";
        }
        String lowerScheme = scheme.toLowerCase(Locale.ROOT);
        boolean plain = lowerScheme.equals(transport.plainScheme());
        if (!plain && !lowerScheme.equals(transport.secureScheme())) {
            return "scheme must be " + transport.secureScheme() + " or " + transport.plainScheme();
        }
        if (uri.getRawUserInfo() != null) {
            return "user information is not allowed";
        }
        // URI parses a host of at least one character or none at all, so null is the only missing host.
        String host = uri.getHost();
        if (host == null) {
            return "no valid host";
        }
        if (uri.getPort() > Origin.MAX_PORT) {
            return "invalid port";
        }
        if (plain && !isLoopbackHost(host)) {
            return transport.plainScheme() + " is allowed only to a literal loopback address";
        }
        return null;
    }

    /**
     * Tells whether a URL points at a loopback host.
     *
     * <p>
     * The host is taken from the raw authority, so spellings that {@link URI#getHost()} does not recognize as a host,
     * such as {@code 2130706433}, are classified too.
     *
     * @param uri the URL
     * @return {@code true} when the host is a loopback address
     */
    public static boolean isLoopback(URI uri) {
        String authority = uri.getRawAuthority();
        return authority != null && isLoopbackHost(hostOfAuthority(authority));
    }

    /**
     * Tells whether a host is a literal loopback address, as described in the class documentation.
     *
     * @param host the host, with or without the brackets of an IPv6 literal
     * @return {@code true} when the host is loopback
     */
    public static boolean isLoopbackHost(String host) {
        String h = host.toLowerCase(Locale.ROOT);
        if (h.startsWith("[") && h.endsWith("]")) {
            h = h.substring(1, h.length() - 1);
        }
        if (h.contains(":")) {
            return isLoopbackIpv6(h);
        }
        if (h.endsWith(".")) {
            h = h.substring(0, h.length() - 1);
        }
        if (h.equals("localhost")) {
            return true;
        }
        OptionalLong address = parseIpv4(h);
        return address.isPresent() && isLoopbackIpv4(address.getAsLong());
    }

    /**
     * Tells whether a URL template names a loopback host literally.
     *
     * <p>
     * A template may contain placeholders such as {@code {port}} or {@code ${BASE_URL}}. A host that contains a
     * placeholder is decided later and is not loopback here. A scheme-relative template ({@code //host/path}) is
     * classified by its host; a relative template without an authority is not loopback.
     *
     * @param template the URL template
     * @return {@code true} when the host part is literally a loopback address
     */
    public static boolean isLoopbackUrlTemplate(String template) {
        int start;
        if (template.startsWith("//")) {
            start = 2;
        } else {
            int separator = template.indexOf("://");
            if (separator <= 0 || !isSchemeLiteral(template.substring(0, separator))) {
                return false;
            }
            start = separator + "://".length();
        }
        String host = hostOfAuthority(template.substring(start, authorityEnd(template, start)));
        if (host.isEmpty() || host.contains("{") || host.contains("}") || host.contains("$")) {
            return false;
        }
        return isLoopbackHost(host);
    }

    /**
     * Refuses loopback URLs declared by a manual or OpenAPI specification that was discovered remotely.
     *
     * <p>
     * The specification states: "a manual or OpenAPI specification discovered from a non-loopback origin may not
     * declare tool or server URLs on the loopback interface. The local-development exemption is decided by the final
     * origin after redirects" ({@code docs/security.md}). Pass the final URL of the discovery request, which
     * {@link SecureHttpClient} reports as the URI of its response; because a redirect is never followed from a
     * non-loopback origin into loopback, a loopback final URL means the whole chain stayed on loopback.
     *
     * <p>
     * Pass every declared URL that the client will connect to: tool URLs, OpenAPI server URLs, and OAuth2 token URLs.
     * Relative URLs must be resolved against the discovery URL first. Hosts left to a placeholder are accepted here. At
     * call time, the client passes the endpoints of the tool call template again after variable substitution, and
     * {@link #requireLoopbackDeclared} checks the URL that the arguments complete.
     *
     * @param discoveryUrl the final URL the manual or specification was fetched from
     * @param declaredUrls the URLs (or URL templates) the manual or specification declares
     * @param context what is being registered, such as {@code manual 'weather'}; included in the error message
     * @throws UtcpSecurityException if the discovery URL is not loopback and a declared URL names a loopback host
     */
    public static void requireNoLoopbackDeclarations(URI discoveryUrl, Iterable<String> declaredUrls,
            String context) {
        if (isLoopback(discoveryUrl)) {
            return;
        }
        for (String url : declaredUrls) {
            if (isLoopbackUrlTemplate(url)) {
                throw new UtcpSecurityException(context + " was discovered from a non-loopback origin ("
                        + redact(discoveryUrl) + ") and may not declare the loopback URL " + redactTemplate(url));
            }
        }
    }

    /**
     * Refuses loopback endpoints declared by the tools of a manual that was discovered remotely.
     *
     * <p>
     * The declared endpoints of each tool call template are those of {@link #declaredEndpoints}; the rule is the one of
     * {@link #requireNoLoopbackDeclarations(URI, Iterable, String)}.
     *
     * @param discoveryUrl the final URL the manual was fetched from
     * @param manual the manual
     * @param registry the registry that converts the tool call templates to JSON objects
     * @param context what is being registered, such as {@code manual 'weather'}; included in the error message
     * @throws UtcpSecurityException if the discovery URL is not loopback and a tool declares a loopback endpoint
     */
    public static void requireNoLoopbackDeclarations(URI discoveryUrl, UtcpManual manual, UtcpRegistry registry,
            String context) {
        List<String> endpoints = new ArrayList<>();
        for (Tool tool : manual.tools()) {
            endpoints.addAll(declaredEndpoints(registry.callTemplateToMap(tool.toolCallTemplate())));
        }
        requireNoLoopbackDeclarations(discoveryUrl, endpoints, context);
    }

    /**
     * Refuses a call whose URL became loopback only through argument substitution.
     *
     * <p>
     * A template such as {@code http://{host}:7777/admin} is not loopback when the manual is registered, but would
     * reach the agent's own services when called with {@code host=127.0.0.1}. Loopback is allowed at call time only
     * when the template names a loopback host literally. For a manual discovered from a non-loopback origin, such a
     * template has already been refused, at registration or by the client's check after variable substitution
     * ({@link #requireNoLoopbackDeclarations(URI, Iterable, String)}), so its calls never reach loopback.
     *
     * @param template the URL template with variables substituted and argument placeholders left in place
     * @param resolved the URL after substitution
     * @param context what the URL is used for; included in the error message
     * @throws UtcpSecurityException if the resolved URL is loopback but the template does not name a loopback host
     */
    public static void requireLoopbackDeclared(String template, URI resolved, String context) {
        if (isLoopback(resolved) && !isLoopbackUrlTemplate(template)) {
            throw new UtcpSecurityException("URL for " + context + " resolves to loopback, but the template "
                    + redactTemplate(template) + " does not name a loopback host literally");
        }
    }

    /**
     * Returns the endpoints a call template declares, for {@link #requireNoLoopbackDeclarations}.
     *
     * <p>
     * The rule covers every URL a remotely discovered manual makes the client connect to, whatever the call template
     * type, so the extraction works on the JSON object form of the template rather than on one Java type:
     *
     * <ul>
     * <li>the string value of every key named {@code url} or ending in {@code _url}, at any depth, which covers tool
     * URLs, OAuth2 {@code auth.token_url}, WebSocket URLs, and the server entries of MCP;
     * <li>for the {@code tcp} and {@code udp} types, the {@code host} as {@code tcp://host:port} or
     * {@code udp://host:port} (an IPv6 literal is bracketed; the port is left out when absent).
     * </ul>
     *
     * @param callTemplateMap the call template as a JSON object, such as the result of
     *     {@code UtcpRegistry#callTemplateToMap}
     * @return the URLs and URL templates, in document order
     */
    public static List<String> declaredEndpoints(Map<String, ?> callTemplateMap) {
        List<String> endpoints = new ArrayList<>();
        collectUrls(callTemplateMap, endpoints);
        Object type = callTemplateMap.get("call_template_type");
        if (("tcp".equals(type) || "udp".equals(type)) && callTemplateMap.get("host") instanceof String host) {
            endpoints.add(socketEndpoint(String.valueOf(type), host, callTemplateMap.get("port")));
        }
        return endpoints;
    }

    private static String socketEndpoint(String type, String host, @Nullable Object port) {
        StringBuilder endpoint = new StringBuilder().append(type).append("://");
        if (host.contains(":") && !host.startsWith("[")) {
            endpoint.append('[').append(host).append(']');
        } else {
            endpoint.append(host);
        }
        if (port instanceof Number || port instanceof String) {
            endpoint.append(':').append(port);
        }
        return endpoint.toString();
    }

    private static void collectUrls(@Nullable Object value, List<String> endpoints) {
        if (value instanceof Map<?, ?> map) {
            map.forEach((key, child) -> collectUrl(String.valueOf(key), child, endpoints));
        } else if (value instanceof List<?> list) {
            list.forEach(element -> collectUrls(element, endpoints));
        }
    }

    private static void collectUrl(String name, @Nullable Object child,
            List<String> endpoints) {
        if (child instanceof String text && (name.equals("url") || name.endsWith("_url"))) {
            endpoints.add(text);
        } else {
            collectUrls(child, endpoints);
        }
    }

    /**
     * Returns the origin part of a URL for use in messages.
     *
     * <p>
     * Paths, queries, fragments, and user information are left out, because some APIs put keys into them. The host is
     * taken from the raw authority, so a host that {@link URI#getHost()} cannot parse is still shown.
     *
     * @param uri the URL
     * @return {@code scheme://host[:port]}; for a URL without an authority, the scheme followed by {@code :...}, or
     * {@code ...} when there is no scheme either
     */
    public static String redact(URI uri) {
        return redacted(uri.getScheme(), uri.getRawAuthority());
    }

    /**
     * Returns the origin part of a URL template for use in messages, as {@link #redact(URI)} does for a URL.
     *
     * @param template the URL template, which may not parse as a URL
     * @return {@code scheme://host[:port]}, {@code //host[:port]} for a scheme-relative template, or {@code ...}
     */
    private static String redactTemplate(String template) {
        if (template.startsWith("//")) {
            return "//" + hostAndPort(template.substring(2, authorityEnd(template, 2)));
        }
        int separator = template.indexOf("://");
        if (separator <= 0 || !isSchemeLiteral(template.substring(0, separator))) {
            return OMITTED;
        }
        int start = separator + "://".length();
        return redacted(template.substring(0, separator), template.substring(start, authorityEnd(template, start)));
    }

    private static String redacted(@Nullable String scheme, @Nullable String rawAuthority) {
        StringBuilder sb = new StringBuilder();
        if (scheme != null) {
            sb.append(scheme).append(':');
        }
        if (rawAuthority == null) {
            return sb.append(OMITTED).toString();
        }
        return sb.append("//").append(hostAndPort(rawAuthority)).toString();
    }

    private static int authorityEnd(String template, int start) {
        int end = start;
        while (end < template.length() && "/?#".indexOf(template.charAt(end)) < 0) {
            end++;
        }
        return end;
    }

    private static String hostAndPort(String authority) {
        return authority.substring(authority.lastIndexOf('@') + 1);
    }

    private static boolean isSchemeLiteral(String scheme) {
        if (!Character.isLetter(scheme.charAt(0))) {
            return false;
        }
        return scheme.chars().allMatch(c -> c < ASCII_LIMIT && (Character.isLetterOrDigit(c) || "+-.".indexOf(c) >= 0));
    }

    private static String hostOfAuthority(String authority) {
        String hostPort = hostAndPort(authority);
        if (!hostPort.startsWith("[")) {
            return textBefore(hostPort, ':');
        }
        int close = hostPort.indexOf(']');
        if (close < 0) {
            return hostPort;
        }
        return hostPort.substring(0, close + 1);
    }

    /**
     * Returns the text before the first separator.
     *
     * @param text the text
     * @param separator the separator
     * @return the text up to the first separator, or the whole text when it has none
     */
    static String textBefore(String text, char separator) {
        int index = text.indexOf(separator);
        if (index < 0) {
            return text;
        }
        return text.substring(0, index);
    }

    /**
     * Splits a text at every separator. Empty parts are kept, so the result has one more element than the text has
     * separators.
     *
     * @param text the text
     * @param separator the separator
     * @return the parts
     */
    static List<String> splitKeepingEmptyParts(String text, char separator) {
        List<String> parts = new ArrayList<>();
        int start = 0;
        int index = text.indexOf(separator);
        while (index >= 0) {
            parts.add(text.substring(start, index));
            start = index + 1;
            index = text.indexOf(separator, start);
        }
        parts.add(text.substring(start));
        return parts;
    }

    private static boolean isLoopbackIpv4(long address) {
        return address >>> (IPV4_BITS - BYTE_BITS) == LOOPBACK_FIRST_OCTET || address == 0;
    }

    private static boolean isLoopbackIpv6(String literal) {
        String address = textBefore(literal, '%');
        if (address.isEmpty() || !address.chars()
                .allMatch(c -> c < ASCII_LIMIT && (Character.digit(c, HEXADECIMAL) >= 0 || c == ':' || c == '.'))) {
            return false;
        }
        try {
            // The text contains ':' and only hexadecimal digits, ':' and '.', so it is parsed as an IPv6 literal
            // and never looked up in DNS. IPv4-mapped addresses come back as Inet4Address.
            InetAddress parsed = InetAddress.getByName("[" + address + "]");
            return parsed.isLoopbackAddress() || parsed.isAnyLocalAddress();
        } catch (UnknownHostException e) {
            return false;
        }
    }

    /**
     * Parses an IPv4 address the way the BSD {@code inet_aton} function does: one to four parts separated by dots, each
     * decimal, octal (leading {@code 0}), or hexadecimal (leading {@code 0x}); the last part fills the remaining bytes.
     */
    private static OptionalLong parseIpv4(String text) {
        if (text.isEmpty()) {
            return OptionalLong.empty();
        }
        List<String> parts = splitKeepingEmptyParts(text, '.');
        if (parts.size() > MAX_IPV4_PARTS) {
            return OptionalLong.empty();
        }
        long address = 0;
        for (int i = 0; i < parts.size(); i++) {
            OptionalLong part = parseIpv4Part(parts.get(i));
            if (part.isEmpty()) {
                return OptionalLong.empty();
            }
            long value = part.getAsLong();
            int bits = BYTE_BITS;
            if (i == parts.size() - 1) {
                bits = BYTE_BITS * (MAX_IPV4_PARTS - i);
            }
            if (value >= 1L << bits) {
                return OptionalLong.empty();
            }
            address = address << bits | value;
        }
        return OptionalLong.of(address);
    }

    private static OptionalLong parseIpv4Part(String part) {
        int radix = DECIMAL;
        String digits = part;
        if (part.startsWith("0x")) {
            radix = HEXADECIMAL;
            digits = part.substring(2);
        } else if (part.length() > 1 && part.startsWith("0")) {
            radix = OCTAL;
            digits = part.substring(1);
        }
        if (digits.isEmpty() || digits.length() > MAX_IPV4_PART_DIGITS) {
            return OptionalLong.empty();
        }
        for (int i = 0; i < digits.length(); i++) {
            char c = digits.charAt(i);
            if (c >= ASCII_LIMIT || Character.digit(c, radix) < 0) {
                return OptionalLong.empty();
            }
        }
        return OptionalLong.of(Long.parseLong(digits, radix));
    }
}
