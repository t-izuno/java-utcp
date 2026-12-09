package io.nncdevel.utcp.websocket;

import io.nncdevel.utcp.json.JsonCodec;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Builds the text of a tool call message from the {@code message} template of a {@link WebSocketCallTemplate}.
 *
 * <p>
 * Placeholders have the form {@code UTCP_ARG_<name>_UTCP_ARG}. A string argument replaces its placeholder as is; any
 * other argument is written as JSON text. Placeholders without a matching argument stay unchanged.
 *
 * <p>
 * Each string is scanned once, so text that an argument value brings in is never scanned for placeholders again; with
 * one replacement pass per argument, a value containing {@code UTCP_ARG_other_UTCP_ARG} would pull a second argument
 * into a position the template did not choose.
 */
final class MessageTemplate {

    private static final String PREFIX = "UTCP_ARG_";

    private static final String SUFFIX = "_UTCP_ARG";

    private final JsonCodec codec;

    /**
     * Creates a renderer.
     *
     * @param codec the codec that writes non-string argument values and object templates as JSON
     */
    MessageTemplate(JsonCodec codec) {
        this.codec = codec;
    }

    /**
     * Renders a message.
     *
     * <p>
     * Without a template, the arguments are sent as one JSON object. An object template is substituted value by value
     * and then written as JSON, so the JSON writer escapes every substituted string. A string template is substituted
     * as text; when it looks like JSON (its first non-blank character is <code>{</code> or {@code [}), string values
     * are JSON-escaped, so that a {@code "} in an argument cannot close the surrounding JSON string and add fields.
     *
     * @param template the {@code message} of the call template: {@code null}, a string, or a map
     * @param templateArgs the arguments available to placeholders
     * @param defaultArgs the arguments sent when there is no template
     * @return the message text
     */
    String render(@Nullable Object template, Map<String, ?> templateArgs, Map<String, ?> defaultArgs) {
        if (template == null) {
            return codec.writeJson(defaultArgs);
        }
        if (template instanceof String text) {
            return substitute(text, templateArgs, looksLikeJson(text));
        }
        return codec.writeJson(substituteValue(template, templateArgs));
    }

    private @Nullable Object substituteValue(@Nullable Object value, Map<String, ?> args) {
        if (value instanceof String text) {
            return substitute(text, args, false);
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, @Nullable Object> result = new LinkedHashMap<>();
            map.forEach((k, v) -> result.put(String.valueOf(k), substituteValue(v, args)));
            return result;
        }
        if (value instanceof List<?> list) {
            List<@Nullable Object> result = new ArrayList<>(list.size());
            list.forEach(item -> result.add(substituteValue(item, args)));
            return result;
        }
        return value;
    }

    private String substitute(String text, Map<String, ?> args, boolean jsonStringContext) {
        StringBuilder sb = new StringBuilder(text.length());
        int copied = 0;
        int start = text.indexOf(PREFIX);
        while (start >= 0) {
            int end = placeholderEnd(text, start);
            if (end < 0) {
                start = text.indexOf(PREFIX, start + 1);
                continue;
            }
            String name = text.substring(start + PREFIX.length(), end - SUFFIX.length());
            sb.append(text, copied, start).append(replacement(text.substring(start, end), name, args,
                    jsonStringContext));
            copied = end;
            start = text.indexOf(PREFIX, end);
        }
        return sb.append(text, copied, text.length()).toString();
    }

    /**
     * Returns the index just after the placeholder that starts at {@code start}: the name is the shortest non-empty
     * text up to {@code _UTCP_ARG} and contains no line terminator.
     *
     * @param text the text
     * @param start the index of {@code UTCP_ARG_} in the text
     * @return the end index, or -1 when no placeholder starts there
     */
    static int placeholderEnd(String text, int start) {
        int nameStart = start + PREFIX.length();
        int suffix = text.indexOf(SUFFIX, nameStart + 1);
        if (suffix < 0 || containsLineTerminator(text, nameStart, suffix)) {
            return -1;
        }
        return suffix + SUFFIX.length();
    }

    private static boolean containsLineTerminator(String text, int from, int to) {
        for (int i = from; i < to; i++) {
            if (isLineTerminator(text.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    /** Tells whether a character ends a line: LF, CR, NEL, LINE SEPARATOR, or PARAGRAPH SEPARATOR. */
    private static boolean isLineTerminator(char ch) {
        return ch == '\n' || ch == '\r' || ch == '\u0085' || ch == '\u2028' || ch == '\u2029';
    }

    /**
     * Returns the text of the argument a placeholder names, or the placeholder itself when no argument has the name.
     */
    private String replacement(String placeholder, String name, Map<String, ?> args, boolean jsonStringContext) {
        if (!args.containsKey(name)) {
            return placeholder;
        }
        return argumentText(args.get(name), jsonStringContext);
    }

    private String argumentText(@Nullable Object value, boolean jsonStringContext) {
        if (value instanceof String text) {
            if (!jsonStringContext) {
                return text;
            }
            String quoted = codec.writeJson(text);
            return quoted.substring(1, quoted.length() - 1);
        }
        return codec.writeJson(value);
    }

    private static boolean looksLikeJson(String text) {
        String stripped = text.stripLeading();
        return !stripped.isEmpty() && (stripped.charAt(0) == '{' || stripped.charAt(0) == '[');
    }
}
